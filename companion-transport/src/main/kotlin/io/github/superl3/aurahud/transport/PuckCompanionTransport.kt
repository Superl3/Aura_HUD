package io.github.superl3.aurahud.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Display only in an explicitly opened, secure local pairing UI; never log or persist the offer. */
class PairingOffer internal constructor(val serviceName: String, val code: String) {
    override fun toString() = "PairingOffer(redacted)"
}
enum class CompanionTextKind { MEMO, TELEPROMPTER }
class CompanionText(val kind: CompanionTextKind, val text: String) {
    val origin = DataOrigin.COMPANION
    override fun toString() = "CompanionText(redacted)"
}

/** A single phone, one listener, no XR session and no global app-side lifecycle assumptions. */
class PuckCompanionTransport(context: Context) : CompanionTransport, AutoCloseable {
    private val context = context.applicationContext
    private val vault = SecretVault(this.context, "aurahud.puck.credentials.v1")
    private val state = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connection = state.asStateFlow()
    private val messages = Channel<CompanionMessage>(64)
    override val incoming = messages.receiveAsFlow()
    private val texts = Channel<CompanionText>(16)
    val incomingText = texts.receiveAsFlow()
    private val mailbox = Mailbox()
    private var worker: Thread? = null
    private var server: SSLServerSocket? = null
    private var active: Socket? = null
    @Volatile private var generation = 0L
    private val paired = MutableStateFlow(vault.hasSaved())
    val hasPairing = paired.asStateFlow()

    // Call from explicit user pairing action. Existing trust must be revoked first.
    suspend fun beginPairing(): ProviderResult<PairingOffer> = withContext(Dispatchers.IO) {
        try {
            synchronized(this@PuckCompanionTransport) {
                if (vault.load() != null) return@withContext ProviderResult.Failure("Forget existing phone first")
                stopLocked()
                paired.value = false
                val (tls, pin) = Tls.identity()
                val code = PairCode.generate(pin)
                val name = name(pin)
                val deadline = SystemClock.elapsedRealtime() + 180_000L
                startLocked(tls, code, deadline)
                ProviderResult.Success(PairingOffer(name, code.encode()), DataOrigin.DEVICE)
            }
        } catch (_: Exception) { ProviderResult.Failure("Pairing unavailable") }
    }

    /** Start listening for the already approved phone; M calls only when user enables companion. */
    suspend fun startPaired(): ProviderResult<Unit> = withContext(Dispatchers.IO) {
        try {
            synchronized(this@PuckCompanionTransport) {
                val stored = vault.load() ?: return@withContext ProviderResult.Unavailable("Not paired")
                if (worker?.isAlive == true) return@withContext ProviderResult.Success(Unit, DataOrigin.DEVICE)
                stopLocked()
                val code = PairCode.parse(stored)
                val (tls, pin) = Tls.identity()
                if (!Wire.same(pin, code.pin)) return@withContext ProviderResult.Failure("Identity changed; pair again")
                paired.value = true
                startLocked(tls, code, Long.MAX_VALUE)
                ProviderResult.Success(Unit, DataOrigin.DEVICE)
            }
        } catch (_: Exception) { ProviderResult.Failure("Credentials or network unavailable") }
    }

    override suspend fun connect(peer: CompanionPeer): ProviderResult<Unit> {
        if (peer.id != "phone") return ProviderResult.Failure("Unknown peer")
        val start = startPaired()
        if (start !is ProviderResult.Success) return start
        val connected = withTimeoutOrNull(15_000) { connection.first { it == ConnectionState.CONNECTED } }
        return if (connected != null) ProviderResult.Success(Unit, DataOrigin.COMPANION)
        else ProviderResult.Unavailable("Waiting for approved phone")
    }

