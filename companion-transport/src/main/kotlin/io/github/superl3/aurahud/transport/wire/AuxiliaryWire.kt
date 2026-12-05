package io.github.superl3.aurahud.transport.wire

import java.io.*
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal object AuxHandshake {
    private const val MAGIC = 0x41555831 // AUX1, not AUH2 authentication
    fun client(input: DataInputStream, output: DataOutputStream, nonce: UUID) {
        output.writeInt(MAGIC)
        output.writeLong(nonce.mostSignificantBits)
        output.writeLong(nonce.leastSignificantBits)
        output.flush()
        if (input.readUnsignedByte() != 1) throw IOException("Lane rejected")
    }
    fun server(input: DataInputStream, output: DataOutputStream, expected: UUID) {
        if (input.readInt() != MAGIC ||
            UUID(input.readLong(), input.readLong()) != expected) throw IOException("Lane rejected")
        output.writeByte(1)
        output.flush()
    }
}

/** Opaque end-to-end HTTPS/WSS TLS. Phone chooses only the independently approved origin. */
internal object OpaqueTlsRelay {
    // Any direction ending terminates both sockets. No buffering/replay/reconnect in relay.
    fun bridge(local: Socket, remote: Socket) {
        val done = AtomicBoolean()
        fun close() {
            if (done.compareAndSet(false, true)) {
                runCatching { local.close() }
                runCatching { remote.close() }
            }
        }
        fun copy(from: Socket, to: Socket) {
            try {
                val input = from.getInputStream()
                val output = to.getOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (!done.get()) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n > 0) { output.write(buffer, 0, n); output.flush() }
                }
            } catch (_: IOException) { } finally { close() }
        }
        val reverse = Thread { copy(remote, local) }.apply { isDaemon = true; start() }
        try { copy(local, remote) } finally { close(); reverse.join(1000) }
    }
}

/** Streaming, bounded memory, exact length plus SHA-256 and commit acknowledgement. */
internal object RecordingWire {
    const val MAX_BYTES = MAX_RECORDING_BYTES
    fun send(source: InputStream, length: Long, output: DataOutputStream, input: DataInputStream) {
        require(length in 1..MAX_BYTES)
        output.writeLong(length)
        val digest = transfer(source, output, length)
        // The finalized local file must not have grown since approval.
        if (source.read() != -1) throw IOException("Recording changed")
        output.write(digest)
        output.flush()
        if (input.readUnsignedByte() != 1) throw IOException("Recording not committed")
    }
    // Caller owns temporary file and atomic commit; send success only AFTER that commit.
    fun receive(input: DataInputStream, output: OutputStream, expected: Long) {
        require(expected in 1..MAX_BYTES)
        if (input.readLong() != expected) throw IOException("Recording size changed")
        val digest = transfer(input, output, expected)
        val announced = ByteArray(32).also { input.readFully(it) }
        if (!MessageDigest.isEqual(digest, announced)) throw IOException("Recording integrity error")
        output.flush()
    }
    private fun transfer(input: InputStream, output: OutputStream, length: Long): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var left = length
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n <= 0) throw EOFException("Incomplete recording")
            output.write(buffer, 0, n)
            hash.update(buffer, 0, n)
            left -= n
        }
        return hash.digest()
    }
}

/** Generation-owned close set. Register before potentially blocking I/O; close invalidates first. */
internal class LaneResources : Closeable {
    private var closed = false
    private val resources = LinkedHashSet<Closeable>()
    @Synchronized fun own(resource: Closeable): Boolean {
        if (closed) { runCatching { resource.close() }; return false }
        resources.add(resource)
        return true
    }
    @Synchronized fun release(resource: Closeable) { resources.remove(resource) }
    @Synchronized fun isClosed() = closed
    @Synchronized override fun close() {
        closed = true
        // Serialize concurrent close calls: a second caller cannot release the slot
        // before the first has closed its sockets. Own after close fails closed.
        val closing = resources.toList()
        resources.clear()
        closing.forEach { runCatching { it.close() } }
    }
}

/** Single-use, short-lived authorization. Never store in preferences or carry to a new socket. */
internal class AuxiliaryConsent(
    private val clock: () -> Long = System::nanoTime
) {
    private var kind: AuxKind? = null
    private var armedAt = 0L
    @Synchronized fun arm(value: AuxKind) { kind = value; armedAt = clock() }
    @Synchronized fun pending(): AuxKind? {
        if (kind != null && clock() - armedAt >= 60_000_000_000L) kind = null
        return kind
    }
    @Synchronized fun consume(expected: AuxKind): Boolean {
        if (pending() != expected) return false
        kind = null
        return true
    }
    @Synchronized fun clear() { kind = null }
}

/** An approved AI session permits exactly ticket + WSS connections to one gateway host.
 * No retry, re-use of an index, replacement of destination or cross-generation authorization.
 */
internal class AuxiliaryGroupGate(
    val id: UUID, val kind: AuxKind, val gatewayHost: String?,
    private val startedAt: Long
) {
    private val used = HashSet<Int>()
    fun expired(now: Long) = now - startedAt >= 150_000_000_000L
    fun accepts(offer: Payload.Auxiliary, now: Long): Boolean {
        if (expired(now) || offer.group != id || offer.kind != kind || offer.gatewayHost != gatewayHost)
            return false
        if (offer.index != used.size) return false
        return used.add(offer.index)
    }
    fun allUsed() = used.size == if (kind == AuxKind.AI) MAX_GATEWAY_LANES else 1
}
