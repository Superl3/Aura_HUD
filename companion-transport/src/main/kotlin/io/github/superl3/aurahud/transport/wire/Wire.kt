package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*
import java.io.*
import java.net.Socket
import java.net.URI
import java.net.InetAddress
import java.net.Inet4Address
import java.util.Locale
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

// Shared wire: AH1 credential format retained; authenticated snapshot sessions use AUH2 magic.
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

enum class AuxKind(internal val code: Int) {
    AI(1), RECORDING(2);
    internal companion object {
        fun fromCode(code: Int) = entries.firstOrNull { it.code == code } ?: throw IOException("Unsupported lane")
    }
}

internal const val MAX_RECORDING_BYTES = 2L * 1024 * 1024 * 1024
internal const val MAX_GATEWAY_LANES = 2

/** Operator-configured exact HTTPS origin. No model-selected URL, IP literal, credential or path. */
internal object GatewayOrigin {
    fun validHost(host: String): Boolean =
        host.length in 3..253 && host == host.lowercase(Locale.ROOT) &&
            host.split('.').let { labels -> labels.size >= 2 &&
                labels.last().any { it in 'a'..'z' } && labels.all {
                    it.length in 1..63 && it.first().isLetterOrDigit() && it.last().isLetterOrDigit() &&
                        it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' }
                }
            }
    fun host(origin: String): String? = runCatching {
        val uri = URI(origin.trim())
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) != "https" || uri.rawUserInfo != null ||
            uri.port !in listOf(-1, 443) || uri.rawPath !in listOf("", "/") ||
            uri.rawQuery != null || uri.rawFragment != null || !validHost(host)) null else host
    }.getOrNull()

    /** Resolve on the approved phone egress and refuse local/private/multicast/loopback destinations.
     * No generic LAN proxy and no DNS re-resolution after checking the numeric address.
     */
    fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 255 }
        return if (address is Inet4Address) {
            b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127) &&
                !(b[0] == 192 && b[1] == 0 && b[2] == 0) &&
                !(b[0] == 198 && b[1] in 18..19)
        } else b.size == 16 && (b[0] and 0xe0) == 0x20 // global unicast only
    }
}

internal enum class TextKind { MEMO, TELEPROMPTER }
internal sealed interface Payload {
    class Core(val message: CompanionMessage) : Payload
    class Text(val kind: TextKind, val text: String) : Payload
    /** Whole filtered notification set, including empty; revision is local to one socket. */
    class Snapshot(val revision: Long, val items: List<NotificationData>) : Payload
    // Only on the authenticated control socket. Each offer authorizes one ephemeral TLS lane.
    class Auxiliary(val kind: AuxKind, val port: Int, val nonce: UUID, val length: Long = 0,
        val group: UUID = nonce, val index: Int = 0, val gatewayHost: String? = null) : Payload {
        init {
            require(port in 1..65535)
            if (kind == AuxKind.AI) {
                require(length == 0L && index in 0 until MAX_GATEWAY_LANES &&
                    gatewayHost != null && GatewayOrigin.validHost(gatewayHost))
            } else require(length in 1..MAX_RECORDING_BYTES && index == 0 && gatewayHost == null)
        }
        override fun toString() = "Auxiliary(redacted)"
    }
    class AuxiliaryEnd(val group: UUID) : Payload {
        override fun toString() = "AuxiliaryEnd(redacted)"
    }
}

/** Diagnostic only; never authorizes pairing or a downgrade. */
enum class CompanionProtocolNotice { NONE, INCOMPATIBLE, UNCONFIRMED }
internal class ProtocolNegotiationException(val notice: CompanionProtocolNotice, cause: IOException? = null) :
    IOException(if (notice == CompanionProtocolNotice.INCOMPATIBLE) "Companion protocol incompatible"
        else "AUH4 authentication unconfirmed", cause)

