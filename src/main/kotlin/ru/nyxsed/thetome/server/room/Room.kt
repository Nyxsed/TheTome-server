package ru.nyxsed.thetome.server.room

import ru.nyxsed.thetome.server.protocol.Script
import ru.nyxsed.thetome.server.protocol.ShownRole

/** A room outlives games: players stay in it while the host starts new rounds. */
data class Room(
    val code: String,
    val hostTokenHash: String,
    val creatorIp: String,
    val createdAt: Long,
    val lastActivityAt: Long,
    /** List order is the seating order. */
    val players: List<Player> = emptyList(),
    /** Null while the players wait for roles. */
    val round: Round? = null,
    val lastRoundNumber: Int = 0,
    /** Ids of replaced or dropped rounds, so a late retry can't bring one back. */
    val finishedRoundIds: List<String> = emptyList(),
    /** Outlives rounds: players may read it at any time. Null until the host sends it. */
    val script: Script? = null,
)

data class Player(
    val id: String,
    val name: String,
    val tokenHash: String,
    val joinedAt: Long,
)

data class Round(
    val id: String,
    val number: Int,
    val revision: Int,
    val locale: String,
    /** By player id. Players without an entry have no role. */
    val assignments: Map<String, Assignment>,
)

data class Assignment(
    val role: ShownRole,
    /** The round revision in which this player's role last changed. */
    val revision: Int,
    /** When the player first saw this role, or null. */
    val revealedAt: Long? = null,
)