    private fun name(pin: ByteArray) = "AuraHUD-" + pin.take(6).joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun startLocked(tls: javax.net.ssl.SSLContext, code: PairCode, deadline: Long) {
        val token = ++generation
        state.value = ConnectionState.CONNECTING
        worker = Thread {
            try {
                while (current(token) && (paired.value || SystemClock.elapsedRealtime() < deadline)) {
                    val address = Lan.wifi(context)?.second
                    if (address == null) { Thread.sleep(2000); continue }
                    val listener = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
                    try {
                        listener.enabledProtocols = listener.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                        listener.bind(InetSocketAddress(address, 0), 4)
                        listener.soTimeout = 2000
                        synchronized(this) {
                            if (!current(token)) return@Thread
                            server = listener
                        }
                        val nsd = context.getSystemService(NsdManager::class.java) ?: throw IOException("Discovery unavailable")
                        val ready = CountDownLatch(1)
                        var registered = false
                        val registration = object : NsdManager.RegistrationListener {
                            override fun onServiceRegistered(info: NsdServiceInfo) { registered = true; ready.countDown() }
                            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { ready.countDown() }
                            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
                            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
                        }
                        try {
                            nsd.registerService(NsdServiceInfo().apply {
                                serviceName = name(code.pin); serviceType = Wire.SERVICE_TYPE; port = listener.localPort
                            }, NsdManager.PROTOCOL_DNS_SD, registration)
                            if (!ready.await(4, TimeUnit.SECONDS) || !registered) throw IOException("Discovery unavailable")
                            while (current(token) && (paired.value || SystemClock.elapsedRealtime() < deadline)
                                && Lan.wifi(context)?.second == address) {
                                val socket = try { listener.accept() as SSLSocket } catch (_: java.net.SocketTimeoutException) { continue }
                                try {
                                    synchronized(this) {
                                        if (!current(token)) return@Thread
                                        active = socket
                                    }
                                    Tls.configure(socket)
                                    socket.startHandshake()
                                    val input = DataInputStream(socket.inputStream)
                                    val output = DataOutputStream(socket.outputStream)
                                    Wire.authenticateServer(input, output) { candidate ->
                                        synchronized(this) {
                                            if (!current(token) || !Wire.same(candidate, code.secret) ||
                                                (!paired.value && SystemClock.elapsedRealtime() >= deadline)) false
                                            else {
                                                if (!paired.value) { vault.save(code.encode()); paired.value = true }
                                                true
                                            }
                                        }
                                    }
                                    synchronized(this) {
                                        if (!current(token)) return@Thread
                                        state.value = ConnectionState.CONNECTED
                                    }
                                    WireSession(socket, input, output, mailbox) { payload ->
                                        current(token) && receive(payload)
                                    }.run()
                                } catch (_: Exception) {
                                    // No peer address, secrets, or payloads in logs.
                                } finally {
                                    runCatching { socket.close() }
                                    synchronized(this) {
                                        if (current(token)) { active = null; state.value = ConnectionState.CONNECTING }
                                    }
                                }
                                if (current(token)) Thread.sleep(750)
                            }
                        } finally { runCatching { nsd.unregisterService(registration) } }
                    } catch (_: Exception) {
                        if (current(token)) Thread.sleep(2000)
                    } finally {
                        runCatching { listener.close() }
                        synchronized(this) { if (current(token)) server = null }
                    }
                }
            } catch (_: InterruptedException) {
            } catch (_: Exception) {
                synchronized(this) { if (current(token)) state.value = ConnectionState.FAILED }
            } finally {
                code.secret.fill(0)
                synchronized(this) {
                    if (current(token) && state.value != ConnectionState.FAILED) state.value = ConnectionState.DISCONNECTED
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun current(token: Long) = generation == token

    private fun receive(payload: Payload): Boolean = when (payload) {
        is Payload.Core -> messages.trySend(payload.message).isSuccess
        is Payload.Text -> texts.trySend(CompanionText(
            if (payload.kind == TextKind.MEMO) CompanionTextKind.MEMO else CompanionTextKind.TELEPROMPTER,
            payload.text)).isSuccess
    }
    override suspend fun send(message: CompanionMessage): ProviderResult<Unit> = synchronized(this) {
        if (state.value != ConnectionState.CONNECTED) return@synchronized ProviderResult.Unavailable("Disconnected")
        if (message !is CompanionMessage.DismissNotification) return@synchronized ProviderResult.Failure("Unsupported direction")
        try {
            if (mailbox.enqueue(Payload.Core(message))) ProviderResult.Success(Unit, DataOrigin.COMPANION)
            else ProviderResult.Unavailable("Queue full")
        } catch (_: Exception) { ProviderResult.Failure("Invalid message") }
    }
    override suspend fun disconnect() = withContext(Dispatchers.IO) { close() }
    suspend fun forgetPhone(): ProviderResult<Unit> = withContext(Dispatchers.IO) {
        synchronized(this@PuckCompanionTransport) {
            stopLocked()
            paired.value = false
            try { vault.clear(); Tls.clearIdentity(); ProviderResult.Success(Unit, DataOrigin.DEVICE) }
            catch (_: Exception) { ProviderResult.Failure("Could not delete credentials") }
        }
    }
    @Synchronized override fun close() { stopLocked() }
    private fun stopLocked() {
        ++generation
        state.value = ConnectionState.DISCONNECTED
        runCatching { active?.close() }; active = null
        runCatching { server?.close() }; server = null
        worker?.interrupt(); worker = null
        mailbox.clear()
        while (messages.tryReceive().isSuccess) Unit
        while (texts.tryReceive().isSuccess) Unit
    }
}
