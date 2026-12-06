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
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The AH1 value is also the QR payload. Only display in secure, explicitly opened local UI. */
class PairingOffer internal constructor(
    val serviceName: String,
    val code: String,
    val expiresAtElapsedRealtimeMillis: Long
) {
    override fun toString() = "PairingOffer(redacted)"
}
enum class CompanionTextKind { MEMO, TELEPROMPTER }
class CompanionText(val kind: CompanionTextKind, val text: String) {
    val origin = DataOrigin.COMPANION
    override fun toString() = "CompanionText(redacted)"
}

/** Owns one listener lifetime, but a distinct authenticated generation for every socket. */
class PuckCompanionTransport(context: Context) : AuthenticatedCompanionTransport, AutoCloseable {
    private val context = context.applicationContext
    private val vault = SecretVault(this.context, "aurahud.puck.credentials.v1")
    private val inbox = AuthenticatedInbox()
    override val authenticatedState = inbox.state
    private val status = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connection = status.asStateFlow()
    private val protocolStatus = MutableStateFlow(CompanionProtocolNotice.NONE)
    /** A pre-secret version attempt is only advisory, not a paired identity. */
    val protocolNotice = protocolStatus.asStateFlow()
    // Legacy notification flow intentionally empty: only authenticatedState is authoritative.
    override val incoming: Flow<CompanionMessage> = emptyFlow()
    val incomingText: Flow<CompanionDelivery<CompanionText>> = inbox.imports

    private val paired = MutableStateFlow(vault.hasSaved())
    val hasPairing = paired.asStateFlow()
    private val offer = MutableStateFlow<PairingOffer?>(null)
    val pairingOffer = offer.asStateFlow()
    private val actualName = MutableStateFlow<String?>(null)
    val registeredServiceName = actualName.asStateFlow()
    private val endpoint = MutableStateFlow<String?>(null)
    /** Local untrusted IP:port hint for explicit user transfer if Android NSD cannot resolve.
     * Not a credential, still keep it out of logs. Null whenever listener is unavailable.
     */
    val registeredEndpoint = endpoint.asStateFlow()

    private class Session(val generation: CompanionGeneration, val socket: Socket, val mailbox: Mailbox,
        tls: javax.net.ssl.SSLContext) {
        val auxiliary = CompanionAuxiliary(socket, tls, mailbox)
    }
    private var session: Session? = null
    private var worker: Thread? = null
    private var server: SSLServerSocket? = null
    private var active: Socket? = null
    private class Authenticated(val input: DataInputStream, val output: DataOutputStream)
    private var preAuth: PreAuthPool<Authenticated>? = null
    @Volatile private var lifetime = 0L

    /** Internal source check for the optional N VPN; never display or persist this address. */
    @Synchronized fun authenticatedPeerAddress(): java.net.InetAddress? =
        if (session != null && authenticatedState.value.connection == ConnectionState.CONNECTED)
            active?.takeIf { !it.isClosed }?.inetAddress else null

    /** The settings screen requests an exact local-only Wi-Fi link. This transport owns its lifetime. */
    @Synchronized fun requestPrivateWifi(): ProviderResult<Unit> {
        if (session != null) return ProviderResult.Failure("Disconnect current AuraHUD session first")
        return try {
            io.github.superl3.puckbridge.BridgeLink.requestPrivateWifi(context, this)
            ProviderResult.Success(Unit, DataOrigin.DEVICE)
        } catch (_: Exception) { ProviderResult.Failure("Private Wi-Fi request unavailable") }
    }
    suspend fun releasePrivateWifi() = withContext(Dispatchers.IO) {
        synchronized(this@PuckCompanionTransport) {
            stopLocked()
            io.github.superl3.puckbridge.BridgeLink.releasePrivateWifi(this@PuckCompanionTransport)
        }
    }

    fun acceptsImport(delivery: CompanionDelivery<CompanionText>): Boolean = inbox.acceptsImport(delivery)
    /** Does not persist. Approval is single-use, and M rechecks generation before committing. */
    fun approveImport(delivery: CompanionDelivery<CompanionText>): Boolean = inbox.approve(delivery)
    fun discardImport(delivery: CompanionDelivery<CompanionText>) = inbox.discard(delivery)

