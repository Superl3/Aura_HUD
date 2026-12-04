package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*
import java.io.*
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

// Wire v1 is shared verbatim by both E modules until M approves a common dependency.
// TLS performs encryption and server pinning; the 256-bit random secret authenticates the phone.
internal class PairCode private constructor(val pin: ByteArray, val secret: ByteArray) {
    fun encode(): String = "AH1-" + Base64.getUrlEncoder().withoutPadding().encodeToString(pin + secret)
    override fun toString() = "PairCode(redacted)"
    companion object {
        fun generate(pin: ByteArray): PairCode {
            require(pin.size == 32)
            return PairCode(pin.copyOf(), ByteArray(32).also { SecureRandom().nextBytes(it) })
        }
        fun parse(text: String): PairCode {
            val value = text.trim()
            require(value.startsWith("AH1-") && value.length == 90)
            val bytes = Base64.getUrlDecoder().decode(value.substring(4))
            require(bytes.size == 64)
            return PairCode(bytes.copyOfRange(0, 32), bytes.copyOfRange(32, 64))
        }
    }
}

internal enum class TextKind { MEMO, TELEPROMPTER }
internal sealed interface Payload {
    class Core(val message: CompanionMessage) : Payload
    class Text(val kind: TextKind, val text: String) : Payload
}

internal object Wire {
    const val SERVICE_TYPE = "_aurahud._tcp."
    private const val MAGIC = 0x41554831 // AUH1
    private const val MAX = 32 * 1024
    fun same(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
    fun fingerprint(cert: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(cert)
    fun authenticateClient(input: DataInputStream, output: DataOutputStream, secret: ByteArray) {
        require(secret.size == 32)
        output.writeInt(MAGIC)
        output.write(secret)
        output.flush()
        if (input.readInt() != MAGIC) throw IOException("Authentication rejected")
    }
    fun authenticateServer(input: DataInputStream, output: DataOutputStream, approve: (ByteArray) -> Boolean) {
        if (input.readInt() != MAGIC) throw IOException("Protocol mismatch")
        val candidate = ByteArray(32)
        input.readFully(candidate)
        val accepted = try { approve(candidate) } finally { candidate.fill(0) }
        if (!accepted) throw IOException("Authentication rejected")
        output.writeInt(MAGIC)
        output.flush()
    }
    fun encode(payload: Payload): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            when (payload) {
                is Payload.Core -> when (val m = payload.message) {
                    is CompanionMessage.Notification -> {
                        require(m.data.origin != DataOrigin.MOCK)
                        out.writeByte(1)
                        out.field(m.data.id, 128)
                        out.field(m.data.appLabel, 256)
                        out.field(m.data.title, 512)
                        out.writeBoolean(m.data.body != null)
                        m.data.body?.let { out.field(it, 2048) }
                        out.writeLong(m.data.postedAtEpochMillis)
                    }
                    is CompanionMessage.Dashboard -> {
                        require(m.data.origin != DataOrigin.MOCK)
                        out.writeByte(2)
                        out.writeLong(m.data.timestampEpochMillis)
                        out.writeInt(m.data.batteryPercent ?: -1)
                        out.writeInt(m.data.notificationCount ?: -1)
                    }
                    is CompanionMessage.DismissNotification -> {
                        out.writeByte(3)
                        out.field(m.id, 128)
                    }
                }
                is Payload.Text -> {
                    out.writeByte(if (payload.kind == TextKind.MEMO) 4 else 5)
                    out.field(payload.text, 4096)
                }
            }
        }
        return buffer.toByteArray().also { require(it.size in 1..MAX) }
    }
    fun decode(bytes: ByteArray): Payload {
        require(bytes.size in 1..MAX)
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val result = when (input.readUnsignedByte()) {
            1 -> Payload.Core(CompanionMessage.Notification(NotificationData(
                input.field(128), input.field(256), input.field(512),
                if (input.readBoolean()) input.field(2048) else null,
                input.readLong(), DataOrigin.COMPANION)))
            2 -> {
                val time = input.readLong()
                val battery = input.readInt()
                val count = input.readInt()
                require(battery in -1..100 && count >= -1)
                Payload.Core(CompanionMessage.Dashboard(DashboardData(time,
                    battery.takeUnless { it == -1 }, count.takeUnless { it == -1 }, DataOrigin.COMPANION)))
            }
            3 -> Payload.Core(CompanionMessage.DismissNotification(input.field(128)))
            4 -> Payload.Text(TextKind.MEMO, input.field(4096))
            5 -> Payload.Text(TextKind.TELEPROMPTER, input.field(4096))
            else -> throw IOException("Unsupported payload")
        }
        require(input.available() == 0)
        return result
    }
    private fun DataOutputStream.field(value: String, limit: Int) {
        require(value.length <= limit)
        writeUTF(value)
    }
    private fun DataInputStream.field(limit: Int): String = readUTF().also { require(it.length <= limit) }

