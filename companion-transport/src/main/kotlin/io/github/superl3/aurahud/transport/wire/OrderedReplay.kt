package io.github.superl3.aurahud.transport.wire

import java.util.UUID

/**
 * AUH4 one-shot IDs are monotonic per authenticated sender/socket, with a
 * random namespace. TCP/TLS preserves order; a sender never reorders pending
 * one-shot frames. No timestamp synchronization or evict-and-replay window.
 * The nonce on each auxiliary socket remains independent and random.
 */
internal class OrderedIds {
    private val namespace = UUID.randomUUID().leastSignificantBits
    private var last = 0L
    @Synchronized fun next(): UUID {
        check(last < Long.MAX_VALUE)
        return UUID(++last, namespace)
    }
}

internal class OrderedReplay {
    enum class Result { NEW, REPLAY, INVALID }
    private var namespace: Long? = null
    private var highest = 0L

    fun inspect(id: UUID): Result {
        if (id.mostSignificantBits <= 0 || id.variant() != 2 ||
            (namespace != null && namespace != id.leastSignificantBits)) return Result.INVALID
        return if (id.mostSignificantBits <= highest) Result.REPLAY else Result.NEW
    }
    fun consume(id: UUID): Boolean {
        if (inspect(id) != Result.NEW) return false
        namespace = id.leastSignificantBits
        highest = id.mostSignificantBits
        return true
    }
    fun clear() { namespace = null; highest = 0L }
}

/** Reject an already consumed/denied/ended group even under a new frame ID.
 * An active group alone can accept a later lane via its separate index gate. */
internal class AuxiliaryGroupReplay {
    private val history = OrderedReplay()
    fun first(id: UUID): Boolean = history.consume(id)
    fun end(id: UUID) { history.consume(id) }
}