internal object Wire {
    const val SERVICE_TYPE = "_aurahud._tcp."
    private const val MAGIC = 0x41554831 // AUH1
    private const val SNAPSHOT_MAGIC = 0x41554832 // AUH2
    internal const val VERSION_REJECTED = 0x415548ff // diagnostic only, not a successful protocol magic
    private const val AUXILIARY_MAGIC = 0x41554834 // AUH4: same pinned TLS/AH1, ordered one-shot IDs; no AUH3 fallback
    const val MAX_NOTIFICATIONS = 24
    private const val MAX = 256 * 1024 // bounded full snapshot (24 * max modified-UTF record)
    private const val LEGACY_MAX = 32 * 1024
    fun same(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
    fun fingerprint(cert: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(cert)
    fun authenticateClient(input: DataInputStream, output: DataOutputStream, secret: ByteArray,
        snapshotProtocol: Boolean = false, auxiliaryProtocol: Boolean = false) {
        require(secret.size == 32)
        val magic = if (auxiliaryProtocol) AUXILIARY_MAGIC else if (snapshotProtocol) SNAPSHOT_MAGIC else MAGIC
        val reply = try {
            output.writeInt(magic)
            output.write(secret)
            output.flush()
            input.readInt()
        } catch (e: IOException) {
            // An older pinned server may just close. EOF is NOT proof of a
            // version mismatch (wrong credentials/transport can look identical).
            if (auxiliaryProtocol) throw ProtocolNegotiationException(CompanionProtocolNotice.UNCONFIRMED, e)
            throw e
        }
        if (reply != magic) {
            if (auxiliaryProtocol) throw ProtocolNegotiationException(
                if (reply == VERSION_REJECTED) CompanionProtocolNotice.INCOMPATIBLE else CompanionProtocolNotice.UNCONFIRMED)
            throw IOException("Authentication rejected")
        }
    }
    fun authenticateServer(input: DataInputStream, output: DataOutputStream,
        snapshotProtocol: Boolean = false, auxiliaryProtocol: Boolean = false, approve: (ByteArray) -> Boolean) {
        val magic = if (auxiliaryProtocol) AUXILIARY_MAGIC else if (snapshotProtocol) SNAPSHOT_MAGIC else MAGIC
        val offered = input.readInt()
        if (offered != magic) {
            if (auxiliaryProtocol && offered ushr 8 == 0x415548 && (offered and 255) in 0x31..0x39) {
                // Refuse known AUH-family incompatible versions before reading
                // or approving a secret. A legacy client may ignore this marker.
                runCatching { output.writeInt(VERSION_REJECTED); output.flush() }
                throw ProtocolNegotiationException(CompanionProtocolNotice.INCOMPATIBLE)
            }
            throw IOException("Protocol mismatch")
        }
        val candidate = ByteArray(32)
        input.readFully(candidate)
        val accepted = try { approve(candidate) } finally { candidate.fill(0) }
        if (!accepted) throw IOException("Authentication rejected")
        output.writeInt(magic)
        output.flush()
    }
    fun encode(payload: Payload): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            when (payload) {
                is Payload.Core -> when (val m = payload.message) {
                    is CompanionMessage.Notification -> {
                        out.writeByte(1)
                        out.notification(m.data)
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
                    require(payload.text.isNotBlank())
                    out.field(payload.text, 4096)
                }
                is Payload.Snapshot -> {
                    require(payload.revision > 0 && payload.items.size <= MAX_NOTIFICATIONS)
                    require(payload.items.map { it.id }.distinct().size == payload.items.size)
                    out.writeByte(6)
                    out.writeLong(payload.revision)
                    out.writeInt(payload.items.size)
                    payload.items.forEach { out.notification(it) }
                }
                is Payload.Auxiliary -> {
                    out.writeByte(7)
                    out.writeByte(payload.kind.code)
                    out.writeInt(payload.port)
                    out.writeLong(payload.nonce.mostSignificantBits)
                    out.writeLong(payload.nonce.leastSignificantBits)
                    out.writeLong(payload.length)
                    out.id(payload.group)
                    out.writeByte(payload.index)
                    out.field(payload.gatewayHost.orEmpty(), 253)
                }
                is Payload.AuxiliaryEnd -> {
                    out.writeByte(8)
                    out.id(payload.group)
                }
            }
        }
        return buffer.toByteArray().also { require(it.size in 1..(if (payload is Payload.Snapshot) MAX else LEGACY_MAX)) }
    }
    fun decode(bytes: ByteArray): Payload {
        require(bytes.size in 1..MAX)
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val type = input.readUnsignedByte()
        require(type == 6 || bytes.size <= LEGACY_MAX)
        val result = when (type) {
            1 -> Payload.Core(CompanionMessage.Notification(input.notification()))
            2 -> {
                val time = input.readLong()
                val battery = input.readInt()
                val count = input.readInt()
                require(battery in -1..100 && count >= -1)
                Payload.Core(CompanionMessage.Dashboard(DashboardData(time,
                    battery.takeUnless { it == -1 }, count.takeUnless { it == -1 }, DataOrigin.COMPANION)))
            }
            3 -> Payload.Core(CompanionMessage.DismissNotification(input.field(128)))
            4 -> Payload.Text(TextKind.MEMO, input.field(4096).also { require(it.isNotBlank()) })
            5 -> Payload.Text(TextKind.TELEPROMPTER, input.field(4096).also { require(it.isNotBlank()) })
            6 -> {
                val revision = input.readLong()
                val count = input.readInt()
                require(revision > 0 && count in 0..MAX_NOTIFICATIONS)
                val items = List(count) { input.notification() }
                require(items.map { it.id }.distinct().size == items.size)
                Payload.Snapshot(revision, items)
            }
            7 -> Payload.Auxiliary(AuxKind.fromCode(input.readUnsignedByte()), input.readInt(),
                input.id(), input.readLong(), input.id(), input.readUnsignedByte(),
                input.field(253).takeIf { it.isNotEmpty() })
            8 -> Payload.AuxiliaryEnd(input.id())
            else -> throw IOException("Unsupported payload")
        }
        require(input.available() == 0)
        return result
    }
    private fun DataOutputStream.notification(value: NotificationData) {
        require(value.origin != DataOrigin.MOCK && value.id.isNotBlank())
        field(value.id, 128)
        field(value.appLabel, 256)
        field(value.title, 512)
        writeBoolean(value.body != null)
        value.body?.let { field(it, 2048) }
        writeLong(value.postedAtEpochMillis)
    }
    private fun DataInputStream.notification() = NotificationData(
        field(128).also { require(it.isNotBlank()) }, field(256), field(512),
        if (readBoolean()) field(2048) else null, readLong(), DataOrigin.COMPANION)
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

// Production creates a new mailbox for EVERY authenticated socket. Explicit text and
// replaceable snapshot/dashboard slots are independent. Legacy fixture mailbox reuse
// can retry text but never notification/dismiss/dashboard data across sockets.
internal class Mailbox(private val capacity: Int = 64, private val history: Int = 1024,
    private val clock: () -> Long = System::nanoTime) {
    private val pending = LinkedHashMap<UUID, Pair<Long, Wire.Frame.Data>>()
    private val seen = LinkedHashSet<UUID>()
    private val oneShotIds = OrderedIds()
    private val seenOneShot = OrderedReplay()
    private val receiveLock = Any()
    private var opened = false
    private var latestSnapshot: Wire.Frame.Data? = null
    private var latestDashboard: Wire.Frame.Data? = null
    val wake = Semaphore(0)
    @Synchronized fun beginSession() {
        if (opened) {
            pending.entries.removeAll { it.value.second.bytes[0].toInt() !in 4..5 }
            latestSnapshot = null
            latestDashboard = null
        }
        opened = true
    }
    @Synchronized fun replaceSnapshot(payload: Payload.Snapshot) {
        latestSnapshot = Wire.Frame.Data(UUID.randomUUID(), Wire.encode(payload))
        signal()
    }
    @Synchronized fun replaceDashboard(payload: CompanionMessage.Dashboard) {
        latestDashboard = Wire.Frame.Data(UUID.randomUUID(), Wire.encode(Payload.Core(payload)))
        signal()
    }
    @Synchronized fun enqueue(payload: Payload): Boolean = enqueueTracked(payload) != null
    @Synchronized fun enqueueTracked(payload: Payload): UUID? {
        expire()
        if (pending.size >= capacity) return null
        val encoded = Wire.encode(payload)
        val id = if (oneShot(payload)) oneShotIds.next() else UUID.randomUUID()
        val lifetime = if (payload is Payload.Auxiliary) TimeUnit.SECONDS.toNanos(20)
            else TimeUnit.MINUTES.toNanos(2)
        pending[id] = clock() + lifetime to Wire.Frame.Data(id, encoded)
        signal()
        return id
    }
    @Synchronized fun discard(id: UUID) { pending.remove(id); signal() }
    @Synchronized fun snapshot(): List<Wire.Frame.Data> {
        expire()
        return listOfNotNull(latestSnapshot, latestDashboard) + pending.values.map { it.second }
    }
    private fun expire() {
        val now = clock()
        pending.entries.removeAll { now - it.value.first >= 0L }
    }
    @Synchronized fun stillPending(id: UUID): Boolean {
        expire()
        return pending.containsKey(id) || latestSnapshot?.id == id || latestDashboard?.id == id
    }
    @Synchronized fun discardPending() {
        pending.clear(); latestSnapshot = null; latestDashboard = null; signal()
    }
    @Synchronized fun acknowledge(id: UUID) {
        pending.remove(id)
        if (latestSnapshot?.id == id) latestSnapshot = null
        if (latestDashboard?.id == id) latestDashboard = null
    }
    private fun oneShot(payload: Payload) =
        payload is Payload.Text || payload is Payload.Auxiliary || payload is Payload.AuxiliaryEnd

    // Never hold the sender queue monitor while invoking a transport callback.
    fun accept(frame: Wire.Frame.Data, receive: (Payload) -> Boolean): Boolean = synchronized(receiveLock) {
        val payload = Wire.decode(frame.bytes)
        if (oneShot(payload)) {
            when (seenOneShot.inspect(frame.id)) {
                OrderedReplay.Result.INVALID -> return@synchronized false
                OrderedReplay.Result.REPLAY -> return@synchronized true // ACK only; never deliver again.
                OrderedReplay.Result.NEW -> Unit
            }
            if (!receive(payload)) return@synchronized false
            check(seenOneShot.consume(frame.id))
        } else {
            if (frame.id in seen) return@synchronized true
            if (!receive(payload)) return@synchronized false
            seen.add(frame.id)
            if (seen.size > history) seen.remove(seen.first())
        }
        true
    }
    fun clear() {
        discardPending()
        synchronized(receiveLock) { seen.clear(); seenOneShot.clear() }
    }
    @Synchronized private fun signal() { if (wake.availablePermits() == 0) wake.release() }
}

// Called only after server-pinned TLS handshake and application authentication. Both directions have heartbeats.
internal class WireSession(
    private val socket: Socket, private val input: DataInputStream, private val output: DataOutputStream,
    private val mailbox: Mailbox, private val receive: (Payload) -> Boolean
) {
    private fun write(frame: Wire.Frame) = synchronized(output) { Wire.write(output, frame) }
    fun run() {
        mailbox.beginSession()
        socket.tcpNoDelay = true
        socket.soTimeout = 25_000
        val writer = Thread {
            val sent = HashSet<UUID>()
            val heartbeat = TimeUnit.SECONDS.toNanos(8)
            var lastWrite = System.nanoTime()
            try {
                while (!socket.isClosed && !Thread.currentThread().isInterrupted) {
                    // Old enqueue signals are not heartbeat deadlines. New work is
                    // either in this snapshot or wakes the next iteration.
                    mailbox.wake.drainPermits()
                    val frames = mailbox.snapshot()
                    sent.retainAll(frames.map { it.id }.toSet())
                    frames.filter { sent.add(it.id) }.forEach {
                        if (!mailbox.stillPending(it.id)) return@forEach
                        write(it)
                        lastWrite = System.nanoTime()
                    }
                    if (System.nanoTime() - lastWrite >= heartbeat) {
                        write(Wire.Frame.Ping)
                        lastWrite = System.nanoTime()
                    }
                    // No trailing ping after DATA: a peer closing after its ACK
                    // may reset TCP on unread bytes, losing the ACK.
                    val remaining = (heartbeat - (System.nanoTime() - lastWrite)).coerceAtLeast(1)
                    mailbox.wake.tryAcquire(remaining, TimeUnit.NANOSECONDS)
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