    sealed interface Frame {
        class Data(val id: UUID, val bytes: ByteArray) : Frame
        class Ack(val id: UUID) : Frame
        data object Ping : Frame
    }
    fun write(out: DataOutputStream, frame: Frame) {
        when (frame) {
            is Frame.Data -> {
                require(frame.bytes.size in 1..MAX)
                out.writeByte(1); out.id(frame.id); out.writeInt(frame.bytes.size); out.write(frame.bytes)
            }
            is Frame.Ack -> { out.writeByte(2); out.id(frame.id) }
            Frame.Ping -> out.writeByte(3)
        }
        out.flush()
    }
    fun read(input: DataInputStream): Frame = when (input.readUnsignedByte()) {
        1 -> {
            val id = input.id()
            val size = input.readInt()
            if (size !in 1..MAX) throw IOException("Invalid frame length")
            Frame.Data(id, ByteArray(size).also { input.readFully(it) })
        }
        2 -> Frame.Ack(input.id())
        3 -> Frame.Ping
        else -> throw IOException("Invalid frame type")
    }
    private fun DataOutputStream.id(id: UUID) { writeLong(id.mostSignificantBits); writeLong(id.leastSignificantBits) }
    private fun DataInputStream.id() = UUID(readLong(), readLong())
}

// In-memory only: at-least-once delivery across reconnect, duplicate suppression within
// a bounded process-lifetime window. Acknowledgement means accepted by receiving mailbox.
internal class Mailbox(private val capacity: Int = 64, private val history: Int = 1024) {
    private val pending = LinkedHashMap<UUID, Pair<Long, Wire.Frame.Data>>()
    private val seen = LinkedHashSet<UUID>()
    val wake = Semaphore(0)
    @Synchronized fun enqueue(payload: Payload): Boolean {
        expire()
        if (pending.size >= capacity) return false
        val id = UUID.randomUUID()
        pending[id] = System.nanoTime() to Wire.Frame.Data(id, Wire.encode(payload))
        signal()
        return true
    }
    @Synchronized fun snapshot(): List<Wire.Frame.Data> {
        expire()
        return pending.values.map { it.second }
    }
    private fun expire() {
        val now = System.nanoTime()
        pending.entries.removeAll { now - it.value.first > TimeUnit.MINUTES.toNanos(2) }
    }
    @Synchronized fun discardPending() { pending.clear(); signal() }
    @Synchronized fun acknowledge(id: UUID) { pending.remove(id) }
    @Synchronized fun accept(frame: Wire.Frame.Data, receive: (Payload) -> Boolean): Boolean {
        if (frame.id in seen) return true
        if (!receive(Wire.decode(frame.bytes))) return false
        seen.add(frame.id)
        if (seen.size > history) seen.remove(seen.first())
        return true
    }
    @Synchronized fun clear() { pending.clear(); seen.clear(); signal() }
    @Synchronized private fun signal() { if (wake.availablePermits() == 0) wake.release() }
}

// Called only after server-pinned TLS handshake and application authentication. Both directions have heartbeats.
internal class WireSession(
    private val socket: Socket, private val input: DataInputStream, private val output: DataOutputStream,
    private val mailbox: Mailbox, private val receive: (Payload) -> Boolean
) {
    private fun write(frame: Wire.Frame) = synchronized(output) { Wire.write(output, frame) }
    fun run() {
        socket.soTimeout = 45_000
        val writer = Thread {
            val sent = HashSet<UUID>()
            try {
                while (!socket.isClosed && !Thread.currentThread().isInterrupted) {
                    val frames = mailbox.snapshot()
                    sent.retainAll(frames.map { it.id }.toSet())
                    frames.filter { sent.add(it.id) }.forEach { write(it) }
                    write(Wire.Frame.Ping)
                    mailbox.wake.tryAcquire(15, TimeUnit.SECONDS)
                }
            } catch (_: Exception) {
                runCatching { socket.close() }
            }
        }.apply { isDaemon = true; start() }
        try {
            while (!socket.isClosed) {
                when (val frame = Wire.read(input)) {
                    is Wire.Frame.Data -> {
                        if (!mailbox.accept(frame, receive)) throw IOException("Message rejected")
                        write(Wire.Frame.Ack(frame.id))
                    }
                    is Wire.Frame.Ack -> mailbox.acknowledge(frame.id)
                    Wire.Frame.Ping -> Unit
                }
            }
        } finally {
            runCatching { socket.close() }
            writer.interrupt()
            writer.join(1000)
        }
    }
}
