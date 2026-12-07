package ru.nyxsed.thetome.server

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.protocol.ScriptRequest
import ru.nyxsed.thetome.server.protocol.ScriptText
import ru.nyxsed.thetome.server.protocol.ShownRole
import kotlin.test.Test
import kotlin.test.assertEquals

private suspend fun ServerHarness.putScript(
    room: TestRoom,
    token: String? = room.hostToken,
    wikiUrl: String? = "https://example.org/wiki/Trouble_Brewing",
    roles: List<ShownRole> = listOf(role("chef")),
    translations: Map<String, ScriptText> = mapOf("en" to ScriptText("Trouble Brewing EN", "https://example.org/en/TB")),
): HttpResponse = client.put("/api/v1/rooms/${room.code}/script") {
    token?.let { bearerAuth(it) }
    contentType(ContentType.Application.Json)
    setBody(ProtocolJson.encodeToString(ScriptRequest(1, "ru", "Trouble Brewing", wikiUrl, roles, translations)))
}

class ScriptTest {

    @Test
    fun `players get the script before roles and keep it after a new game`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val socket = connectPlayer(room, anna)
        assertEquals(JsonNull, socket.nextMessage()["script"])

        assertEquals(HttpStatusCode.NoContent, putScript(room).status)
        val script = socket.nextMessage().getValue("script").jsonObject
        assertEquals("Trouble Brewing", script.string("name"))
        assertEquals("https://example.org/wiki/Trouble_Brewing", script.string("wikiUrl"))
        val english = script.getValue("translations").jsonObject.getValue("en").jsonObject
        assertEquals("Trouble Brewing EN", english.string("name"))
        assertEquals("https://example.org/en/TB", english.string("wikiUrl"))
        val chef = script.getValue("roles").jsonArray.single().jsonObject
        assertEquals("en-name-chef", chef.getValue("translations").jsonObject.getValue("en").jsonObject.string("name"))

        putRound(room, ROUND_1, anna to role("chef"))
        socket.awaitMessage { it.roundOrNull() != null }
        dropRound(room)
        val waiting = socket.awaitMessage { it.roundOrNull() == null }
        assertEquals(script, waiting.getValue("script").jsonObject)
    }

    @Test
    fun `only the host may send a script`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")

        listOf(null, anna.token, createRoom().hostToken).forEach { token ->
            assertEquals(HttpStatusCode.Unauthorized, putScript(room, token).status)
        }
    }

    @Test
    fun `a script with a bad link or bad roles is refused`() = withServer {
        val room = createRoom()

        listOf("javascript:alert(1)", "http://example.org", "https://a b").forEach {
            assertEquals("BAD_REQUEST", putScript(room, wikiUrl = it).errorCode(), it)
        }
        assertEquals("BAD_REQUEST", putScript(room, roles = emptyList()).errorCode())
        assertEquals("BAD_REQUEST", putScript(room, roles = List(51) { role("chef") }).errorCode())
        assertEquals("INVALID_ROLE", putScript(room, roles = listOf(role("../x"))).errorCode())
        listOf(
            mapOf("de" to ScriptText("Trouble Brewing")),
            mapOf("en" to ScriptText("")),
            mapOf("en" to ScriptText("Trouble Brewing", "javascript:alert(1)")),
        ).forEach {
            assertEquals("BAD_REQUEST", putScript(room, translations = it).errorCode())
        }
        assertEquals(HttpStatusCode.NoContent, putScript(room, wikiUrl = null).status)
    }
}
