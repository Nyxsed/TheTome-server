package ru.nyxsed.thetome.server.routes

import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.log
import io.ktor.server.plugins.statuspages.StatusPagesConfig
import io.ktor.server.response.respond
import kotlinx.coroutines.CancellationException
import ru.nyxsed.thetome.server.protocol.ApiException
import ru.nyxsed.thetome.server.protocol.ErrorBody
import ru.nyxsed.thetome.server.protocol.ErrorCode
import ru.nyxsed.thetome.server.protocol.ErrorResponse

fun StatusPagesConfig.apiErrors() {
    exception<ApiException> { call, cause ->
        call.respondError(cause.code, cause.message.orEmpty())
    }
    exception<Throwable> { call, cause ->
        if (cause is CancellationException) throw cause
        // Only the type and the place: an exception message may quote request data
        call.application.log.error(
            "Unhandled {} at {}",
            cause.javaClass.name,
            cause.stackTrace.firstOrNull(),
        )
        call.respondError(ErrorCode.INTERNAL, "Internal error")
    }
}

private suspend fun ApplicationCall.respondError(code: ErrorCode, message: String) {
    respond(code.status, ErrorResponse(ErrorBody(code.name, message)))
}
