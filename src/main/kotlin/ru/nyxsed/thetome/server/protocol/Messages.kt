package ru.nyxsed.thetome.server.protocol

import kotlinx.serialization.Serializable

// REST

@Serializable
data class CreateRoomRequest(val protocolVersion: Int)

@Serializable
data class CreateRoomResponse(
    val roomCode: String,
    val hostToken: String,
    val joinUrl: String,
    val protocolVersion: Int = PROTOCOL_VERSION,
)

@Serializable
data class JoinRequest(val protocolVersion: Int, val name: String)

@Serializable
data class JoinResponse(
    val playerId: String,
    val playerToken: String,
    val protocolVersion: Int = PROTOCOL_VERSION,
)

@Serializable
data class SeatingRequest(val protocolVersion: Int, val playerIds: List<String>)

@Serializable
data class RoundRequest(
    val protocolVersion: Int,
    val roundId: String,
    val locale: String,
    val assignments: List<RoleAssignment>,
)

@Serializable
data class RoleAssignment(val playerId: String, val role: ShownRole)

@Serializable
data class ScriptRequest(
    val protocolVersion: Int,
    val locale: String,
    val name: String,
    val wikiUrl: String? = null,
    val roles: List<ShownRole>,
    val translations: Map<String, ScriptText> = emptyMap(),
)

/** The script of the game: every role that can be in it. The same for all players, not a secret. */
@Serializable
data class Script(
    val locale: String,
    val name: String,
    val wikiUrl: String?,
    val roles: List<ShownRole>,
    /** By locale: the name and the wiki page in the other languages of the app. */
    val translations: Map<String, ScriptText> = emptyMap(),
)

@Serializable
data class ScriptText(val name: String, val wikiUrl: String? = null)

@Serializable
data class RoundResponse(
    val roundId: String,
    val number: Int,
    val revision: Int,
    val protocolVersion: Int = PROTOCOL_VERSION,
)

@Serializable
data class ErrorBody(val code: String, val message: String)

@Serializable
data class ErrorResponse(val error: ErrorBody, val protocolVersion: Int = PROTOCOL_VERSION)

// WebSocket, client to server

@Serializable
data class HelloMessage(
    val type: String,
    val protocolVersion: Int,
    val role: String,
    val roomCode: String,
    val token: String,
) {
    // The default toString would print the token
    override fun toString() = "HelloMessage(role=$role, roomCode=$roomCode)"
}

@Serializable
data class RoleRevealedMessage(
    val type: String,
    val protocolVersion: Int,
    val roundId: String,
    val revision: Int,
)

// WebSocket, server to client

@Serializable
data class HostSnapshot(
    val roomCode: String,
    val players: List<HostPlayer>,
    val round: HostRound?,
    val type: String = "host.snapshot",
    val protocolVersion: Int = PROTOCOL_VERSION,
)

@Serializable
data class HostPlayer(
    val playerId: String,
    val name: String,
    val online: Boolean,
    val hasRole: Boolean,
    val seen: Boolean,
)

@Serializable
data class HostRound(val roundId: String, val number: Int, val revision: Int)

@Serializable
data class PlayerSnapshot(
    val roomCode: String,
    val you: You,
    val phase: String,
    val round: PlayerRound?,
    val reveal: Reveal,
    val script: Script? = null,
    val type: String = "player.snapshot",
    val protocolVersion: Int = PROTOCOL_VERSION,
)

@Serializable
data class You(val playerId: String, val name: String)

@Serializable
data class PlayerRound(
    val roundId: String,
    val number: Int,
    val revision: Int,
    val locale: String,
    val role: ShownRole?,
    val roleExpired: Boolean = false,
)

@Serializable
data class ShownRole(
    val key: String,
    val name: String,
    val ability: String,
    val team: String,
    val alignment: String? = null,
    /** By locale: [name] and [ability] in the other languages of the app, so a player reads their own. */
    val translations: Map<String, RoleText> = emptyMap(),
) {
    // Roles must not reach logs, and the default toString would print one
    override fun toString() = "ShownRole(hidden)"
}

@Serializable
data class RoleText(val name: String, val ability: String) {
    override fun toString() = "RoleText(hidden)"
}

@Serializable
data class Reveal(val seconds: Int, val allowAgain: Boolean)

@Serializable
data class RoomClosedMessage(
    val reason: String,
    val type: String = "room.closed",
    val protocolVersion: Int = PROTOCOL_VERSION,
)

@Serializable
data class ErrorMessage(
    val code: String,
    val message: String,
    val type: String = "error",
    val protocolVersion: Int = PROTOCOL_VERSION,
)
