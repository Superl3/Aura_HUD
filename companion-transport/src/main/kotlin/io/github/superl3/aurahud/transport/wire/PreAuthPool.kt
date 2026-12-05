package io.github.superl3.aurahud.transport.wire

import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * One listener generation. No unbounded queue, at most one pre-auth socket
 * per source and four globally. A wall-clock deadline closes trickle clients.
 * Exactly one authenticated winner is transferred; close cancels every other
 * socket and invalidates late results. No callbacks run under the pool lock.
 */
internal class PreAuthPool<T : Any>(
    private val limit: Int = 4,
    private val deadlineMillis: Long = 8_000
) : Closeable {
    private val workers = Executors.newFixedThreadPool(limit) { task ->
        Thread(task, "AuraPreAuth").apply { isDaemon = true }
    }
    private val timer = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "AuraPreAuthDeadline").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private class Entry(val source: InetAddress) {
        var deadline: ScheduledFuture<*>? = null
        var expired = false
    }
    private val entries = HashMap<Socket, Entry>()
    private var closed = false
    private var claimed: Socket? = null
    private var winner: Pair<Socket, T>? = null

    @Synchronized fun claim(socket: Socket): Boolean {
        val entry = entries[socket] ?: return false
        if (closed || entry.expired || claimed != null || socket.isClosed) return false
        claimed = socket
        return true
    }

    @Synchronized fun submit(socket: Socket, authenticate: (Socket) -> T): Boolean {
        val source = socket.inetAddress
        if (closed || claimed != null || entries.size >= limit ||
            entries.values.any { it.source == source }) {
            runCatching { socket.close() }
            return false
        }
        val entry = Entry(source)
        entries[socket] = entry
        try {
            entry.deadline = timer.schedule({
                synchronized(this) {
                    if (entries[socket] !== entry || winner?.first === socket) return@synchronized
                    entry.expired = true
                    runCatching { socket.close() }
                }
            }, deadlineMillis, TimeUnit.MILLISECONDS)
            workers.execute {
                var value: T? = null
                try { value = authenticate(socket) }
                catch (_: Exception) { /* untrusted connection, no private logging */ }
                finally {
                    synchronized(this) {
                        entry.deadline?.cancel(false)
                        if (!closed && !entry.expired && claimed === socket && value != null && !socket.isClosed) {
                            winner = socket to value
                        } else {
                            entries.remove(socket)
                            if (claimed === socket) claimed = null
                            runCatching { socket.close() }
                        }
                    }
                }
            }
        } catch (_: RuntimeException) {
            entry.deadline?.cancel(false)
            entries.remove(socket)
            runCatching { socket.close() }
            return false
        }
        return true
    }

    /** Removes the winner before cancelling the pool. Caller owns it from here. */
    @Synchronized fun take(): Pair<Socket, T>? {
        val result = winner ?: return null
        winner = null
        entries.remove(result.first)
        close()
        return result
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        winner = null
        claimed = null
        entries.forEach { (socket, entry) ->
            entry.deadline?.cancel(false)
            runCatching { socket.close() }
        }
        entries.clear()
        workers.shutdownNow()
        timer.shutdownNow()
    }
}
