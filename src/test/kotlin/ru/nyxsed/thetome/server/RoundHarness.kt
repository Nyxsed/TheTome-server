package ru.nyxsed.thetome.server

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.websocket.Frame
import io.ktor.websocket.send
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.protocol.RoleAssignment
import ru.nyxsed.thetome.server.protocol.RoundRequest
import ru.nyxsed.thetome.server.protocol.RoleText
import ru.nyxsed.thetome.server.protocol.ShownRole
import kotlin.test.assertNull

const val ROUND_1 = "11111111-1111-4111-8111-111111111111"
const val ROUND_2 = "22222222-2222-4222-8222-222222222222"

private const val SILENCE_MILLIS = 400L

/** A role whose every text field carries the [marker], so a leak is easy to find. */
fun role(marker: String) = ShownRole(
    key = "icon_$marker",
    name = "name-$marker",
    ability = "ability-$marker",
    team = "townsfolk",
    translations = mapOf("en" to RoleText("en-name-$marker", "en-ability-$marker")),
)

fun roundBody(roundId: String, vararg roles: Pair<TestPlayer, ShownRole>, locale: String = "ru"): String =
    ProtocolJson.encodeToString(
        RoundRequest(1, roundId, locale, roles.map { RoleAssignment(it.first.id, it.second) })
    )

suspend fun ServerHarness.putRoundBody(room: TestRoom, body: String, token: String? = room.hostToken): HttpResponse =
    client.put("/api/v1/rooms/${room.code}/round") {
        token?.let { bearerAuth(it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }

suspend fun ServerHarness.putRound(
    room: TestRoom,
    roundId: String,
    vararg roles: Pair<TestPlayer, ShownRole>,
): HttpResponse = putRoundBody(room, roundBody(roundId, *roles))

suspend fun ServerHarness.dropRound(room: TestRoom, token: String? = room.hostToken): HttpResponse =
    client.delete("/api/v1/rooms/${room.code}/round") { token?.let { bearerAuth(it) } }

suspend fun DefaultClientWebSocketSession.reportRevealed(roundId: String, revision: Int) {
    send("""{"type":"role.revealed","protocolVersion":1,"roundId":"$roundId","revision":$revision}""")
}

suspend fun DefaultClientWebSocketSession.assertSilent() {
    val frame: Frame? = withTimeoutOrNull(SILENCE_MILLIS) { incoming.receive() }
    assertNull(frame, "expected no message")
}

fun JsonObject.roundOrNull(): JsonObject? = get("round")?.takeIf { it != JsonNull }?.jsonObject

fun JsonObject.round(): JsonObject = roundOrNull() ?: error("no round in $this")

fun JsonObject.shownRoleName(): String? =
    round()["role"]?.takeIf { it != JsonNull }?.jsonObject?.string("name")

fun JsonObject.flag(player: String, name: String): Boolean =
    players().single { it.string("name") == player }.string(name).toBoolean()
