package ru.nyxsed.thetome.server

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import ru.nyxsed.thetome.server.room.Secrets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RoomApiTest {

    @Test
    fun `new room gets a readable code, a secret token and a join link`() =
        withServer({ copy(publicBaseUrl = "https://tome.example.com") }) {
            val response = postJson("/api/v1/rooms", """{"protocolVersion":1}""")

            assertEquals(HttpStatusCode.Created, response.status)
            val body = response.json()
            val code = body.string("roomCode")
            assertEquals(Secrets.CODE_LENGTH, code.length)
            assertTrue(code.all { it in Secrets.CODE_ALPHABET }, code)
            assertTrue(body.string("hostToken").length >= 40)
            assertEquals("https://tome.example.com/r/$code", body.string("joinUrl"))
            assertEquals("1", body.string("protocolVersion"))
            assertNotEquals(code, createRoom().code)
        }

    @Test
    fun `join works with a lowercase code and gives distinct credentials`() = withServer {
        val room = createRoom()

        val first = join(room, "Аня")
        val response = tryJoin(room.code.lowercase(), "Борис")

        assertEquals(HttpStatusCode.Created, response.status)
        assertNotEquals(first.id, response.json().string("playerId"))
        assertNotEquals(first.token, response.json().string("playerToken"))
    }

    @Test
    fun `bad names and full rooms are rejected`() = withServer({ copy(maxPlayersPerRoom = 2) }) {
        val room = createRoom()
        join(room, "Аня")

        suspend fun errorFor(name: String) = tryJoin(room.code, name).errorCode()

        assertEquals("NAME_TAKEN", errorFor("  АНЯ "))
        assertEquals("INVALID_NAME", errorFor("   "))
        assertEquals("INVALID_NAME", errorFor("x".repeat(25)))
        join(room, "Борис")
        assertEquals("ROOM_FULL", errorFor("Вера"))
    }

    @Test
    fun `unknown room gives ROOM_NOT_FOUND`() = withServer {
        val response = tryJoin("ZZZZZ", "Аня")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("ROOM_NOT_FOUND", response.errorCode())
    }

    @Test
    fun `broken bodies are rejected with a protocol error`() = withServer {
        suspend fun errorFor(body: String) = postJson("/api/v1/rooms", body).errorCode()

        assertEquals("BAD_REQUEST", errorFor(""))
        assertEquals("BAD_REQUEST", errorFor("{oops"))
        assertEquals("BAD_REQUEST", errorFor("[1]"))
        assertEquals("BAD_REQUEST", errorFor("{}"))
        assertEquals("BAD_REQUEST", errorFor("""{"protocolVersion":{}}"""))
        assertEquals("UNSUPPORTED_PROTOCOL", errorFor("""{"protocolVersion":2}"""))
        assertEquals("PAYLOAD_TOO_LARGE", errorFor("""{"protocolVersion":1,"x":"${"a".repeat(70_000)}"}"""))

        val missingName = postJson("/api/v1/rooms/${createRoom().code}/players", """{"protocolVersion":1}""")
        assertEquals("BAD_REQUEST", missingName.errorCode())
    }

    @Test
    fun `host commands need the token of this very room`() = withServer {
        val room = createRoom()
        val other = createRoom()
        val player = join(room, "Аня")

        listOf(null, "wrong", other.hostToken, player.token).forEach { token ->
            val remove = removePlayer(room.code, token, player.id)
            assertEquals(HttpStatusCode.Unauthorized, remove.status, remove.bodyAsText())
            assertEquals(HttpStatusCode.Unauthorized, closeRoom(room.code, token).status)
        }
        val seating = setSeating(TestRoom(room.code, other.hostToken), listOf(player.id))
        assertEquals(HttpStatusCode.Unauthorized, seating.status)
    }

    @Test
    fun `removing an unknown player gives PLAYER_NOT_FOUND`() = withServer {
        val room = createRoom()

        assertEquals("PLAYER_NOT_FOUND", removePlayer(room.code, room.hostToken, "p_nobody").errorCode())
    }

    @Test
    fun `seating must list every player exactly once`() = withServer {
        val room = createRoom()
        val first = join(room, "Аня")
        val second = join(room, "Борис")

        listOf(
            listOf(first.id),
            listOf(first.id, first.id),
            listOf(first.id, second.id, "p_extra"),
            listOf(first.id, second.id, second.id),
        ).forEach { ids ->
            assertEquals("PLAYERS_CHANGED", setSeating(room, ids).errorCode(), ids.toString())
        }
        assertEquals(HttpStatusCode.NoContent, setSeating(room, listOf(second.id, first.id)).status)
    }
}
