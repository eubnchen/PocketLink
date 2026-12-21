package com.pocketlink.host.rtc

/** Owned by the service's main dispatcher. One identity per connection, even on ID reuse. */
internal class HostConnection {
    class Ticket internal constructor(val id: String)

    var current: Ticket? = null
        private set

    fun begin(id: String): Ticket? {
        if (id.isBlank() || id == current?.id) return null
        return Ticket(id).also { current = it }
    }

    fun owns(ticket: Ticket): Boolean = current === ticket

    fun matches(id: String?): Boolean = id != null && current?.id == id

    fun end(ticket: Ticket): Boolean {
        if (!owns(ticket)) return false
        current = null
        return true
    }
}

/** Trickle ICE may arrive ahead of the offer or while it is being applied. */
internal class EarlyCandidates<T> {
    private val pending = mutableListOf<T>()
    private var ready = false

    @Synchronized fun accept(value: T): T? {
        if (ready) return value
        if (pending.size < 128) pending.add(value)
        return null
    }

    @Synchronized fun ready(): List<T> {
        ready = true
        return pending.toList().also { pending.clear() }
    }
}

/** New networks bypass the timer, but not a server's explicit rejection. */
internal class StandbyRetry {
    private var attempt = 0
    var blocked = false
        private set

    fun confirmed() { attempt = 0 }

    fun failure(http: Int? = null, close: Int? = null): Long? {
        if (http == 401 || http == 403 || http == 404 || close == 4001) blocked = true
        if (blocked) return null
        val delay = minOf(30_000L, 2_000L shl attempt)
        attempt = minOf(attempt + 1, 4)
        return delay
    }
}
