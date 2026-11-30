package ru.nyxsed.thetome.server

import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.routing.routing
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.routes.healthRoutes
import ru.nyxsed.thetome.server.routes.staticRoutes

fun main() {
    val config = AppConfig.fromEnv()
    // 0.0.0.0 lets a phone in the local network reach a server running on a PC
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        module(config)
    }.start(wait = true)
}

fun Application.module(config: AppConfig) {
    install(ContentNegotiation) {
        json()
    }
    install(DefaultHeaders) {
        // The game assets belong to their rights holders, the server must not be indexed
        header("X-Robots-Tag", "noindex, nofollow")
        header("X-Content-Type-Options", "nosniff")
        header("Referrer-Policy", "no-referrer")
    }
    routing {
        healthRoutes()
        staticRoutes()
    }
    log.info("Config: {}", config)
}
