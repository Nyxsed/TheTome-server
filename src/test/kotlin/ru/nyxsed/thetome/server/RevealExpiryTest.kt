package ru.nyxsed.thetome.server

import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertEquals

private const val REVEAL_MILLIS = 1_000L

class RevealExpiryTest {

    @Test
    fun `with reveal again off the server takes the seen role away`() =
        withServer({ copy(allowRevealAgain = false, revealSeconds = 1) }) {
            val room = createRoom()
            val anna = join(room, "Аня")
            putRound(room, ROUND_1, anna to role("chef"))
            val socket = connectPlayer(room, anna).apply { nextMessage() }
            val host = connectHost(room).apply { awaitMessage { it.flag("Аня", "online") } }
            socket.reportRevealed(ROUND_1, 1)
            host.awaitMessage { it.flag("Аня", "seen") }

            // still inside the window, a reload may show the role
            assertEquals("name-chef", connectPlayer(room, anna).nextMessage().shownRoleName())
            val reloaded = connectPlayer(room, anna).apply { nextMessage() }

            time.addAndGet(REVEAL_MILLIS)

            // pushed by the server, nothing else happens in the room
            val pushed = reloaded.nextMessage()
            assertEquals(JsonNull, pushed.round()["role"])
            assertEquals("true", pushed.round().string("roleExpired"))
            assertEquals("assigned", pushed.string("phase"))

            val later = connectPlayer(room, anna).nextMessage()
            assertEquals(null, later.shownRoleName())
        }

    @Test
    fun `unseen role never expires`() = withServer({ copy(allowRevealAgain = false, revealSeconds = 1) }) {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))

        time.addAndGet(100 * REVEAL_MILLIS)

        assertEquals("name-chef", connectPlayer(room, anna).nextMessage().shownRoleName())
    }

    @Test
    fun `a changed role can be seen again after the old one expired`() =
        withServer({ copy(allowRevealAgain = false, revealSeconds = 1) }) {
            val room = createRoom()
            val anna = join(room, "Аня")
            putRound(room, ROUND_1, anna to role("chef"))
            val host = connectHost(room).apply { nextMessage() }
            connectPlayer(room, anna).apply { nextMessage() }.reportRevealed(ROUND_1, 1)
            host.awaitMessage { it.flag("Аня", "seen") }
            time.addAndGet(REVEAL_MILLIS)

            putRound(room, ROUND_1, anna to role("imp"))

            assertEquals("name-imp", connectPlayer(room, anna).nextMessage().shownRoleName())
        }

    @Test
    fun `with reveal again on a seen role stays`() = withServer({ copy(revealSeconds = 1) }) {
        val room = createRoom()
        val anna = join(room, "Аня")
        putRound(room, ROUND_1, anna to role("chef"))
        val host = connectHost(room).apply { nextMessage() }
        connectPlayer(room, anna).apply { nextMessage() }.reportRevealed(ROUND_1, 1)
        host.awaitMessage { it.flag("Аня", "seen") }

        time.addAndGet(100 * REVEAL_MILLIS)

        assertEquals("name-chef", connectPlayer(room, anna).nextMessage().shownRoleName())
    }
}
