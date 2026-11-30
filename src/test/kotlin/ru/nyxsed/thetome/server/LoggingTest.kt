package ru.nyxsed.thetome.server

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.websocket.close
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoggingTest {

    @Test
    fun `tokens, player names and roles stay out of the logs even at TRACE`() {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val oldLevel = root.level
        root.level = Level.TRACE
        root.addAppender(appender)
        val secrets = mutableListOf("Секретное Имя")
        val roleMarker = "hidden_marker"
        try {
            withServer {
                val room = createRoom()
                val player = join(room, secrets.first())
                secrets += listOf(room.hostToken, player.token)
                connectHost(room).apply { nextMessage() }.close()
                putRound(room, ROUND_1, player to role(roleMarker))
                connectPlayer(room, player).apply {
                    nextMessage()
                    reportRevealed(ROUND_1, 1)
                }.close()
                putRound(room, ROUND_1, player to role(roleMarker).copy(team = roleMarker))
                putRoundBody(room, """{"protocolVersion":1,"roundId":"$ROUND_1","ability":"$roleMarker" oops""")
                dropRound(room)
                secrets += roleMarker
                connect("player", room.code, "wrong").awaitClose()
                postJson("/api/v1/rooms/${room.code}/players", """{"name":"${secrets.first()}" oops""")
                closeRoom(room.code, room.hostToken)
            }
        } finally {
            root.detachAppender(appender)
            root.level = oldLevel
        }

        val log = synchronized(appender) { appender.list.toList() }
            .joinToString("\n") { it.formattedMessage + " " + it.throwableProxy?.message.orEmpty() }
        assertTrue("created" in log, "nothing was captured")
        secrets.forEach { assertFalse(it in log, "the log contains $it") }
    }
}
