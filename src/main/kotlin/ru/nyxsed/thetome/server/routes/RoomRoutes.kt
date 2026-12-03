package ru.nyxsed.thetome.server.routes

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.limits.RateLimiter
import ru.nyxsed.thetome.server.protocol.ApiException
import ru.nyxsed.thetome.server.protocol.CreateRoomRequest
import ru.nyxsed.thetome.server.protocol.CreateRoomResponse
import ru.nyxsed.thetome.server.protocol.ErrorCode
import ru.nyxsed.thetome.server.protocol.JoinRequest
import ru.nyxsed.thetome.server.protocol.JoinResponse
import ru.nyxsed.thetome.server.protocol.PROTOCOL_VERSION
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.protocol.RoundRequest
import ru.nyxsed.thetome.server.protocol.RoundResponse
import ru.nyxsed.thetome.server.protocol.ScriptRequest
import ru.nyxsed.thetome.server.protocol.SeatingRequest
import ru.nyxsed.thetome.server.room.RoomService

private const val MAX_BODY_BYTES = 64 * 1024

fun Route.roomRoutes(config: AppConfig, rooms: RoomService, attempts: RateLimiter) {
    fun ApplicationCall.limitAttempt() {
        if (!attempts.tryAcquire(clientIp(config.trustProxy))) throw rateLimited()
    }

    /** Failed host commands are counted too, so room codes can't be probed without limit. */
    suspend fun <T> ApplicationCall.hostCommand(block: suspend () -> T): T = try {
        block()
    } catch (e: ApiException) {
        if (e.code == ErrorCode.UNAUTHORIZED || e.code == ErrorCode.ROOM_NOT_FOUND) limitAttempt()
        throw e
    }

    route("/api/v1/rooms") {
        post {
            call.limitAttempt()
            call.receiveMessage<CreateRoomRequest>()
            val room = rooms.createRoom(call.clientIp(config.trustProxy))
            call.respond(
                HttpStatusCode.Created,
                CreateRoomResponse(room.code, room.hostToken, "${config.publicBaseUrl}/r/${room.code}"),
            )
        }

        route("/{code}") {
            post("/players") {
                call.limitAttempt()
                val request = call.receiveMessage<JoinRequest>()
                val player = rooms.join(call.roomCode(), request.name)
                call.respond(HttpStatusCode.Created, JoinResponse(player.playerId, player.playerToken))
            }

            delete("/players/{playerId}") {
                call.hostCommand {
                    rooms.removePlayer(call.roomCode(), call.bearerToken(), call.parameters["playerId"].orEmpty())
                }
                call.respond(HttpStatusCode.NoContent)
            }

            put("/seating") {
                val request = call.receiveMessage<SeatingRequest>()
                call.hostCommand { rooms.setSeating(call.roomCode(), call.bearerToken(), request.playerIds) }
                call.respond(HttpStatusCode.NoContent)
            }

            put("/script") {
                val request = call.receiveMessage<ScriptRequest>()
                call.hostCommand { rooms.putScript(call.roomCode(), call.bearerToken(), request) }
                call.respond(HttpStatusCode.NoContent)
            }

            put("/round") {
                val request = call.receiveMessage<RoundRequest>()
                val round = call.hostCommand { rooms.putRound(call.roomCode(), call.bearerToken(), request) }
                call.respond(RoundResponse(round.roundId, round.number, round.revision))
            }

            delete("/round") {
                call.hostCommand { rooms.dropRound(call.roomCode(), call.bearerToken()) }
                call.respond(HttpStatusCode.NoContent)
            }

            delete {
                call.hostCommand { rooms.closeRoom(call.roomCode(), call.bearerToken()) }
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}

fun rateLimited() = ApiException(ErrorCode.RATE_LIMITED, "Too many requests, try again in a minute")

private fun ApplicationCall.roomCode(): String = parameters["code"].orEmpty().uppercase()

private fun ApplicationCall.bearerToken(): String? =
    request.headers[HttpHeaders.Authorization]
        ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
        ?.substring("Bearer ".length)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

/**
 * Reads a size-limited JSON body. The version is checked before the shape: a client with another
 * protocol version must learn that, not get a generic parse error. Bodies are never logged.
 */
private suspend inline fun <reified T> ApplicationCall.receiveMessage(): T {
    val bytes = receiveChannel().readRemaining(MAX_BODY_BYTES + 1L).readByteArray()
    if (bytes.size > MAX_BODY_BYTES) {
        throw ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "Body is larger than $MAX_BODY_BYTES bytes")
    }
    try {
        val json = ProtocolJson.parseToJsonElement(bytes.decodeToString()).jsonObject
        val version = json["protocolVersion"]?.jsonPrimitive?.intOrNull
            ?: throw ApiException(ErrorCode.BAD_REQUEST, "protocolVersion is required")
        if (version != PROTOCOL_VERSION) {
            throw ApiException(ErrorCode.UNSUPPORTED_PROTOCOL, "Server speaks protocol $PROTOCOL_VERSION")
        }
        return ProtocolJson.decodeFromJsonElement<T>(json)
    } catch (e: SerializationException) {
        throw ApiException(ErrorCode.BAD_REQUEST, "Invalid request body")
    } catch (e: IllegalArgumentException) {
        // thrown by jsonObject and jsonPrimitive for a value of another kind
        throw ApiException(ErrorCode.BAD_REQUEST, "Invalid request body")
    }
}
