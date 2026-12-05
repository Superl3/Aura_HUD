package io.github.superl3.aurahud.phone

import android.content.Context
import io.github.superl3.aurahud.transport.wire.*
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Inet4Address
import java.net.Socket

/** No arbitrary endpoint or remote file path accepted. Consent is one-shot per live control socket. */
internal class PhoneAuxiliary(val kind: AuxKind) : Closeable {
    private val resources = LaneResources()
    @Volatile var cancelled = false
        private set
    fun closed() = resources.isClosed()
    override fun close() { cancelled = true; resources.close() }

    fun run(context: Context, endpoint: LanEndpoint, source: Inet4Address?, code: PairCode, offer: Payload.Auxiliary,
        commit: (File) -> Boolean) {
        var partial: File? = null
        try {
            val local = Lan.connect(context, endpoint.copy(port = offer.port), code,
                source ?: throw IOException("Control route unavailable")) { resources.own(it) }
            if (!resources.own(local)) throw IOException("Lane cancelled")
            Tls.verifyPinned(local, code)
            val input = DataInputStream(local.inputStream)
            val output = DataOutputStream(local.outputStream)
            AuxHandshake.client(input, output, offer.nonce)
            // Only now is the nonce accepted by the current Puck lane.
            // No provider contact on rejected, cancelled or stale offers.
            val remote = if (kind == AuxKind.AI) {
                val network = Lan.internet(context) ?: throw IOException("Internet unavailable")
                val socket = network.socketFactory.createSocket()
                if (!resources.own(socket)) throw IOException("Lane cancelled")
                val host = offer.gatewayHost ?: throw IOException("Gateway unavailable")
                val address = network.getAllByName(host).firstOrNull { GatewayOrigin.publicAddress(it) }
                    ?: throw IOException("Public gateway unavailable")
                if (resources.isClosed()) throw IOException("Lane cancelled")
                socket.connect(InetSocketAddress(address, 443), 5000)
                socket.tcpNoDelay = true
                socket
            } else {
                val destination = RecordingInbox.destination(context)
                if (destination.exists() || destination.parentFile!!.usableSpace < offer.length + 16 * 1024 * 1024)
                    throw IOException("Recording storage unavailable")
                null
            }
            if (resources.isClosed()) throw IOException("Lane cancelled")
            local.soTimeout = if (kind == AuxKind.AI) 0 else 25_000
            local.tcpNoDelay = true
            output.writeByte(1)
            output.flush()
            if (remote != null) {
                OpaqueTlsRelay.bridge(local, remote)
            } else {
                val directory = RecordingInbox.destination(context).parentFile!!
                // Only one phone lane can write; clear incomplete files left by process death.
                directory.listFiles()?.filter { it.name.startsWith("part-") }?.forEach { it.delete() }
                val temp = File.createTempFile("part-", ".tmp", directory)
                partial = temp
                temp.outputStream().use {
                    RecordingWire.receive(input, it, offer.length)
                    it.fd.sync()
                }
                if (!commit(temp)) throw IOException("Recording cancelled")
                partial = null
                output.writeByte(1)
                output.flush()
            }
        } finally {
            partial?.delete()
            resources.close()
        }
    }
}

/** App-private single received recording; export requires an explicit system document picker.
 * No remote file name, path traversal, automatic gallery write or overwrite.
 */
internal object RecordingInbox {
    fun destination(context: Context): File {
        val dir = File(context.filesDir, "received-recording")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Storage unavailable")
        return File(dir, "recording.mp4")
    }
    fun commit(context: Context, partial: File): Boolean {
        val destination = destination(context)
        return !destination.exists() && partial.renameTo(destination)
    }
}
