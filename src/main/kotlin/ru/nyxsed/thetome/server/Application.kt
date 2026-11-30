package ru.nyxsed.thetome.server

import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.limits.ConnectionLimiter
import ru.nyxsed.thetome.server.limits.RateLimiter
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.room.RoomService
import ru.nyxsed.thetome.server.routes.HELLO_TIMEOUT_MILLIS
import ru.nyxsed.thetome.server.routes.apiErrors
import ru.nyxsed.thetome.server.routes.healthRoutes
import ru.nyxsed.thetome.server.routes.roomRoutes
import ru.nyxsed.thetome.server.routes.staticRoutes
import ru.nyxsed.thetome.server.routes.webSocketRoutes
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val CLEANUP_PERIOD = 1.minutes

fun main() {
    val config = AppConfig.fromEnv()
    // 0.0.0.0 lets a phone in the local network reach a server running on a PC
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        module(config)
    }.start(wait = true)
}

fun Application.module(
    config: AppConfig,
    rooms: RoomService = RoomService(config),
    helloTimeoutMillis: Long = HELLO_TIMEOUT_MILLIS,
) {
    val attempts = RateLimiter(config.attemptsPerMinutePerIp)
    val openConnections = ConnectionLimiter(config.maxConnectionsPerIp)

    install(ContentNegotiation) {
        json(ProtocolJson)
    }
    install(DefaultHeaders) {
        // The game assets belong to their rights holders, the server must not be indexed
        header("X-Robots-Tag", "noindex, nofollow")
        header("X-Content-Type-Options", "nosniff")
        header("Referrer-Policy", "no-referrer")
        // The web client needs nothing from other servers and has no inline scripts or styles
        header(
            "Content-Security-Policy",
            "default-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
        )
    }
    install(StatusPages) {
        apiErrors()
    }
    install(WebSockets) {
        pingPeriod = 20.seconds
        timeout = 20.seconds
        // Clients only send small messages
        maxFrameSize = 4096
    }
    routing {
        healthRoutes()
        roomRoutes(config, rooms, attempts)
        webSocketRoutes(config, rooms, attempts, openConnections, helloTimeoutMillis)
        staticRoutes()
    }
    launch {
        while (true) {
            delay(CLEANUP_PERIOD)
            rooms.removeExpired()
            attempts.prune()
        }
    }
    log.info("Config: {}", config)
}
