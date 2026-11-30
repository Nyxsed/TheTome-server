package ru.nyxsed.thetome.server

import io.ktor.http.HttpStatusCode
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import ru.nyxsed.thetome.server.protocol.CloseCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

class LobbySocketTest {

    @Test
    fun `host sees players join, come online and go offline`() = withServer {
        val room = createRoom()
        val host = connectHost(room)
        assertEquals(emptyList(), host.nextMessage().names())

        val player = join(room, "Аня")
        val joined = host.awaitMessage { it.names() == listOf("Аня") }
        assertFalse(joined.online("Аня"))

        val socket = connectPlayer(room, player)
        host.awaitMessage { it.online("Аня") }

        socket.close()
        host.awaitMessage { !it.online("Аня") }
    }

    @Test
    fun `player snapshot is about this player only`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")

        val text = connectPlayer(room, anna).nextText()

        listOf("Борис", boris.id, boris.token, anna.token, room.hostToken).forEach {
            assertFalse(it in text, "snapshot leaks $it")
        }
    }

    @Test
    fun `player snapshot shows the lobby and the reveal settings`() =
        withServer({ copy(revealSeconds = 30, allowRevealAgain = false) }) {
            val room = createRoom()
            val player = join(room, "Аня")

            val snapshot = connectPlayer(room, player).nextMessage()

            assertEquals("player.snapshot", snapshot.string("type"))
            assertEquals("waiting", snapshot.string("phase"))
            assertEquals(JsonNull, snapshot["round"])
            assertEquals("Аня", snapshot.getValue("you").jsonObject.string("name"))
            val reveal = snapshot.getValue("reveal").jsonObject
            assertEquals("30", reveal.string("seconds"))
            assertEquals("false", reveal.string("allowAgain"))
        }

    @Test
    fun `reconnect with the same token restores the player`() = withServer {
        val room = createRoom()
        val player = join(room, "Аня")
        connectPlayer(room, player).apply {
            nextMessage()
            close()
        }

        val snapshot = connectPlayer(room, player).nextMessage()

        assertEquals(player.id, snapshot.getValue("you").jsonObject.string("playerId"))
        assertEquals(listOf("Аня"), connectHost(room).nextMessage().names())
    }

    @Test
    fun `newer connection replaces the older one and the player stays online`() = withServer {
        val room = createRoom()
        val player = join(room, "Аня")
        val first = connectPlayer(room, player)
        first.nextMessage()

        val second = connectPlayer(room, player)
        second.nextMessage()

        assertEquals(CloseCodes.REPLACED, first.awaitClose()?.code)
        assertEquals(true, connectHost(room).nextMessage().online("Аня"))
    }

    @Test
    fun `newer host connection replaces the older one`() = withServer {
        val room = createRoom()
        val first = connectHost(room)
        first.nextMessage()

        connectHost(room).nextMessage()

        assertEquals(CloseCodes.REPLACED, first.awaitClose()?.code)
    }

    @Test
    fun `seating changes the order in the host snapshot`() = withServer {
        val room = createRoom()
        val first = join(room, "Аня")
        val second = join(room, "Борис")
        val host = connectHost(room)
        assertEquals(listOf("Аня", "Борис"), host.nextMessage().names())

        setSeating(room, listOf(second.id, first.id))

        host.awaitMessage { it.names() == listOf("Борис", "Аня") }
    }

    @Test
    fun `removed player is disconnected and can't come back with the old token`() = withServer {
        val room = createRoom()
        val player = join(room, "Аня")
        val socket = connectPlayer(room, player)
        socket.nextMessage()
        val host = connectHost(room)

        assertEquals(HttpStatusCode.NoContent, removePlayer(room.code, room.hostToken, player.id).status)

        assertEquals(CloseCodes.KICKED, socket.awaitClose()?.code)
        host.awaitMessage { it.names().isEmpty() }
        assertEquals(CloseCodes.UNAUTHORIZED, connectPlayer(room, player).awaitClose()?.code)
        // the name is free again
        join(room, "Аня")
    }

    @Test
    fun `closing the room tells everybody and forgets it`() = withServer {
        val room = createRoom()
        val player = join(room, "Аня")
        val socket = connectPlayer(room, player)
        socket.nextMessage()
        val host = connectHost(room)
        host.nextMessage()

        assertEquals(HttpStatusCode.NoContent, closeRoom(room.code, room.hostToken).status)

        listOf(socket, host).forEach {
            val message = it.awaitMessage { message -> message.string("type") == "room.closed" }
            assertEquals("closed_by_host", message.string("reason"))
            assertEquals(CloseCodes.ROOM_CLOSED, it.awaitClose()?.code)
        }
        assertEquals(CloseCodes.ROOM_NOT_FOUND, connectPlayer(room, player).awaitClose()?.code)
    }

    @Test
    fun `wrong credentials close the socket`() = withServer {
        val room = createRoom()
        val other = createRoom()
        val player = join(room, "Аня")

        listOf(
            "host" to player.token,
            "host" to other.hostToken,
            "player" to room.hostToken,
            "player" to "wrong",
            "admin" to room.hostToken,
        ).forEach { (role, token) ->
            val socket = connect(role, room.code, token)
            assertEquals("error", socket.nextMessage().string("type"))
            assertEquals(CloseCodes.UNAUTHORIZED, socket.awaitClose()?.code, "$role $token")
        }
        assertEquals(CloseCodes.ROOM_NOT_FOUND, connect("player", "ZZZZZ", player.token).awaitClose()?.code)
    }

    @Test
    fun `first message must be a hello of the same protocol`() = withServer {
        val room = createRoom()

        suspend fun closeCodeFor(firstMessage: String): Short? {
            val socket = socket()
            socket.send(firstMessage)
            return socket.awaitClose()?.code
        }

        assertEquals(CloseCodes.UNAUTHORIZED, closeCodeFor("hi"))
        assertEquals(CloseCodes.UNAUTHORIZED, closeCodeFor("""{"type":"hello","protocolVersion":1}"""))
        assertEquals(
            CloseCodes.UNSUPPORTED_PROTOCOL,
            closeCodeFor(hello("host", room.code, room.hostToken, version = 2)),
        )
    }

    @Test
    fun `silent socket is closed after the hello timeout`() = withServer(helloTimeoutMillis = 200) {
        val reason = socket().awaitClose()

        assertNotNull(reason)
        assertEquals(CloseCodes.UNAUTHORIZED, reason.code)
    }
}
