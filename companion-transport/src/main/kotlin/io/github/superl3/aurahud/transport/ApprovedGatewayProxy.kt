package io.github.superl3.aurahud.transport

import io.github.superl3.aurahud.transport.wire.*
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/** Use only with a dedicated HTTPS/WSS client. The loopback proxy does not decrypt provider TLS
 * or possess gateway/API credentials. Configure the client to verify the actual gateway hostname,
 * disable redirects and retries, and close this exact handle on cancel/session end.
 */
class ApprovedGatewayProxy internal constructor(
    private val operation: CompanionAuxiliary.Operation
) : Closeable {
    private val started = AtomicBoolean()
    private val auth = "Basic " + Base64.getEncoder().encodeToString(
        ("aurahud:" + Base64.getUrlEncoder().withoutPadding().encodeToString(
            ByteArray(32).also { SecureRandom().nextBytes(it) })).toByteArray(Charsets.US_ASCII))
    /** Use only as Proxy-Authorization for this loopback listener. Never log or persist. */
    val proxyAuthorization: String get() = auth
    val authority: String get() = operation.host + ":443"
    /** Local setup only, no provider I/O until a valid CONNECT request. */
    fun start(): Proxy {
        if (!started.compareAndSet(false, true) || operation.closed()) throw IOException("Proxy unavailable")
        try {
            val listener = ServerSocket()
            if (!operation.own(listener)) throw IOException("Proxy cancelled")
            listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 4)
            Thread { acceptLoop(listener) }.apply { isDaemon = true; start() }
            return Proxy(Proxy.Type.HTTP, listener.localSocketAddress)
        } catch (e: Exception) { close(); throw e }
    }

    private fun acceptLoop(listener: ServerSocket) {
        try {
            while (!operation.closed()) {
                val client = listener.accept()
                if (!operation.own(client)) break
                var handedOff = false
                try {
                    client.soTimeout = 2000
                    val decision = ConnectRequest.read(client.inputStream, authority, auth)
                    if (decision != ConnectRequest.Decision.OK) {
                        ConnectRequest.reply(client.outputStream, decision)
                        continue
                    }
                    val request = operation.reserveLane()
                    handedOff = true
                    Thread {
                        try {
                            request.use {
                                val lane = request.open()
                                if (operation.closed()) throw IOException("Proxy cancelled")
                                ConnectRequest.reply(client.outputStream, ConnectRequest.Decision.OK)
                                client.soTimeout = 0
                                client.tcpNoDelay = true
                                OpaqueTlsRelay.bridge(client, lane)
                            }
                        } catch (_: Exception) {
                            // Any failed authorized lane invalidates this group. No replay/fallback.
                            close()
                        } finally {
                            runCatching { client.close() }
                            operation.release(client)
                        }
                    }.apply { isDaemon = true; start() }
                } catch (_: Exception) {
                    // Invalid local request or lane budget exhaustion, no destination data logged.
                    runCatching { ConnectRequest.reply(client.outputStream, ConnectRequest.Decision.DENIED) }
                } finally {
                    if (!handedOff) {
                        runCatching { client.close() }
                        operation.release(client)
                    }
                }
            }
        } catch (_: IOException) {
        } finally { close() }
    }
    override fun close() = operation.close()
    override fun toString() = "ApprovedGatewayProxy(redacted)"
}

/** No prefetch past the header: subsequent bytes belong to the end-to-end TLS connection. */
internal object ConnectRequest {
    enum class Decision { OK, AUTH, DENIED }
    fun read(input: InputStream, authority: String, authorization: String): Decision {
        val bytes = ByteArrayOutputStream()
        var suffix = 0
        while (bytes.size() < 8192) {
            val n = input.read()
            if (n < 0) return Decision.DENIED
            if (n !in 32..126 && n != 13 && n != 10) return Decision.DENIED
            bytes.write(n)
            suffix = (suffix shl 8) or n
            if (suffix == 0x0d0a0d0a) {
                val lines = bytes.toString("US-ASCII").removeSuffix("\r\n\r\n").split("\r\n")
                if (lines.size > 32 || lines.first() !in listOf("CONNECT $authority HTTP/1.1",
                        "CONNECT $authority HTTP/1.0")) return Decision.DENIED
                val headers = lines.drop(1).map {
                    val colon = it.indexOf(':')
                    if (colon <= 0) return Decision.DENIED
                    it.substring(0, colon).lowercase(java.util.Locale.ROOT) to it.substring(colon + 1).trim()
                }
                if (headers.any { it.first in setOf("content-length", "transfer-encoding") })
                    return Decision.DENIED
                val host = headers.filter { it.first == "host" }
                if (host.size > 1 || host.any { it.second != authority }) return Decision.DENIED
                val candidate = headers.filter { it.first == "proxy-authorization" }
                return if (candidate.size == 1 && MessageDigest.isEqual(
                    candidate[0].second.toByteArray(Charsets.US_ASCII), authorization.toByteArray(Charsets.US_ASCII)))
                    Decision.OK else Decision.AUTH
            }
        }
        return Decision.DENIED
    }
    fun reply(output: OutputStream, decision: Decision) {
        val value = when (decision) {
            Decision.OK -> "HTTP/1.1 200 Connection Established\r\n\r\n"
            Decision.AUTH -> "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"AuraHUD\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            Decision.DENIED -> "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        }
        output.write(value.toByteArray(Charsets.US_ASCII)); output.flush()
    }
}
