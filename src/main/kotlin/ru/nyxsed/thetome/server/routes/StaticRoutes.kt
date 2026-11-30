package ru.nyxsed.thetome.server.routes

import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

private const val ASSET_MAX_AGE_SECONDS = 24 * 60 * 60

/** Serves `src/main/resources/static`: the player web client, its images and robots.txt. */
fun Route.staticRoutes() {
    val page = requireNotNull(javaClass.getResource("/static/index.html")) { "static/index.html is missing" }
        .readText()

    // The address from the QR code. The page itself reads the room code from it.
    get("/r/{code}") {
        call.response.header(HttpHeaders.CacheControl, "no-cache")
        call.respondText(page, ContentType.Text.Html)
    }

    staticResources("/", "static") {
        cacheControl { resource ->
            if ("/static/assets/" in resource.toString()) {
                listOf(CacheControl.MaxAge(ASSET_MAX_AGE_SECONDS))
            } else {
                // a new server version must reach the phones right away
                listOf(CacheControl.NoCache(null))
            }
        }
    }
}