    suspend fun beginPairing(): ProviderResult<PairingOffer> = withContext(Dispatchers.IO) {
        try {
            synchronized(this@PuckCompanionTransport) {
                if (vault.hasSaved()) return@withContext ProviderResult.Failure("Forget existing phone first")
                stopLocked()
                paired.value = false
                val (tls, pin) = Tls.identity()
                val code = PairCode.generate(pin)
                val deadline = SystemClock.elapsedRealtime() + 180_000L
                val pending = PairingOffer(name(pin), code.encode(), deadline)
                offer.value = pending
                startLocked(tls, code, deadline)
                ProviderResult.Success(pending, DataOrigin.DEVICE)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ProviderResult.Failure("Pairing unavailable") }
    }
    /** Cancel only the enrollment window, not an already accepted credential. */
    suspend fun cancelPairing(expectedCode: String? = null): ProviderResult<Unit> = withContext(Dispatchers.IO) {
        synchronized(this@PuckCompanionTransport) {
            if (paired.value || offer.value == null || (expectedCode != null && offer.value?.code != expectedCode)) return@synchronized ProviderResult.Unavailable("No matching pending pairing")
            stopLocked()
            ProviderResult.Success(Unit, DataOrigin.DEVICE)
        }
    }
    suspend fun startPaired(): ProviderResult<Unit> = withContext(Dispatchers.IO) {
        try {
            synchronized(this@PuckCompanionTransport) {
                val stored = vault.load() ?: return@withContext ProviderResult.Unavailable("Not paired")
                if (worker?.isAlive == true && paired.value) return@withContext ProviderResult.Success(Unit, DataOrigin.DEVICE)
                stopLocked()
                val code = PairCode.parse(stored)
                val (tls, pin) = try { Tls.identity(code.pin) } catch (_: Exception) {
                    code.secret.fill(0)
                    return@withContext ProviderResult.Failure("Stored TLS identity unavailable; explicitly forget and pair again")
                }
                if (!Wire.same(pin, code.pin)) {
                    code.secret.fill(0)
                    return@withContext ProviderResult.Failure("Identity changed; pair again")
                }
                paired.value = true
                startLocked(tls, code, Long.MAX_VALUE)
                ProviderResult.Success(Unit, DataOrigin.DEVICE)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ProviderResult.Failure("Credentials or network unavailable") }
    }
    override suspend fun connect(peer: CompanionPeer): ProviderResult<Unit> {
        if (peer.id != "phone") return ProviderResult.Failure("Unknown peer")
        val start = startPaired()
        if (start !is ProviderResult.Success) return start
        val connected = withTimeoutOrNull(15_000) { authenticatedState.first { it.connection == ConnectionState.CONNECTED } }
        return if (connected != null) ProviderResult.Success(Unit, DataOrigin.COMPANION)
        else ProviderResult.Unavailable("Waiting for approved phone")
    }

    private fun name(pin: ByteArray) = "AuraHUD-" + pin.take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun current(token: Long) = lifetime == token
    private fun allowed(deadline: Long) = paired.value || SystemClock.elapsedRealtime() < deadline
    private fun reset(next: ConnectionState) { inbox.reset(next); status.value = next }

    private fun startLocked(tls: javax.net.ssl.SSLContext, code: PairCode, deadline: Long) {
        val token = ++lifetime
        reset(ConnectionState.CONNECTING)
        worker = Thread {
            try {
                while (current(token) && allowed(deadline)) {
                    val selected = Lan.wifi(context)
                    val address = selected?.second
                    if (address == null) { Thread.sleep(2000); continue }
                    val listener = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
                    try {
                        listener.enabledProtocols = listener.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                        listener.bind(InetSocketAddress(address, 0), 4)
                        listener.soTimeout = 500
                        synchronized(this) {
                            if (!current(token)) return@Thread
                            server = listener
                            endpoint.value = address.hostAddress + ":" + listener.localPort
                        }
                        val nsd = context.getSystemService(NsdManager::class.java)
                        val ready = CountDownLatch(1)
                        val registered = AtomicReference<String?>()
                        val registration = object : NsdManager.RegistrationListener {
                            override fun onServiceRegistered(info: NsdServiceInfo) {
                                registered.set(info.serviceName)
                                ready.countDown()
                            }
                            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { ready.countDown() }
                            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
                            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
                        }
                        try {
                            if (nsd != null) {
                                val started = runCatching {
                                    nsd.registerService(NsdServiceInfo().apply {
                                        serviceName = name(code.pin); serviceType = Wire.SERVICE_TYPE; port = listener.localPort
                                        if (android.os.Build.VERSION.SDK_INT >= 33) network = selected?.first
                                    }, NsdManager.PROTOCOL_DNS_SD, registration)
                                }.isSuccess
                                if (started) ready.await(4, TimeUnit.SECONDS)
                                val registeredName = registered.get()
                                synchronized(this) {
                                    if (!current(token)) return@Thread
                                    actualName.value = registeredName
                                    if (registeredName != null) offer.value?.let {
                                        offer.value = PairingOffer(registeredName, it.code, it.expiresAtElapsedRealtimeMillis)
                                    }
                                }
                            }
                            // Keep the pinned listener usable for an explicit local endpoint
                            // even if Android/OEM multicast discovery fails.
                            while (current(token) && allowed(deadline) && Lan.wifi(context) == selected) {
                                val handshakes = PreAuthPool<Authenticated>()
                                val admitted = synchronized(this) {
                                    if (!current(token)) false
                                    else { preAuth = handshakes; true }
                                }
                                if (!admitted) { handshakes.close(); return@Thread }
                                var winner: Pair<Socket, Authenticated>? = null
                                try {
                                    var lastAnnouncement = 0L
                                    while (current(token) && allowed(deadline) && Lan.wifi(context) == selected) {
                                        winner = handshakes.take()
                                        if (winner != null) break
                                        val now = SystemClock.elapsedRealtime()
                                        if (now - lastAnnouncement >= 2000 || lastAnnouncement == 0L) {
                                            selected?.first?.let { network ->
                                                io.github.superl3.puckbridge.BridgeLink.announce(context, network, address, name(code.pin), listener.localPort)
                                            }
                                            lastAnnouncement = now
                                        }
                                        val candidateSocket = try { listener.accept() as SSLSocket }
                                            catch (_: java.net.SocketTimeoutException) { continue }
                                        handshakes.submit(candidateSocket) { raw ->
                                            val candidate = raw as SSLSocket
                                            Tls.configure(candidate)
                                            candidate.startHandshake()
                                            val input = DataInputStream(candidate.inputStream)
                                            val output = DataOutputStream(candidate.outputStream)
                                            try {
                                                Wire.authenticateServer(input, output, snapshotProtocol = true, auxiliaryProtocol = true) { secret ->
                                                    synchronized(this) {
                                                        if (!current(token) || !allowed(deadline) ||
                                                            !Wire.same(secret, code.secret) || Lan.wifi(context) != selected ||
                                                            !handshakes.claim(candidate)) false
                                                        else {
                                                            if (!paired.value) { vault.save(code.encode()); paired.value = true }
                                                            offer.value = null
                                                            true
                                                        }
                                                    }
                                                }
                                            } catch (e: ProtocolNegotiationException) {
                                                synchronized(this) {
                                                    if (current(token) && preAuth === handshakes && session == null)
                                                        protocolStatus.value = e.notice
                                                }
                                                throw e
                                            }
                                            Authenticated(input, output)
                                        }
                                    }
                                } finally {
                                    handshakes.close()
                                    synchronized(this) { if (preAuth === handshakes) preAuth = null }
                                }
                                val (socket, authenticated) = winner ?: break
                                var accepted: Session? = null
                                try {
                                    val live = synchronized(this) {
                                        if (!current(token)) return@Thread
                                        if (Lan.wifi(context) != selected || session != null)
                                            throw IOException("Local link changed")
                                        active = socket
                                        Session(inbox.begin(), socket, Mailbox(), tls).also {
                                            session = it
                                            protocolStatus.value = CompanionProtocolNotice.NONE
                                            status.value = ConnectionState.CONNECTED
                                        }
                                    }
                                    accepted = live
                                    // Callback uses captured authenticated identity, never the current generation.
                                    WireSession(socket, authenticated.input, authenticated.output, live.mailbox) { payload ->
                                        current(token) && inbox.receive(live.generation, payload)
                                    }.run()
                                } catch (_: Exception) {
                                    // No peer address, keys, or payload logging.
                                } finally {
                                    runCatching { socket.close() }
                                    synchronized(this) {
                                        accepted?.let {
                                            it.auxiliary.close()
                                            it.mailbox.discardPending()
                                            if (session === it) {
                                                inbox.end(it.generation, ConnectionState.CONNECTING)
                                                session = null
                                                status.value = ConnectionState.CONNECTING
                                            }
                                        }
                                        if (current(token) && active === socket) active = null
                                    }
                                }
                                if (current(token)) Thread.sleep(750)
                            }
                        } finally { runCatching { nsd?.unregisterService(registration) } }
                    } catch (_: Exception) {
                        if (current(token)) Thread.sleep(2000)
                    } finally {
                        runCatching { listener.close() }
                        synchronized(this) {
                            if (current(token) && server === listener) {
                                server = null; actualName.value = null; endpoint.value = null
                            }
                        }
                    }
                }
            } catch (_: InterruptedException) {
            } catch (_: Exception) {
                synchronized(this) { if (current(token)) reset(ConnectionState.FAILED) }
            } finally {
                code.secret.fill(0)
                synchronized(this) {
                    if (current(token)) {
                        offer.value = null
                        actualName.value = null
                        endpoint.value = null
                        if (status.value != ConnectionState.FAILED) reset(ConnectionState.DISCONNECTED)
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }
    override suspend fun send(message: CompanionMessage): ProviderResult<Unit> = synchronized(this) {
        val live = session ?: return@synchronized ProviderResult.Unavailable("Disconnected")
        if (message !is CompanionMessage.DismissNotification) return@synchronized ProviderResult.Failure("Unsupported direction")
        val observed = authenticatedState.value
        if (observed.generation !== live.generation || observed.notifications?.none { it.id == message.id } != false)
            return@synchronized ProviderResult.Unavailable("Notification unavailable")
        try {
            if (live.mailbox.enqueue(Payload.Core(message))) ProviderResult.Success(Unit, DataOrigin.COMPANION)
            else ProviderResult.Unavailable("Queue full")
        } catch (_: Exception) { ProviderResult.Failure("Invalid message") }
    }
    /** Advisory only, not a provider probe; never auto-upload or select a relay. */
    fun hasValidatedInternet(): Boolean = Lan.defaultInternetValidated(context)
    @Synchronized fun auxiliaryKind(): AuxKind? = session?.auxiliary?.kind()

    /** Reserve only after explicit external-AI consent. Capture this object before queuing IO;
     * close the SAME object on consent revoke, caller cancel or normal end.
     */
    @Synchronized fun prepareApprovedGatewayProxy(expected: CompanionGeneration, gatewayOrigin: String): ApprovedGatewayProxy {
        val live = session?.takeIf { it.generation === expected } ?: throw IOException("Companion unavailable")
        val host = GatewayOrigin.host(gatewayOrigin) ?: throw IOException("Invalid HTTPS gateway origin")
        return ApprovedGatewayProxy(live.auxiliary.reserve(AuxKind.AI, host))
    }

    /** Reserve only after approval of the exact finalized immutable local file.
     * Phone also requires a separate one-use consent. Never retries or deletes the original.
     */
    @Synchronized fun prepareApprovedRecording(expected: CompanionGeneration, source: File): ApprovedRecordingTransfer {
        val live = session?.takeIf { it.generation === expected } ?: throw IOException("Companion unavailable")
        val length = source.length()
        require(source.isFile && length in 1..RecordingWire.MAX_BYTES)
        return ApprovedRecordingTransfer(live.auxiliary.reserve(AuxKind.RECORDING),
            source, length, source.lastModified())
    }
    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        synchronized(this@PuckCompanionTransport) {
            stopLocked()
            // App-only request belongs solely to this transport. Explicit disconnect
            // must cancel both its platform request and any scheduled recovery.
            io.github.superl3.puckbridge.BridgeLink.releasePrivateWifi(this@PuckCompanionTransport)
        }
    }
    suspend fun forgetPhone(): ProviderResult<Unit> = withContext(Dispatchers.IO) {
        synchronized(this@PuckCompanionTransport) {
            stopLocked()
            io.github.superl3.puckbridge.BridgeLink.releasePrivateWifi(this@PuckCompanionTransport)
            paired.value = false
            // Both credentials and server identity must be invalidated; attempt both even on failure.
            val cleared = runCatching { vault.clear() }.isSuccess
            val identityCleared = runCatching { Tls.clearIdentity() }.isSuccess
            if (cleared && identityCleared) ProviderResult.Success(Unit, DataOrigin.DEVICE)
            else ProviderResult.Failure("Could not delete credentials")
        }
    }
    @Synchronized override fun close() {
        stopLocked()
        io.github.superl3.puckbridge.BridgeLink.releasePrivateWifi(this)
    }
    private fun stopLocked() {
        ++lifetime
        // Invalidate before socket close, queue drain, and worker interruption.
        reset(ConnectionState.DISCONNECTED)
        protocolStatus.value = CompanionProtocolNotice.NONE
        offer.value = null
        actualName.value = null
        endpoint.value = null
        session?.auxiliary?.close()
        session?.mailbox?.discardPending()
        session = null
        preAuth?.close(); preAuth = null
        runCatching { active?.close() }; active = null
        runCatching { server?.close() }; server = null
        worker?.interrupt(); worker = null
    }
}
