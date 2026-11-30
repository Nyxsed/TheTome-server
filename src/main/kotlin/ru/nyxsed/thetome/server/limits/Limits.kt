package ru.nyxsed.thetome.server.limits

/** At most [limit] attempts per key in each one-minute window. */
class RateLimiter(
    private val limit: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Window(val start: Long, var count: Int)

    private val windows = mutableMapOf<String, Window>()

    @Synchronized
    fun tryAcquire(key: String): Boolean {
        val now = clock()
        val window = windows[key]?.takeIf { now - it.start < WINDOW_MILLIS }
            ?: Window(now, 0).also { windows[key] = it }
        if (window.count >= limit) return false
        window.count++
        return true
    }

    @Synchronized
    fun prune() {
        val now = clock()
        windows.values.removeAll { now - it.start >= WINDOW_MILLIS }
    }

    private companion object {
        const val WINDOW_MILLIS = 60_000L
    }
}

/** At most [limit] simultaneously open connections per key. */
class ConnectionLimiter(private val limit: Int) {
    private val open = mutableMapOf<String, Int>()

    @Synchronized
    fun tryOpen(key: String): Boolean {
        val count = open[key] ?: 0
        if (count >= limit) return false
        open[key] = count + 1
        return true
    }

    @Synchronized
    fun close(key: String) {
        val count = open[key] ?: return
        if (count <= 1) open.remove(key) else open[key] = count - 1
    }
}
