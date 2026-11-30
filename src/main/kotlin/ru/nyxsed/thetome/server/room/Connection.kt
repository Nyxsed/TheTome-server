package ru.nyxsed.thetome.server.room

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

sealed interface Client {
    data object Host : Client
    data class Member(val playerId: String) : Client
}

/** Why the server ends a connection. [lastMessage] is sent before the close frame. */
data class Closing(val code: Short, val reason: String, val lastMessage: String? = null)

/**
 * A live WebSocket as [RoomService] sees it. It never blocks the service:
 * the socket coroutine takes the signals and does the sending itself.
 */
class Connection(val roomCode: String, val client: Client) {
    /** Conflated: a slow client skips stale states and gets the latest snapshot. */
    val updates = Channel<Unit>(Channel.CONFLATED)
    val closing = CompletableDeferred<Closing>()

    fun notifyChanged() {
        updates.trySend(Unit)
    }

    fun close(reason: Closing) {
        closing.complete(reason)
    }
}
