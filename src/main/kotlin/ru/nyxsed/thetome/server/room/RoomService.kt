package ru.nyxsed.thetome.server.room

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import ru.nyxsed.thetome.server.config.AppConfig
import ru.nyxsed.thetome.server.protocol.ApiException
import ru.nyxsed.thetome.server.protocol.CloseCodes
import ru.nyxsed.thetome.server.protocol.ErrorCode
import ru.nyxsed.thetome.server.protocol.HostPlayer
import ru.nyxsed.thetome.server.protocol.HostRound
import ru.nyxsed.thetome.server.protocol.HostSnapshot
import ru.nyxsed.thetome.server.protocol.PlayerRound
import ru.nyxsed.thetome.server.protocol.PlayerSnapshot
import ru.nyxsed.thetome.server.protocol.ProtocolJson
import ru.nyxsed.thetome.server.protocol.Reveal
import ru.nyxsed.thetome.server.protocol.RoomClosedMessage
import ru.nyxsed.thetome.server.protocol.RoundRequest
import ru.nyxsed.thetome.server.protocol.Script
import ru.nyxsed.thetome.server.protocol.ScriptRequest
import ru.nyxsed.thetome.server.protocol.You

data class CreatedRoom(val code: String, val hostToken: String)

data class JoinedPlayer(val playerId: String, val playerToken: String)

/**
 * What a client should see now. [refreshInMillis] is set when the state will change
 * on its own, without any event in the room.
 */
