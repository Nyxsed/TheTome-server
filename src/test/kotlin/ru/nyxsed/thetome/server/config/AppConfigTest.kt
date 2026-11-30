package ru.nyxsed.thetome.server.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppConfigTest {

    @Test
    fun `empty environment gives defaults`() {
        val config = AppConfig.fromEnv(emptyMap())

        assertEquals(8080, config.port)
        assertEquals("http://localhost:8080", config.publicBaseUrl)
        assertEquals(60, config.revealSeconds)
        assertTrue(config.allowRevealAgain)
        assertEquals(12, config.roomTtlHours)
        assertEquals(20, config.maxPlayersPerRoom)
    }

    @Test
    fun `variables override defaults`() {
        val config = AppConfig.fromEnv(
            mapOf(
                "PORT" to "9000",
                "PUBLIC_BASE_URL" to "https://tome.example.com/",
                "REVEAL_SECONDS" to "30",
                "ALLOW_REVEAL_AGAIN" to "FALSE",
                "ROOM_TTL_HOURS" to "2",
                "MAX_PLAYERS_PER_ROOM" to "15",
            )
        )

        assertEquals(9000, config.port)
        assertEquals("https://tome.example.com", config.publicBaseUrl)
        assertEquals(30, config.revealSeconds)
        assertFalse(config.allowRevealAgain)
        assertEquals(2, config.roomTtlHours)
        assertEquals(15, config.maxPlayersPerRoom)
    }

    @Test
    fun `blank value counts as missing and default address follows the port`() {
        val config = AppConfig.fromEnv(mapOf("PORT" to "9000", "PUBLIC_BASE_URL" to "  "))

        assertEquals("http://localhost:9000", config.publicBaseUrl)
    }

    @Test
    fun `invalid values fail with the variable name`() {
        val invalid = listOf(
            "PORT" to "abc",
            "LOG_LEVEL" to "verbose",
            "PORT" to "70000",
            "REVEAL_SECONDS" to "0",
            "ALLOW_REVEAL_AGAIN" to "yes",
            "ROOM_TTL_HOURS" to "-1",
            "MAX_PLAYERS_PER_ROOM" to "1000",
            "PUBLIC_BASE_URL" to "tome.example.com",
            "PUBLIC_BASE_URL" to "ftp://tome.example.com",
            "PUBLIC_BASE_URL" to "https://tome.example.com/?a=1",
        )

        invalid.forEach { (name, value) ->
            val error = assertFailsWith<IllegalArgumentException>("$name=$value") {
                AppConfig.fromEnv(mapOf(name to value))
            }
            assertTrue(error.message.orEmpty().startsWith(name), error.message)
        }
    }
}
