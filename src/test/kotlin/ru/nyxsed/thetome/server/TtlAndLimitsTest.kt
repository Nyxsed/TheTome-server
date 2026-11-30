package ru.nyxsed.thetome.server

import io.ktor.http.HttpStatusCode
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import ru.nyxsed.thetome.server.protocol.CloseCodes
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HOUR = 3_600_000L

class TtlAndLimitsTest {

    @Test
    fun `idle room expires only after the full TTL`() = withServer({ copy(roomTtlHours = 2) }) {
        val room = createRoom()
        time.addAndGet(2 * HOUR - 1)
        assertEquals(0, rooms.removeExpired())

        time.addAndGet(1)

        assertEquals(1, rooms.removeExpired())
        assertEquals("ROOM_NOT_FOUND", tryJoin(room.code, "Аня").errorCode())
    }

    @Test
    fun `activity restarts the TTL`() = withServer({ copy(roomTtlHours = 2) }) {
        val room = createRoom()
        time.addAndGet(HOUR)
        join(room, "Аня")

        time.addAndGet(2 * HOUR - 1)

        assertEquals(0, rooms.removeExpired())
    }

    @Test
    fun `room with a live connection never expires and the TTL starts after it leaves`() =
        withServer({ copy(roomTtlHours = 2) }) {
            val room = createRoom()
            val player = join(room, "Аня")
            val host = connectHost(room)
            host.nextMessage()
            val socket = connectPlayer(room, player)
            socket.nextMessage()
            time.addAndGet(10 * HOUR)
            assertEquals(0, rooms.removeExpired())

            socket.close()
            host.awaitMessage { !it.online("Аня") }
            host.close()
            // The server notices the host leaving asynchronously
            delay(500)
            assertEquals(0, rooms.removeExpired())
            time.addAndGet(2 * HOUR)

            withTimeout(5_000) {
                while (rooms.removeExpired() == 0) delay(20)
            }
        }

    @Test
    fun `one address can't create unlimited rooms`() = withServer({ copy(maxRoomsPerIp = 2, trustProxy = true) }) {
        suspend fun create(ip: String) = postJson("/api/v1/rooms", """{"protocolVersion":1}""", ip)

        repeat(2) { assertEquals(HttpStatusCode.Created, create("10.0.0.1").status) }

        assertEquals("RATE_LIMITED", create("10.0.0.1").errorCode())
        assertEquals(HttpStatusCode.Created, create("10.0.0.2").status)
    }

    @Test
    fun `forwarded header is ignored without a trusted proxy`() = withServer({ copy(maxRoomsPerIp = 1) }) {
        suspend fun create(ip: String) = postJson("/api/v1/rooms", """{"protocolVersion":1}""", ip)

        assertEquals(HttpStatusCode.Created, create("10.0.0.1").status)

        assertEquals("RATE_LIMITED", create("10.0.0.2").errorCode())
    }

    @Test
    fun `only the address added by the proxy counts`() = withServer({ copy(maxRoomsPerIp = 1, trustProxy = true) }) {
        suspend fun create(ip: String) = postJson("/api/v1/rooms", """{"protocolVersion":1}""", ip)

        assertEquals(HttpStatusCode.Created, create("1.1.1.1, 10.0.0.1").status)

        assertEquals("RATE_LIMITED", create("2.2.2.2, 10.0.0.1").errorCode())
    }

    @Test
    fun `server has a total room limit`() = withServer({ copy(maxRooms = 1) }) {
        createRoom()

        assertEquals(
            HttpStatusCode.TooManyRequests,
            postJson("/api/v1/rooms", """{"protocolVersion":1}""").status,
        )
    }

    @Test
    fun `guessing room codes is rate limited but the host keeps working`() =
        withServer({ copy(attemptsPerMinutePerIp = 5) }) {
            val room = createRoom()

            // creating the room used one attempt of five
            repeat(4) { assertEquals("ROOM_NOT_FOUND", tryJoin("ZZZZ$it", "Аня").errorCode()) }

            assertEquals("RATE_LIMITED", tryJoin(room.code, "Аня").errorCode())
            assertEquals("RATE_LIMITED", removePlayer("ZZZZZ", "guess", "p_x").errorCode())
            val socket = connect("player", "ZZZZZ", "guess")
            assertEquals(CloseCodes.RATE_LIMITED, socket.awaitClose()?.code)
            assertEquals(CloseCodes.RATE_LIMITED, connect("player", room.code, "guess").awaitClose()?.code)
            // a correct token is not affected
            assertEquals("host.snapshot", connectHost(room).nextMessage().string("type"))
            assertEquals(HttpStatusCode.NoContent, closeRoom(room.code, room.hostToken).status)
        }

    @Test
    fun `open connections are limited per address and freed on close`() =
        withServer({ copy(maxConnectionsPerIp = 2, trustProxy = true) }) {
            val first = socket("10.0.0.1")
            socket("10.0.0.1")

            assertEquals(CloseCodes.RATE_LIMITED, socket("10.0.0.1").awaitClose()?.code)

            first.send("bye")
            assertEquals(CloseCodes.UNAUTHORIZED, first.awaitClose()?.code)
            delay(500)
            val replacement = socket("10.0.0.1")
            replacement.send("bye")
            assertEquals(CloseCodes.UNAUTHORIZED, replacement.awaitClose()?.code)
        }
}
