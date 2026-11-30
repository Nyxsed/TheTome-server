package ru.nyxsed.thetome.server.room

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.protocol.ApiException
import ru.nyxsed.thetome.server.protocol.CloseCodes
import ru.nyxsed.thetome.server.protocol.ErrorCode
import ru.nyxsed.thetome.server.protocol.HostPlayer
import ru.nyxsed.thetome.server.protocol.HostSnapshot
import ru.nyxsed.thetome.server.protocol.PlayerSnapshot
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.protocol.Reveal
import ru.nyxsed.thetome.server.protocol.RoomClosedMessage
import ru.nyxsed.thetome.server.protocol.You

data class CreatedRoom(val code: String, val hostToken: String)

data class JoinedPlayer(val playerId: String, val playerToken: String)

/**
 * All room rules. One lock guards both stored rooms and live connections,
 * so a client can't connect to a room that is being removed.
 */
class RoomService(
    private val config: AppConfig,
    private val store: RoomStore = InMemoryRoomStore(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger(RoomService::class.java)
    private val lock = Mutex()
    private val connections = mutableMapOf<String, MutableList<Connection>>()

    suspend fun createRoom(ip: String): CreatedRoom = lock.withLock {
        val rooms = store.all()
        if (rooms.size >= config.maxRooms) {
            throw ApiException(ErrorCode.RATE_LIMITED, "The server has too many rooms")
        }
        if (rooms.count { it.creatorIp == ip } >= config.maxRoomsPerIp) {
            throw ApiException(ErrorCode.RATE_LIMITED, "Too many rooms from this address")
        }

        var code = Secrets.roomCode()
        while (store.find(code) != null) code = Secrets.roomCode()

        val hostToken = Secrets.token("h_")
        val now = clock()
        store.save(
            Room(
                code = code,
                hostTokenHash = Secrets.hash(hostToken),
                creatorIp = ip,
                createdAt = now,
                lastActivityAt = now,
            )
        )
        log.info("Room {} created", code)
        CreatedRoom(code, hostToken)
    }

    suspend fun join(code: String, rawName: String): JoinedPlayer = lock.withLock {
        val room = requireRoom(code)
        val name = PlayerName.normalize(rawName)
            ?: throw ApiException(ErrorCode.INVALID_NAME, "Name must have 1..${PlayerName.MAX_LENGTH} characters")
        if (room.players.any { it.name.equals(name, ignoreCase = true) }) {
            throw ApiException(ErrorCode.NAME_TAKEN, "This name is already taken")
        }
        if (room.players.size >= config.maxPlayersPerRoom) {
            throw ApiException(ErrorCode.ROOM_FULL, "Room is full")
        }

        val token = Secrets.token("t_")
        var id = Secrets.playerId()
        while (room.players.any { it.id == id }) id = Secrets.playerId()

        update(room.copy(players = room.players + Player(id, name, Secrets.hash(token), clock())))
        JoinedPlayer(id, token)
    }

    suspend fun removePlayer(code: String, hostToken: String?, playerId: String) = lock.withLock {
        val room = requireHost(code, hostToken)
        if (room.players.none { it.id == playerId }) {
            throw ApiException(ErrorCode.PLAYER_NOT_FOUND, "No such player")
        }
        // Detached right away, so the removed player gets no further snapshots
        detach(code) { it.client == Client.Member(playerId) }
            .forEach { it.close(Closing(CloseCodes.KICKED, "removed by host")) }
        update(room.copy(players = room.players.filterNot { it.id == playerId }))
    }

    suspend fun setSeating(code: String, hostToken: String?, playerIds: List<String>) = lock.withLock {
        val room = requireHost(code, hostToken)
        val byId = room.players.associateBy { it.id }
        if (playerIds.size != byId.size || playerIds.toSet() != byId.keys) {
            throw ApiException(ErrorCode.PLAYERS_CHANGED, "Seating must list every player of the room once")
        }
        update(room.copy(players = playerIds.map(byId::getValue)))
    }

    suspend fun closeRoom(code: String, hostToken: String?) = lock.withLock {
        requireHost(code, hostToken)
        remove(code, reason = "closed_by_host")
    }

    /** Removes rooms that have had no connections and no activity for the whole TTL. */
    suspend fun removeExpired(): Int = lock.withLock {
        val deadline = clock() - config.roomTtlHours * MILLIS_PER_HOUR
        val expired = store.all().filter { it.code !in connections && it.lastActivityAt <= deadline }
        expired.forEach { remove(it.code, reason = "expired") }
        expired.size
    }

    /** Authorizes a WebSocket. An older connection of the same client is closed. */
    suspend fun connect(code: String, asHost: Boolean, token: String): Connection = lock.withLock {
        val room = requireRoom(code)
        val client = if (asHost) {
            if (!Secrets.matches(token, room.hostTokenHash)) throw unauthorized()
            Client.Host
        } else {
            val player = room.players.find { Secrets.matches(token, it.tokenHash) } ?: throw unauthorized()
            Client.Member(player.id)
        }

        detach(code) { it.client == client }
            .forEach { it.close(Closing(CloseCodes.REPLACED, "connected from another place")) }
        val connection = Connection(code, client)
        connections.getOrPut(code) { mutableListOf() }.add(connection)
        update(room)
        connection
    }

    suspend fun disconnect(connection: Connection) = lock.withLock {
        val removed = detach(connection.roomCode) { it === connection }
        if (removed.isNotEmpty()) {
            // The TTL starts counting from the moment the last client leaves
            store.find(connection.roomCode)?.let { update(it) }
        }
    }

    /** The current state as JSON for this client, or null if it has nothing to see anymore. */
    suspend fun snapshot(connection: Connection): String? = lock.withLock {
        if (connections[connection.roomCode]?.contains(connection) != true) return@withLock null
        val room = store.find(connection.roomCode) ?: return@withLock null
        when (val client = connection.client) {
            Client.Host -> ProtocolJson.encodeToString(hostSnapshot(room))
            is Client.Member -> room.players.find { it.id == client.playerId }
                ?.let { ProtocolJson.encodeToString(playerSnapshot(room, it)) }
        }
    }

    private fun hostSnapshot(room: Room): HostSnapshot {
        val online = connections[room.code].orEmpty()
            .mapNotNullTo(mutableSetOf()) { (it.client as? Client.Member)?.playerId }
        return HostSnapshot(
            roomCode = room.code,
            players = room.players.map {
                HostPlayer(it.id, it.name, online = it.id in online, hasRole = false, seen = false)
            },
            round = null,
        )
    }

    /** Must contain nothing about other players. */
    private fun playerSnapshot(room: Room, player: Player) = PlayerSnapshot(
        roomCode = room.code,
        you = You(player.id, player.name),
        phase = "waiting",
        round = null,
        reveal = Reveal(config.revealSeconds, config.allowRevealAgain),
    )

    /** Saves a change, counts it as activity and tells the connected clients. */
    private suspend fun update(room: Room) {
        store.save(room.copy(lastActivityAt = clock()))
        connections[room.code]?.forEach { it.notifyChanged() }
    }

    private suspend fun remove(code: String, reason: String) {
        store.delete(code)
        val message = ProtocolJson.encodeToString(RoomClosedMessage(reason))
        connections.remove(code)
            ?.forEach { it.close(Closing(CloseCodes.ROOM_CLOSED, reason, lastMessage = message)) }
        log.info("Room {} removed: {}", code, reason)
    }

    private fun detach(code: String, predicate: (Connection) -> Boolean): List<Connection> {
        val list = connections[code] ?: return emptyList()
        val detached = list.filter(predicate)
        list.removeAll(detached)
        if (list.isEmpty()) connections.remove(code)
        return detached
    }

    private suspend fun requireRoom(code: String): Room =
        store.find(code) ?: throw ApiException(ErrorCode.ROOM_NOT_FOUND, "No such room")

    private suspend fun requireHost(code: String, hostToken: String?): Room {
        val room = requireRoom(code)
        if (hostToken == null || !Secrets.matches(hostToken, room.hostTokenHash)) throw unauthorized()
        return room
    }

    private fun unauthorized() = ApiException(ErrorCode.UNAUTHORIZED, "Wrong or missing token")

    private companion object {
        const val MILLIS_PER_HOUR = 3_600_000L
    }
}
