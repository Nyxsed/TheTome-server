package ru.nyxsed.thetome.server

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.serialization.json.jsonObject
import ru.nyxsed.thetome.server.protocol.RoleText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class RoundTest {

    @Test
    fun `every player gets their own role`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        val annaSocket = connectPlayer(room, anna).apply { nextMessage() }
        val borisSocket = connectPlayer(room, boris).apply { nextMessage() }

        val response = putRound(room, ROUND_1, anna to role("chef"), boris to role("imp"))

        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals("1", response.json().string("number"))
        assertEquals("1", response.json().string("revision"))
        val snapshot = annaSocket.nextMessage()
        assertEquals("assigned", snapshot.string("phase"))
        assertEquals("ru", snapshot.round().string("locale"))
        assertEquals("false", snapshot.round().string("roleExpired"))
        val shown = snapshot.round().getValue("role").jsonObject
        assertEquals("icon_chef", shown.string("key"))
        assertEquals("ability-chef", shown.string("ability"))
        assertEquals("townsfolk", shown.string("team"))
        val english = shown.getValue("translations").jsonObject.getValue("en").jsonObject
        assertEquals("en-name-chef", english.string("name"))
        assertEquals("en-ability-chef", english.string("ability"))
        assertEquals("name-imp", borisSocket.nextMessage().shownRoleName())
    }

    @Test
    fun `a round with a bad translation is refused`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val chef = role("chef")

        listOf(
            mapOf("de" to RoleText("Koch", "Fähigkeit")),
            mapOf("en" to RoleText(" ", "ability")),
            mapOf("en" to RoleText("Chef", "a".repeat(1001))),
        ).forEach {
            assertEquals("INVALID_ROLE", putRound(room, ROUND_1, anna to chef.copy(translations = it)).errorCode())
        }
        assertEquals(HttpStatusCode.OK, putRound(room, ROUND_1, anna to chef.copy(translations = emptyMap())).status)
    }

    @Test
    fun `player without an assignment keeps waiting, including a late joiner`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        putRound(room, ROUND_1, anna to role("chef"))
        val late = join(room, "Вера")

        listOf(boris, late).forEach {
            val snapshot = connectPlayer(room, it).nextMessage()
            assertEquals("waiting", snapshot.string("phase"))
            assertNull(snapshot.roundOrNull())
        }
    }

    @Test
    fun `reconnect restores the role`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        connectPlayer(room, anna).apply { nextMessage() }.close()

        assertEquals("name-chef", connectPlayer(room, anna).nextMessage().shownRoleName())
    }

    @Test
    fun `repeating the same request changes nothing`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        val socket = connectPlayer(room, anna).apply { nextMessage() }

        val retry = putRound(room, ROUND_1, anna to role("chef")).json()

        assertEquals("1", retry.string("number"))
        assertEquals("1", retry.string("revision"))
        socket.assertSilent()
    }

    @Test
    fun `changing one role is invisible to the other players`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        putRound(room, ROUND_1, anna to role("chef"), boris to role("monk"))
        val annaSocket = connectPlayer(room, anna).apply { nextMessage() }
        val borisSocket = connectPlayer(room, boris).apply { nextMessage() }

        val response = putRound(room, ROUND_1, anna to role("chef"), boris to role("imp")).json()

        assertEquals("2", response.string("revision"))
        assertEquals("1", response.string("number"))
        val changed = borisSocket.nextMessage()
        assertEquals("name-imp", changed.shownRoleName())
        assertEquals("2", changed.round().string("revision"))
        // not even a revision bump, which would tell that somebody's role has changed
        annaSocket.assertSilent()
        assertEquals("1", connectPlayer(room, anna).nextMessage().round().string("revision"))
    }

    @Test
    fun `new game sends everybody to waiting and the next round is numbered further`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        val socket = connectPlayer(room, anna).apply { nextMessage() }
        val host = connectHost(room).apply { nextMessage() }

        assertEquals(HttpStatusCode.NoContent, dropRound(room).status)

        assertEquals("waiting", socket.nextMessage().string("phase"))
        host.awaitMessage { it.roundOrNull() == null && !it.flag("Аня", "hasRole") }
        assertEquals(HttpStatusCode.NoContent, dropRound(room).status)

        assertEquals("2", putRound(room, ROUND_2, anna to role("imp")).json().string("number"))
        assertEquals("name-imp", socket.nextMessage().shownRoleName())
    }

    @Test
    fun `a new roundId replaces the round without going through waiting`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        val socket = connectPlayer(room, anna).apply { nextMessage() }

        assertEquals("2", putRound(room, ROUND_2, anna to role("chef")).json().string("number"))

        assertEquals(ROUND_2, socket.nextMessage().round().string("roundId"))
    }

    @Test
    fun `a late retry can't bring a finished round back`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        dropRound(room)

        assertEquals("ROUND_FINISHED", putRound(room, ROUND_1, anna to role("chef")).errorCode())

        putRound(room, ROUND_2, anna to role("imp"))
        assertEquals("ROUND_FINISHED", putRound(room, ROUND_1, anna to role("chef")).errorCode())
        assertEquals("name-imp", connectPlayer(room, anna).nextMessage().shownRoleName())
    }

    @Test
    fun `assignment for an unknown player rejects the whole request`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")

        val response = putRound(room, ROUND_1, anna to role("chef"), TestPlayer("p_gone", "") to role("imp"))

        assertEquals("PLAYERS_CHANGED", response.errorCode())
        assertEquals("waiting", connectPlayer(room, anna).nextMessage().string("phase"))
    }

    @Test
    fun `removed player disappears from the round`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        putRound(room, ROUND_1, anna to role("chef"), boris to role("imp"))

        removePlayer(room.code, room.hostToken, boris.id)

        assertEquals("PLAYERS_CHANGED", putRound(room, ROUND_1, anna to role("chef"), boris to role("imp")).errorCode())
        // the server already holds exactly this content
        assertEquals("1", putRound(room, ROUND_1, anna to role("chef")).json().string("revision"))
    }

    @Test
    fun `invalid rounds are rejected without quoting the role`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val valid = role("chef")

        suspend fun expect(code: String, body: String) {
            val response = putRoundBody(room, body)
            assertEquals(code, response.errorCode())
            assertFalse("chef" in response.bodyAsText(), response.bodyAsText())
        }

        listOf(
            valid.copy(key = "icon_../chef"),
            valid.copy(key = "chef"),
            valid.copy(name = "  "),
            valid.copy(name = "chef".repeat(17)),
            valid.copy(ability = "chef".repeat(251)),
            valid.copy(team = "chef"),
            valid.copy(alignment = "chef"),
        ).forEach { expect("INVALID_ROLE", roundBody(ROUND_1, anna to it)) }

        expect("BAD_REQUEST", roundBody("round-chef", anna to valid))
        expect("BAD_REQUEST", roundBody(ROUND_1, anna to valid, locale = "chef"))
        expect("BAD_REQUEST", roundBody(ROUND_1, anna to valid, anna to valid))
        expect("BAD_REQUEST", """{"protocolVersion":1,"roundId":"$ROUND_1","locale":"ru","assignments":"chef"}""")
        assertEquals("waiting", connectPlayer(room, anna).nextMessage().string("phase"))
    }

    @Test
    fun `largest allowed table fits the body limit`() = withServer {
        val room = createRoom()
        val players = (1..20).map { join(room, "Игрок $it") }
        val long = role("chef").copy(name = "Я".repeat(64), ability = "Я".repeat(1000))

        val response = putRound(room, ROUND_1, *players.map { it to long }.toTypedArray())

        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    @Test
    fun `host sees who has seen the role`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        val host = connectHost(room).apply { nextMessage() }
        putRound(room, ROUND_1, anna to role("chef"), boris to role("imp"))
        host.awaitMessage { it.flag("Аня", "hasRole") && !it.flag("Аня", "seen") }
        val socket = connectPlayer(room, anna).apply { nextMessage() }

        socket.reportRevealed(ROUND_1, 1)

        val seen = host.awaitMessage { it.flag("Аня", "seen") }
        assertFalse(seen.flag("Борис", "seen"))
    }

    @Test
    fun `outdated and broken reveal reports are ignored`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        val socket = connectPlayer(room, anna).apply { nextMessage() }
        val host = connectHost(room).apply { awaitMessage { it.flag("Аня", "online") } }

        socket.reportRevealed(ROUND_2, 1)
        socket.reportRevealed(ROUND_1, 2)
        socket.send("not json")
        socket.send("[]")
        socket.send("""{"type":"role.revealed"}""")

        host.assertSilent()
        // the connection survives all of that
        socket.reportRevealed(ROUND_1, 1)
        host.awaitMessage { it.flag("Аня", "seen") }
    }

    @Test
    fun `changing a role clears the seen mark for that player only`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        putRound(room, ROUND_1, anna to role("chef"), boris to role("monk"))
        val host = connectHost(room).apply { nextMessage() }
        listOf(anna, boris).forEach {
            connectPlayer(room, it).apply { nextMessage() }.reportRevealed(ROUND_1, 1)
        }
        host.awaitMessage { it.flag("Аня", "seen") && it.flag("Борис", "seen") }

        putRound(room, ROUND_1, anna to role("chef"), boris to role("imp"))

        val updated = host.awaitMessage { !it.flag("Борис", "seen") }
        assertEquals(true, updated.flag("Аня", "seen"))
    }
}