data class ClientState(val json: String, val refreshInMillis: Long? = null)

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
        update(
            room.copy(
                players = room.players.filterNot { it.id == playerId },
                round = room.round?.let { it.copy(assignments = it.assignments - playerId) },
            )
        )
    }

    suspend fun setSeating(code: String, hostToken: String?, playerIds: List<String>) = lock.withLock {
        val room = requireHost(code, hostToken)
        val byId = room.players.associateBy { it.id }
        if (playerIds.size != byId.size || playerIds.toSet() != byId.keys) {
            throw ApiException(ErrorCode.PLAYERS_CHANGED, "Seating must list every player of the room once")
        }
        update(room.copy(players = playerIds.map(byId::getValue)))
    }

    /** Replaces the script all players can read. Safe to repeat. */
    suspend fun putScript(code: String, hostToken: String?, request: ScriptRequest) = lock.withLock {
        val room = requireHost(code, hostToken)
        RoundValidation.check(request)
        val script = Script(request.locale, request.name, request.wikiUrl, request.roles, request.translations)
        update(room.copy(script = script))
    }

    /**
     * Starts a round, or replaces the roles of the current one if the id is the same.
     * Sending the same content again changes nothing, so the app can safely retry.
     */
    suspend fun putRound(code: String, hostToken: String?, request: RoundRequest): HostRound = lock.withLock {
        val room = requireHost(code, hostToken)
        RoundValidation.check(request)
        if (request.roundId in room.finishedRoundIds) {
            throw ApiException(ErrorCode.ROUND_FINISHED, "This round is over, use a new roundId")
        }
        val playerIds = room.players.mapTo(mutableSetOf()) { it.id }
        if (request.assignments.any { it.playerId !in playerIds }) {
            throw ApiException(ErrorCode.PLAYERS_CHANGED, "Assignments mention a player who is not in the room")
        }

        val roles = request.assignments.associate { it.playerId to it.role }
        val current = room.round?.takeIf { it.id == request.roundId }
        val unchanged = current != null && current.locale == request.locale &&
            current.assignments.mapValues { it.value.role } == roles
        val round = if (unchanged) {
            current
        } else {
            val revision = if (current != null) current.revision + 1 else 1
            Round(
                id = request.roundId,
                number = current?.number ?: (room.lastRoundNumber + 1),
                revision = revision,
                locale = request.locale,
                assignments = roles.mapValues { (playerId, role) ->
                    // An untouched role keeps its revision and the "seen" mark
                    current?.assignments?.get(playerId)?.takeIf { it.role == role }
                        ?: Assignment(role, revision)
                },
            )
        }

        update(
            room.copy(
                round = round,
                lastRoundNumber = round.number,
                finishedRoundIds = if (current != null) room.finishedRoundIds else room.finishedWithCurrent(),
            )
        )
        round.toHostRound()
    }

    /** "New game": every player goes back to waiting. Repeating it is harmless. */
    suspend fun dropRound(code: String, hostToken: String?) = lock.withLock {
        val room = requireHost(code, hostToken)
        update(room.copy(round = null, finishedRoundIds = room.finishedWithCurrent()))
    }

    /** The player's screen has shown the role. Outdated reports are ignored. */
    suspend fun markRevealed(connection: Connection, roundId: String, revision: Int): Unit = lock.withLock {
        val playerId = (connection.client as? Client.Member)?.playerId ?: return@withLock
        if (!isLive(connection)) return@withLock
        val room = store.find(connection.roomCode) ?: return@withLock
        val round = room.round?.takeIf { it.id == roundId } ?: return@withLock
        val assignment = round.assignments[playerId]?.takeIf { it.revision == revision } ?: return@withLock
        if (assignment.revealedAt != null) return@withLock

        val seen = assignment.copy(revealedAt = clock())
        update(room.copy(round = round.copy(assignments = round.assignments + (playerId to seen))))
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

    /** The current state for this client, or null if it has nothing to see anymore. */
    suspend fun snapshot(connection: Connection): ClientState? = lock.withLock {
        if (!isLive(connection)) return@withLock null
        val room = store.find(connection.roomCode) ?: return@withLock null
        when (val client = connection.client) {
            Client.Host -> ClientState(ProtocolJson.encodeToString(hostSnapshot(room)))
            is Client.Member -> room.players.find { it.id == client.playerId }?.let { playerState(room, it) }
        }
    }

    private fun isLive(connection: Connection): Boolean =
        connections[connection.roomCode]?.contains(connection) == true

    private fun hostSnapshot(room: Room): HostSnapshot {
        val online = connections[room.code].orEmpty()
            .mapNotNullTo(mutableSetOf()) { (it.client as? Client.Member)?.playerId }
        return HostSnapshot(
            roomCode = room.code,
            players = room.players.map {
                val assignment = room.round?.assignments?.get(it.id)
                HostPlayer(
                    playerId = it.id,
                    name = it.name,
                    online = it.id in online,
                    hasRole = assignment != null,
                    seen = assignment?.revealedAt != null,
                )
            },
            round = room.round?.toHostRound(),
        )
    }

    /**
     * Must contain nothing about other players, not even a hint that their roles changed:
     * that's why the revision here is the player's own one.
     */
    private fun playerState(room: Room, player: Player): ClientState {
        val round = room.round
        val assignment = round?.assignments?.get(player.id)
        // With "reveal again" off, the server stops sending a seen role, so a reload can't show it
        val hideInMillis = assignment?.revealedAt
            ?.takeUnless { config.allowRevealAgain }
            ?.let { it + config.revealSeconds * MILLIS_PER_SECOND - clock() }
        val expired = hideInMillis != null && hideInMillis <= 0

        val snapshot = PlayerSnapshot(
            roomCode = room.code,
            you = You(player.id, player.name),
            phase = if (assignment != null) "assigned" else "waiting",
            round = if (round != null && assignment != null) {
                PlayerRound(
                    roundId = round.id,
                    number = round.number,
                    revision = assignment.revision,
                    locale = round.locale,
                    role = if (expired) null else assignment.role,
                    roleExpired = expired,
                )
            } else {
                null
            },
            reveal = Reveal(config.revealSeconds, config.allowRevealAgain),
            script = room.script,
        )
        return ClientState(ProtocolJson.encodeToString(snapshot), hideInMillis?.takeIf { it > 0 })
    }

    private fun Round.toHostRound() = HostRound(id, number, revision)

    private fun Room.finishedWithCurrent(): List<String> =
        if (round == null) finishedRoundIds else (finishedRoundIds + round.id).takeLast(FINISHED_ROUNDS_KEPT)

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
        const val MILLIS_PER_SECOND = 1_000L
        const val MILLIS_PER_HOUR = 3_600_000L
        const val FINISHED_ROUNDS_KEPT = 100
    }
}
