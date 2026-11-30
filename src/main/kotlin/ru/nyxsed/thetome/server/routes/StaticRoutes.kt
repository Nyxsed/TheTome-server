package ru.nyxsed.thetome.server.routes

import io.ktor.server.http.content.staticResources
import io.ktor.server.routing.Route

/** Serves `src/main/resources/static`: robots.txt now, the player web client later. */
fun Route.staticRoutes() {
    staticResources("/", "static")
}
