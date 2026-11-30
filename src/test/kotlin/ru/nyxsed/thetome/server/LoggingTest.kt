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
    fun `tokens and player names stay out of the logs even at DEBUG`() {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val oldLevel = root.level
        root.level = Level.DEBUG
        root.addAppender(appender)
        val secrets = mutableListOf("Секретное Имя")
        try {
            withServer {
                val room = createRoom()
                val player = join(room, secrets.first())
                secrets += listOf(room.hostToken, player.token)
                connectHost(room).apply { nextMessage() }.close()
                connectPlayer(room, player).apply { nextMessage() }.close()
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
