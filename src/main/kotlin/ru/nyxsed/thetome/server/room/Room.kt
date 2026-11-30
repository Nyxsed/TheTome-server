package ru.nyxsed.thetome.server.room

/** A room outlives games: players stay in it while the host starts new rounds. */
data class Room(
    val code: String,
    val hostTokenHash: String,
    val creatorIp: String,
    val createdAt: Long,
    val lastActivityAt: Long,
    /** List order is the seating order. */
    val players: List<Player> = emptyList(),
)

data class Player(
    val id: String,
    val name: String,
    val tokenHash: String,
    val joinedAt: Long,
)
