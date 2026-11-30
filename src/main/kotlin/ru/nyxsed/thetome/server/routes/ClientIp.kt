package ru.nyxsed.thetome.server.routes

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall

/**
 * The address the limits are counted by. `X-Forwarded-For` is read only behind our own proxy,
 * otherwise any client could pick its address. The proxy appends the real one at the end.
 */
fun ApplicationCall.clientIp(trustProxy: Boolean): String {
    val forwarded = if (trustProxy) {
        request.headers.getAll(HttpHeaders.XForwardedFor)
            ?.joinToString(",")
            ?.substringAfterLast(',')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    } else {
        null
    }
    return forwarded ?: request.local.remoteAddress
}
