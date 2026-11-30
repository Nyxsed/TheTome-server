package ru.nyxsed.thetome.server.routes

import io.ktor.server.routing.Route
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.limits.ConnectionLimiter
import ru.nyxsed.thetome.server.limits.RateLimiter
import ru.nyxsed.thetome.server.protocol.ApiException
import ru.nyxsed.thetome.server.protocol.CloseCodes
import ru.nyxsed.thetome.server.protocol.ErrorCode
import ru.nyxsed.thetome.server.protocol.ErrorMessage
import ru.nyxsed.thetome.server.protocol.HelloMessage
import ru.nyxsed.thetome.server.protocol.PROTOCOL_VERSION
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.room.Connection
import ru.nyxsed.thetome.server.room.RoomService

const val HELLO_TIMEOUT_MILLIS = 5_000L

fun Route.webSocketRoutes(
    config: AppConfig,
    rooms: RoomService,
    attempts: RateLimiter,
    openConnections: ConnectionLimiter,
    helloTimeoutMillis: Long = HELLO_TIMEOUT_MILLIS,
) {
    webSocket("/ws") {
        val ip = call.clientIp(config.trustProxy)
        if (!openConnections.tryOpen(ip)) {
            reject(ErrorCode.RATE_LIMITED, CloseCodes.RATE_LIMITED, "Too many connections")
            return@webSocket
        }
        try {
            val connection = authorize(rooms, attempts, ip, helloTimeoutMillis) ?: return@webSocket
            try {
                serve(rooms, connection)
            } finally {
                withContext(NonCancellable) { rooms.disconnect(connection) }
            }
        } finally {
            openConnections.close(ip)
        }
    }
}

/** Waits for `hello`, the first message. Returns null after closing a rejected socket. */
private suspend fun DefaultWebSocketServerSession.authorize(
    rooms: RoomService,
    attempts: RateLimiter,
    ip: String,
    timeoutMillis: Long,
): Connection? {
    val frame = withTimeoutOrNull(timeoutMillis) { incoming.receiveCatching().getOrNull() }

    suspend fun fail(error: ErrorCode, closeCode: Short, message: String): Connection? {
        if (attempts.tryAcquire(ip)) {
            reject(error, closeCode, message)
        } else {
            reject(ErrorCode.RATE_LIMITED, CloseCodes.RATE_LIMITED, "Too many failed attempts")
        }
        return null
    }

    val json = (frame as? Frame.Text)?.let {
        runCatching { ProtocolJson.parseToJsonElement(it.readText()).jsonObject }.getOrNull()
    } ?: return fail(ErrorCode.UNAUTHORIZED, CloseCodes.UNAUTHORIZED, "Expected a hello message")

    val version = runCatching { json["protocolVersion"]?.jsonPrimitive?.intOrNull }.getOrNull()
    if (version != null && version != PROTOCOL_VERSION) {
        reject(ErrorCode.UNSUPPORTED_PROTOCOL, CloseCodes.UNSUPPORTED_PROTOCOL, "Server speaks protocol $PROTOCOL_VERSION")
        return null
    }

    val hello = try {
        ProtocolJson.decodeFromJsonElement<HelloMessage>(json)
    } catch (e: SerializationException) {
        null
    }
    if (hello == null || hello.type != "hello" || hello.role !in listOf("host", "player")) {
        return fail(ErrorCode.UNAUTHORIZED, CloseCodes.UNAUTHORIZED, "Invalid hello message")
    }

    return try {
        rooms.connect(hello.roomCode.uppercase(), asHost = hello.role == "host", token = hello.token)
    } catch (e: ApiException) {
        val closeCode =
            if (e.code == ErrorCode.ROOM_NOT_FOUND) CloseCodes.ROOM_NOT_FOUND else CloseCodes.UNAUTHORIZED
        fail(e.code, closeCode, e.message.orEmpty())
    }
}

/** Pushes a snapshot after each change until either side ends the connection. */
private suspend fun DefaultWebSocketServerSession.serve(rooms: RoomService, connection: Connection) {
    val writer = launch {
        try {
            var lastSent: String? = null
            var open = true
            while (open) {
                // select prefers the first clause, so closing wins over a pending update
                open = select {
                    connection.closing.onAwait { closing ->
                        closing.lastMessage?.let { send(Frame.Text(it)) }
                        close(CloseReason(closing.code, closing.reason))
                        false
                    }
                    connection.updates.onReceive {
                        val snapshot = rooms.snapshot(connection)
                        if (snapshot != null && snapshot != lastSent) {
                            send(Frame.Text(snapshot))
                            lastSent = snapshot
                        }
                        true
                    }
                }
            }
        } catch (e: ClosedSendChannelException) {
            // the client is gone, the reading loop below ends too
        }
    }
    try {
        // Ping/pong is handled by Ktor. Stage 2 has no client messages after hello.
        for (frame in incoming) Unit
    } finally {
        writer.cancel()
    }
}

private suspend fun DefaultWebSocketServerSession.reject(error: ErrorCode, closeCode: Short, message: String) {
    send(Frame.Text(ProtocolJson.encodeToString(ErrorMessage(error.name, message))))
    close(CloseReason(closeCode, error.name))
}
