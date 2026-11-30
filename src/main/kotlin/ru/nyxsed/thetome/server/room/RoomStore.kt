package ru.nyxsed.thetome.server.room

import java.util.concurrent.ConcurrentHashMap

/**
 * Room persistence. SQLite or Redis can replace the in-memory version later.
 * [RoomService] serializes all calls, so an implementation needs no transactions of its own.
 */
interface RoomStore {
    suspend fun find(code: String): Room?
    suspend fun save(room: Room)
    suspend fun delete(code: String)
    suspend fun all(): List<Room>
}

class InMemoryRoomStore : RoomStore {
    private val rooms = ConcurrentHashMap<String, Room>()

    override suspend fun find(code: String): Room? = rooms[code]

    override suspend fun save(room: Room) {
        rooms[room.code] = room
    }

    override suspend fun delete(code: String) {
        rooms.remove(code)
    }

    override suspend fun all(): List<Room> = rooms.values.toList()
}
