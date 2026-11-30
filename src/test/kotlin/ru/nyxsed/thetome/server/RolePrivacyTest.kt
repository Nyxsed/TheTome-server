package ru.nyxsed.thetome.server

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.withTimeoutOrNull
import ru.nyxsed.thetome.server.protocol.CloseCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val QUIET_MILLIS = 400L

class RolePrivacyTest {

    private suspend fun DefaultClientWebSocketSession.drain(): List<String> = buildList {
        while (true) {
            val frame = withTimeoutOrNull(QUIET_MILLIS) { incoming.receive() } ?: break
            add((frame as Frame.Text).readText())
        }
    }

    @Test
    fun `nothing about another role reaches a player or the host during a whole game`() = withServer {
        val room = createRoom()
        val players = (1..5).map { join(room, "Игрок $it") }
        val sockets = players.map { connectPlayer(room, it) }
        val host = connectHost(room)
        val received = players.map { mutableListOf<String>() }
        val hostReceived = mutableListOf<String>()
        suspend fun collect() {
            sockets.forEachIndexed { index, socket -> received[index] += socket.drain() }
            hostReceived += host.drain()
        }

        // markers: "secret-<player>-<game>"
        suspend fun deal(roundId: String, game: String) {
            val roles = players.mapIndexed { index, player -> player to role("secret_${index}_$game") }
            assertEquals(HttpStatusCode.OK, putRound(room, roundId, *roles.toTypedArray()).status)
            collect()
        }

        deal(ROUND_1, "a")
        sockets.forEach { it.reportRevealed(ROUND_1, 1) }
        collect()
        setSeating(room, players.map { it.id }.reversed())
        dropRound(room)
        collect()
        deal(ROUND_2, "b")

        received.forEachIndexed { index, messages ->
            val all = messages.joinToString("\n")
            assertTrue("secret_${index}_a" in all && "secret_${index}_b" in all, "player $index got no roles")
            players.indices.filter { it != index }.forEach { other ->
                assertFalse("secret_${other}_" in all, "player $index sees the role of player $other")
            }
        }
        assertTrue(hostReceived.isNotEmpty())
        assertFalse("secret_" in hostReceived.joinToString("\n"), "host snapshots must not carry roles")
    }

    @Test
    fun `player credentials can't control rounds`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val other = createRoom()

        listOf(null, anna.token, other.hostToken).forEach { token ->
            val put = putRoundBody(room, roundBody(ROUND_1, anna to role("chef")), token)
            assertEquals(HttpStatusCode.Unauthorized, put.status, put.bodyAsText())
            assertEquals(HttpStatusCode.Unauthorized, dropRound(room, token).status)
        }
        assertEquals(CloseCodes.UNAUTHORIZED, connect("host", room.code, anna.token).awaitClose()?.code)
    }

    @Test
    fun `a socket can't switch to another identity after hello`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        val boris = join(room, "Борис")
        putRound(room, ROUND_1, anna to role("chef"), boris to role("imp"))
        val socket = connectPlayer(room, anna).apply { nextMessage() }

        socket.send(hello("player", room.code, boris.token))
        socket.send(hello("host", room.code, room.hostToken))
        setSeating(room, listOf(boris.id, anna.id))

        assertTrue(socket.drain().none { "name-imp" in it })
    }

    @Test
    fun `role is not revived for the wrong player by a copied playerId`() = withServer {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        removePlayer(room.code, room.hostToken, anna.id)

        // the same name joins again and gets a new identity without the old role
        val again = join(room, "Аня")

        assertEquals("waiting", connectPlayer(room, again).nextMessage().string("phase"))
    }
}
