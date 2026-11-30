package ru.nyxsed.thetome.server.protocol

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json

/** Wire format of docs/protocol.md. Change that file together with this package. */
const val PROTOCOL_VERSION = 1

val ProtocolJson = Json {
    // protocolVersion, type and explicit nulls must always be present
    encodeDefaults = true
    ignoreUnknownKeys = true
}

enum class ErrorCode(val status: HttpStatusCode) {
    BAD_REQUEST(HttpStatusCode.BadRequest),
    INVALID_NAME(HttpStatusCode.BadRequest),
    INVALID_ROLE(HttpStatusCode.BadRequest),
    UNSUPPORTED_PROTOCOL(HttpStatusCode.BadRequest),
    UNAUTHORIZED(HttpStatusCode.Unauthorized),
    ROOM_NOT_FOUND(HttpStatusCode.NotFound),
    PLAYER_NOT_FOUND(HttpStatusCode.NotFound),
    NAME_TAKEN(HttpStatusCode.Conflict),
    ROOM_FULL(HttpStatusCode.Conflict),
    PLAYERS_CHANGED(HttpStatusCode.Conflict),
    ROUND_FINISHED(HttpStatusCode.Conflict),
    PAYLOAD_TOO_LARGE(HttpStatusCode.PayloadTooLarge),
    RATE_LIMITED(HttpStatusCode.TooManyRequests),
    INTERNAL(HttpStatusCode.InternalServerError),
}

class ApiException(val code: ErrorCode, message: String) : Exception(message)

/** WebSocket close codes. */
object CloseCodes {
    const val UNAUTHORIZED: Short = 4001
    const val UNSUPPORTED_PROTOCOL: Short = 4002
    const val KICKED: Short = 4003
    const val ROOM_NOT_FOUND: Short = 4004
    const val REPLACED: Short = 4008
    const val ROOM_CLOSED: Short = 4010
    const val RATE_LIMITED: Short = 4029
}
