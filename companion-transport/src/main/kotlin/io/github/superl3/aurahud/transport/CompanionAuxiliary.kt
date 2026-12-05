package io.github.superl3.aurahud.transport

import io.github.superl3.aurahud.transport.wire.*
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** Exact finalized file selected by the caller. No background retry or source deletion.
 * A missing commit ACK is an unknown outcome, NOT proof the phone has no copy.
 */
class ApprovedRecordingTransfer internal constructor(
    private val operation: CompanionAuxiliary.Operation,
    private val source: File,
    private val length: Long,
    private val modified: Long
) : Closeable {
    /** IO thread only. Source must remain immutable; success means phone verified and committed. */
    fun send() {
        try {
            fun checkSource() {
                if (!source.isFile || source.length() != length || source.lastModified() != modified)
                    throw IOException("Recording changed")
            }
            checkSource()
            source.inputStream().use { input ->
                operation.reserveLane(length).use { request ->
                    val lane = request.open()
                    checkSource()
                    RecordingWire.send(input, length, DataOutputStream(lane.outputStream),
                        DataInputStream(lane.inputStream))
                    if (request.closed()) throw IOException("Lane cancelled")
                }
            }
        } finally { close() }
    }
    override fun close() = operation.close()
    override fun toString() = "ApprovedRecordingTransfer(redacted)"
}

/** One explicitly approved operation per authenticated control socket. Each AI group allows
 * two fresh lanes, one for the gateway's HTTPS ticket and one for WSS. Recording is exclusive.
 */
internal class CompanionAuxiliary(
    private val control: Socket,
    private val tls: SSLContext,
    private val mailbox: Mailbox
) : Closeable {
    private var closed = false
    private var active: Operation? = null
    private val groupIds = OrderedIds()

    @Synchronized fun kind() = active?.kind
    override fun close() {
        val old = synchronized(this) {
            closed = true
            active.also { active = null }
        }
        old?.close()
    }
    @Synchronized fun reserve(kind: AuxKind, host: String? = null): Operation {
        require(if (kind == AuxKind.AI) host != null && GatewayOrigin.validHost(host) else host == null)
        if (closed || active != null || control.isClosed) throw IOException("Lane unavailable")
        return Operation(kind, host).also { active = it }
    }

    internal inner class Operation(val kind: AuxKind, val host: String?) : Closeable {
        val group = groupIds.next()
        private val resources = LaneResources()
        private val lanes = ArrayList<Request>()
        private var nextIndex = 0
        private var offered = false
        fun own(resource: Closeable) = resources.own(resource)
        fun release(resource: Closeable) = resources.release(resource)
        fun closed() = resources.isClosed()

        fun reserveLane(length: Long = 0): Request = synchronized(this@CompanionAuxiliary) {
            if (active !== this || closed() || this@CompanionAuxiliary.closed)
                throw IOException("Operation cancelled")
            require(if (kind == AuxKind.AI) length == 0L else length in 1..MAX_RECORDING_BYTES)
            if (nextIndex >= (if (kind == AuxKind.AI) MAX_GATEWAY_LANES else 1))
                throw IOException("Lane budget exhausted")
            Request(this, nextIndex++, length).also { lanes.add(it) }
        }

        override fun close() {
            // Close loopback clients/listener before freeing the operation. Requests close their own sockets.
            resources.close()
            val children = synchronized(this@CompanionAuxiliary) { lanes.toList() }
            children.forEach { it.close() }
            synchronized(this@CompanionAuxiliary) {
                if (active === this) {
                    if (offered && !this@CompanionAuxiliary.closed && !control.isClosed)
                        mailbox.enqueue(Payload.AuxiliaryEnd(group))
                    active = null
                }
            }
        }

        internal fun enqueue(request: Request, nonce: UUID, port: Int, length: Long): UUID =
            synchronized(this@CompanionAuxiliary) {
                if (active !== this || closed() || request.closed() || this@CompanionAuxiliary.closed)
                    throw IOException("Lane cancelled")
                mailbox.enqueueTracked(Payload.Auxiliary(kind, port, nonce, length, group, request.index, host))
                    ?.also { offered = true } ?: throw IOException("Lane offer unavailable")
            }
    }

    internal inner class Request(private val operation: Operation, val index: Int, private val length: Long) : Closeable {
        private val resources = LaneResources()
        private val used = AtomicBoolean()
        private var offerId: UUID? = null
        fun own(resource: Closeable) = resources.own(resource)
        fun closed() = resources.isClosed()
        override fun close() {
            resources.close()
            synchronized(this@CompanionAuxiliary) {
                offerId?.let { mailbox.discard(it) }
                offerId = null
            }
        }

        /** IO worker only, one use. Closing the reserved object cancels even before open. */
        fun open(): SSLSocket {
            if (!used.compareAndSet(false, true) || closed()) throw IOException("Lane already used")
            try {
                val listener = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
                if (!own(listener)) throw IOException("Lane cancelled")
                listener.enabledProtocols = listener.supportedProtocols.filter {
                    it == "TLSv1.2" || it == "TLSv1.3"
                }.toTypedArray()
                listener.bind(InetSocketAddress(control.localAddress, 0), 2)
                listener.soTimeout = 1000
                val nonce = UUID.randomUUID()
                synchronized(this@CompanionAuxiliary) {
                    offerId = operation.enqueue(this, nonce, listener.localPort, length)
                }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (System.nanoTime() < deadline && !closed() && !Thread.currentThread().isInterrupted) {
                    val peer = try { listener.accept() as SSLSocket }
                    catch (_: SocketTimeoutException) { continue }
                    if (!own(peer)) throw IOException("Lane cancelled")
                    try {
                        if (peer.inetAddress != control.inetAddress) throw IOException("Wrong peer")
                        Tls.configure(peer)
                        peer.soTimeout = 4000
                        peer.startHandshake()
                        val input = DataInputStream(peer.inputStream)
                        AuxHandshake.server(input, DataOutputStream(peer.outputStream), nonce)
                    } catch (_: IOException) {
                        peer.close()
                        resources.release(peer)
                        continue
                    }
                    // Nonce is single-use; no second peer accepted after authentication.
                    listener.close()
                    resources.release(listener)
                    peer.soTimeout = 15_000
                    if (peer.inputStream.read() != 1) throw IOException("Lane not ready")
                    synchronized(this@CompanionAuxiliary) {
                        if (active !== operation || operation.closed() || closed() || this@CompanionAuxiliary.closed)
                            throw IOException("Lane cancelled")
                    }
                    peer.soTimeout = if (operation.kind == AuxKind.AI) 0 else 25_000
                    peer.tcpNoDelay = true
                    return peer
                }
                throw IOException("Lane unavailable")
            } catch (e: Exception) {
                close()
                throw e
            } finally {
                synchronized(this@CompanionAuxiliary) {
                    offerId?.let { mailbox.discard(it) }
                    offerId = null
                }
            }
        }
    }
}
