package ru.nyxsed.thetome.server.config

import java.net.URI

/** Server settings. All of them come from environment variables, see `.env.example`. */
data class AppConfig(
    val port: Int,
    val publicBaseUrl: String,
    val revealSeconds: Int,
    val allowRevealAgain: Boolean,
    val roomTtlHours: Int,
    val maxPlayersPerRoom: Int,
    val maxRooms: Int,
    val maxRoomsPerIp: Int,
    val maxConnectionsPerIp: Int,
    val attemptsPerMinutePerIp: Int,
    val trustProxy: Boolean,
) {
    companion object {
        /**
         * Reads the config from [env]. A missing or blank variable gets its default.
         * An invalid value fails the startup instead of being silently replaced.
         */
        fun fromEnv(env: Map<String, String> = System.getenv()): AppConfig {
            val port = env.int("PORT", default = 8080, range = 1..65535)
            env.checkLogLevel("LOG_LEVEL")
            return AppConfig(
                port = port,
                publicBaseUrl = env.baseUrl("PUBLIC_BASE_URL", default = "http://localhost:$port"),
                revealSeconds = env.int("REVEAL_SECONDS", default = 60, range = 5..3600),
                allowRevealAgain = env.boolean("ALLOW_REVEAL_AGAIN", default = true),
                roomTtlHours = env.int("ROOM_TTL_HOURS", default = 12, range = 1..720),
                maxPlayersPerRoom = env.int("MAX_PLAYERS_PER_ROOM", default = 20, range = 5..50),
                maxRooms = env.int("MAX_ROOMS", default = 500, range = 1..100_000),
                maxRoomsPerIp = env.int("MAX_ROOMS_PER_IP", default = 10, range = 1..1000),
                // A whole table usually shares one Wi-Fi address, hence the high floor
                maxConnectionsPerIp = env.int("MAX_CONNECTIONS_PER_IP", default = 60, range = 40..10_000),
                attemptsPerMinutePerIp = env.int("ATTEMPTS_PER_MINUTE_PER_IP", default = 60, range = 30..10_000),
                trustProxy = env.boolean("TRUST_PROXY", default = false),
            )
        }

        private fun Map<String, String>.value(name: String): String? =
            this[name]?.trim()?.takeIf { it.isNotEmpty() }

        /** Logback reads this variable itself and turns a typo into DEBUG, so check it here. */
        private fun Map<String, String>.checkLogLevel(name: String) {
            val raw = value(name) ?: return
            require(raw.uppercase() in LOG_LEVELS) {
                "$name must be one of ${LOG_LEVELS.joinToString()}, got '$raw'"
            }
        }

        private val LOG_LEVELS = listOf("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "OFF")

        private fun Map<String, String>.int(name: String, default: Int, range: IntRange): Int {
            val raw = value(name) ?: return default
            val parsed = raw.toIntOrNull()
            require(parsed != null && parsed in range) {
                "$name must be a number from ${range.first} to ${range.last}, got '$raw'"
            }
            return parsed
        }

        private fun Map<String, String>.boolean(name: String, default: Boolean): Boolean {
            val raw = value(name) ?: return default
            return requireNotNull(raw.lowercase().toBooleanStrictOrNull()) {
                "$name must be 'true' or 'false', got '$raw'"
            }
        }

        private fun Map<String, String>.baseUrl(name: String, default: String): String {
            val raw = value(name) ?: return default
            val uri = runCatching { URI(raw) }.getOrNull()
            require(
                uri != null && uri.scheme in listOf("http", "https") && uri.host != null &&
                    uri.query == null && uri.fragment == null
            ) {
                "$name must be an http(s) address without query or fragment, got '$raw'"
            }
            return raw.trimEnd('/')
        }
    }
}
