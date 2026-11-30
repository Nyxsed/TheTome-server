package ru.nyxsed.thetome.server

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.room.RoomService
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals

private const val WAIT_MILLIS = 5_000L

class TestRoom(val code: String, val hostToken: String)

class TestPlayer(val id: String, val token: String)

/** A client of a server under test, speaking the protocol the way the app and the web page do. */
class ServerHarness(
    val client: HttpClient,
    val rooms: RoomService,
    val time: AtomicLong,
) {
    suspend fun postJson(path: String, body: String, ip: String? = null): HttpResponse = client.post(path) {
        contentType(ContentType.Application.Json)
        if (ip != null) headers.append("X-Forwarded-For", ip)
        setBody(body)
    }

    suspend fun createRoom(): TestRoom {
        val response = postJson("/api/v1/rooms", """{"protocolVersion":1}""")
        assertEquals(HttpStatusCode.Created, response.status)
        val body = response.json()
        return TestRoom(body.string("roomCode"), body.string("hostToken"))
    }

    suspend fun tryJoin(code: String, name: String): HttpResponse =
        postJson("/api/v1/rooms/$code/players", """{"protocolVersion":1,"name":"$name"}""")

    suspend fun join(room: TestRoom, name: String): TestPlayer {
        val response = tryJoin(room.code, name)
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        val body = response.json()
        return TestPlayer(body.string("playerId"), body.string("playerToken"))
    }

    suspend fun removePlayer(code: String, token: String?, playerId: String): HttpResponse =
        client.delete("/api/v1/rooms/$code/players/$playerId") { token?.let { bearerAuth(it) } }

    suspend fun setSeating(room: TestRoom, ids: List<String>): HttpResponse =
        client.put("/api/v1/rooms/${room.code}/seating") {
            bearerAuth(room.hostToken)
            contentType(ContentType.Application.Json)
            setBody("""{"protocolVersion":1,"playerIds":[${ids.joinToString { "\"$it\"" }}]}""")
        }

    suspend fun closeRoom(code: String, token: String?): HttpResponse =
        client.delete("/api/v1/rooms/$code") { token?.let { bearerAuth(it) } }

    /** An open socket that has not said hello yet. */
    suspend fun socket(ip: String? = null): DefaultClientWebSocketSession =
        client.webSocketSession("/ws") { if (ip != null) headers.append("X-Forwarded-For", ip) }

    suspend fun connect(role: String, code: String, token: String): DefaultClientWebSocketSession =
        socket().also { it.send(hello(role, code, token)) }

    suspend fun connectHost(room: TestRoom) = connect("host", room.code, room.hostToken)

    suspend fun connectPlayer(room: TestRoom, player: TestPlayer) = connect("player", room.code, player.token)
}

fun hello(role: String, code: String, token: String, version: Int = 1) =
    """{"type":"hello","protocolVersion":$version,"role":"$role","roomCode":"$code","token":"$token"}"""

fun withServer(
    configure: AppConfig.() -> AppConfig = { this },
    helloTimeoutMillis: Long = WAIT_MILLIS,
    block: suspend ServerHarness.() -> Unit,
) = testApplication {
    val config = AppConfig.fromEnv(emptyMap()).configure()
    val time = AtomicLong(1_000_000)
    val rooms = RoomService(config, clock = time::get)
    application { module(config, rooms, helloTimeoutMillis) }
    val client = createClient { install(WebSockets) }
    ServerHarness(client, rooms, time).block()
}

suspend fun HttpResponse.json(): JsonObject = ProtocolJson.parseToJsonElement(bodyAsText()).jsonObject

suspend fun HttpResponse.errorCode(): String = json().getValue("error").jsonObject.string("code")

fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content

fun JsonObject.players(): List<JsonObject> = getValue("players").jsonArray.map { it.jsonObject }

fun JsonObject.names(): List<String> = players().map { it.string("name") }

fun JsonObject.online(name: String): Boolean =
    players().single { it.string("name") == name }.string("online").toBoolean()

suspend fun DefaultClientWebSocketSession.nextText(): String =
    withTimeout(WAIT_MILLIS) { (incoming.receive() as Frame.Text).readText() }

suspend fun DefaultClientWebSocketSession.nextMessage(): JsonObject =
    ProtocolJson.parseToJsonElement(nextText()).jsonObject

/** Skips intermediate states until one satisfies [condition]. */
suspend fun DefaultClientWebSocketSession.awaitMessage(condition: (JsonObject) -> Boolean): JsonObject =
    withTimeout(WAIT_MILLIS) {
        var message = nextMessage()
        while (!condition(message)) message = nextMessage()
        message
    }

suspend fun DefaultClientWebSocketSession.awaitClose(): CloseReason? =
    withTimeout(WAIT_MILLIS) {
        for (frame in incoming) Unit
        closeReason.await()
    }
