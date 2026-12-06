package io.github.superl3.aurahud.phone

import android.content.Context
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*
import java.io.IOException
import java.net.Socket
import java.net.Inet4Address
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only a user-started foreground service owns the connection worker. */
internal object PhoneLink {
    data class Status(val connection: ConnectionState, val generation: CompanionGeneration? = null)
    private val status = MutableStateFlow(Status(ConnectionState.DISCONNECTED))
    val connection = status.asStateFlow()
    val state get() = status.value.connection
    @Volatile var protocolNotice = CompanionProtocolNotice.NONE
        private set
    @Volatile var connectionStep = "IDLE"
        private set
    @Synchronized private fun step(token: Long, value: String) { if (lifetime == token) connectionStep = value }
    @Volatile var paired = false
        private set
    @Volatile private var lifetime = 0L
    @Volatile private var policyVersion = 0L
    private var worker: Thread? = null
    private var active: Socket? = null
    private class Session(val socket: Socket) {
        val generation = CompanionGeneration()
        val mailbox = Mailbox()
        val snapshots = SnapshotPublisher(mailbox)
        var access: Boolean? = null
        val consent = AuxiliaryConsent { android.os.SystemClock.elapsedRealtimeNanos() }
        var armedGateway: String? = null
        var group: Group? = null
        val groupReplay = AuxiliaryGroupReplay()
        var auxiliaryFailed = false
        fun closeGroup() {
            val old = group ?: return
            group = null
            old.lanes.values.forEach { it.close() }
            old.lanes.clear()
        }
    }
    private class Group(val gate: AuxiliaryGroupGate) {
        val lanes = HashMap<Int, PhoneAuxiliary>()
    }
    private var session: Session? = null
    private val main = Handler(Looper.getMainLooper())
    private fun vault(context: Context) = SecretVault(context, "aurahud.phone.credentials.v1")
    private fun name(code: PairCode) = "AuraHUD-" + code.pin.take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun saved(context: Context): Boolean = runCatching { vault(context).hasSaved() }.getOrDefault(false)
    @Synchronized fun currentGeneration() = session?.generation
    @Synchronized fun isCurrent(generation: CompanionGeneration) = session?.generation === generation

    @Synchronized fun start(context: Context, pairing: PairCode?, manualHint: LanEndpoint? = null) {
        stop()
        val ctx = context.applicationContext
        val token = ++lifetime
        status.value = Status(ConnectionState.CONNECTING)
        connectionStep = "SEARCHING"
        worker = Thread {
            var code: PairCode? = null
            try {
                code = pairing ?: vault(ctx).load()?.let { PairCode.parse(it) }
                val approved = code ?: throw IOException("No approved pairing")
                var confirmed = pairing == null
                var delayMs = 1000L
                var lastEndpoint: LanEndpoint? = null
                val deadline = android.os.SystemClock.elapsedRealtime() + 180_000L
                fun allowed() = confirmed || android.os.SystemClock.elapsedRealtime() < deadline
                while (lifetime == token && allowed()) {
                    try {
                        // Prefer the last pinned/authenticated endpoint or an explicit manual hint.
                        // They remain untrusted and are not persisted; every attempt repeats TLS pinning.
                        val groupHint = io.github.superl3.puckbridge.BridgeLink.hint(name(approved))
                        val discovered = groupHint?.let { LanEndpoint(name(approved), it.address, it.port) }
                        step(token, if (groupHint != null) "GROUP_HINT" else "NSD_SEARCH")
                        val hints = listOfNotNull(discovered, lastEndpoint, manualHint).distinctBy { it.address to it.port }
                        val endpoints = sequence {
                            yieldAll(hints)
                            yieldAll(Lan.discover(ctx, name(approved), 3500).filter { candidate ->
                                hints.none { it.address == candidate.address && it.port == candidate.port }
                            })
                        }
                        for (endpoint in endpoints) {
                            if (lifetime != token || !allowed() || Thread.currentThread().isInterrupted) break
                            val policy = policyVersion
                            var socket: Socket? = null
                            var live: Session? = null
                            try {
                                val source = groupHint?.takeIf { it.address == endpoint.address && it.port == endpoint.port }?.source
                                step(token, "TCP_CONNECT")
                                val secure = Lan.connect(ctx, endpoint, approved, source) { opening ->
                                    synchronized(this) {
                                        if (lifetime != token || policyVersion != policy) false
                                        else { active = opening; true }
                                    }
                                }
                                socket = secure
                                synchronized(this) {
                                    if (lifetime != token || policyVersion != policy) throw IOException("Cancelled")
                                    active = secure
                                }
                                // All DNS-SD candidates are untrusted. No secret sent before pin verification.
                                step(token, "TLS_AUTH")
                                val (input, output) = Tls.authenticatePhone(secure, approved, auxiliaryProtocol = true)
                                val authenticated = synchronized(this) {
                                    if (lifetime != token || policyVersion != policy || active !== secure || !allowed())
                                        throw IOException("Cancelled")
                                    if (!confirmed) { vault(ctx).save(approved.encode()); confirmed = true }
                                    paired = true
                                    Session(secure).also {
                                        session = it
                                        status.value = Status(ConnectionState.CONNECTED, it.generation)
                                        protocolNotice = CompanionProtocolNotice.NONE
                                        connectionStep = "AUTHENTICATED"
                                    }
                                }
                                live = authenticated
                                lastEndpoint = endpoint
                                delayMs = 1000L
                                main.post { refreshSnapshot(ctx, authenticated.generation) }
                                WireSession(secure, input, output, authenticated.mailbox) { payload ->
                                    if (payload is Payload.Auxiliary) {
                                        // Denial is not a control-link failure; a refused lane times out independently.
                                        return@WireSession acceptAuxiliary(ctx, authenticated, endpoint, approved, payload)
                                    }
                                    if (payload is Payload.AuxiliaryEnd) {
                                        return@WireSession endAuxiliary(authenticated, payload.group)
                                    }
                                    val dismiss = ((payload as? Payload.Core)?.message as? CompanionMessage.DismissNotification)
                                    if (!isCurrent(authenticated.generation) || dismiss == null) false
                                    else {
                                        // Carry the receiving socket's identity through the queued Android callback.
                                        main.post {
                                            if (isCurrent(authenticated.generation))
                                                RelayListener.instance?.dismiss(authenticated.generation, dismiss.id)
                                        }
                                        true
                                    }
                                }.run()
                            } catch (e: Exception) {
                                val diagnostic = when {
                                    e is ProtocolNegotiationException -> {
                                        synchronized(this) {
                                            if (lifetime == token && policyVersion == policy && session == null &&
                                                (protocolNotice != CompanionProtocolNotice.INCOMPATIBLE ||
                                                    e.notice == CompanionProtocolNotice.INCOMPATIBLE)) protocolNotice = e.notice
                                        }
                                        if (e.notice == CompanionProtocolNotice.INCOMPATIBLE) "UPDATE_BOTH_APPS"
                                            else "AUH4_AUTH_UNCONFIRMED"
                                    }
                                    e is LanConnectionFailure -> e.diagnostic
                                    socket == null -> "TCP_OR_ROUTE_FAILED/" + e.javaClass.simpleName
                                    else -> "TLS_OR_SESSION_FAILED/" + e.javaClass.simpleName
                                }
                                step(token, diagnostic)
                                android.util.Log.i("AuraNLink", diagnostic) // phase/type only, never addresses, pin or secret

                                // Wrong pin/secret, stale epoch, timeout or broken link. Try next hint.
                            } finally {
                                runCatching { socket?.close() }
                                synchronized(this) {
                                    live?.closeGroup()
                                    live?.mailbox?.discardPending()
                                    if (lifetime == token && policyVersion == policy) {
                                        if (session === live && live != null) session = null
                                        runCatching { active?.close() }
                                        active = null
                                        status.value = Status(ConnectionState.CONNECTING)
                                    }
                                }
                            }
                            // Successful auth followed by a drop -> discover current endpoint again.
                            if (live != null) break
                        }
                    } catch (_: InterruptedException) { break }
                    catch (_: Exception) { /* bounded backoff */ }
                    if (lifetime == token && allowed()) {
                        Thread.sleep(delayMs)
                        delayMs = (delayMs * 2).coerceAtMost(30_000L)
                    }
                }
                synchronized(this) { if (lifetime == token) status.value = Status(ConnectionState.FAILED) }
            } catch (_: InterruptedException) {
            } catch (_: Exception) {
                synchronized(this) { if (lifetime == token) status.value = Status(ConnectionState.FAILED) }
            } finally { code?.secret?.fill(0) }
        }.apply { isDaemon = true; start() }
    }

    /** Main-thread event/query boundary. Never rebuild from a historical StatusBarNotification callback. */
    fun refreshSnapshot(context: Context, expected: CompanionGeneration) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!isCurrent(expected)) return
        try {
            val filter = RelayPolicy.read(context)
            val listener = RelayListener.instance
            val items = if (listener?.hasAccess() == true) listener.snapshot(expected, filter) else null
            val access = items != null && listener?.hasAccess() == true && RelayListener.instance === listener
            val battery = if (filter.battery) context.getSystemService(BatteryManager::class.java)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } else null
            synchronized(this) {
                val live = session ?: return
                if (live.generation !== expected) return
                // Permission availability transition is an authorization epoch transition, not a delta.
                if (live.access != null && live.access != access) {
                    invalidateLocked()
                    return
                }
                live.access = access
                expireGroup(live)
                live.snapshots.publish(if (access) items.orEmpty() else emptyList())
                if (filter.battery) live.snapshots.dashboard(battery, System.currentTimeMillis())
            }
        } catch (_: Exception) {
            synchronized(this) { if (session?.generation === expected) invalidateLocked() }
        }
    }

    private fun now() = android.os.SystemClock.elapsedRealtimeNanos()
    private fun expireGroup(live: Session) {
        if (live.group?.gate?.expired(now()) == true) live.closeGroup()
    }

    @Synchronized fun armAuxiliary(kind: AuxKind, origin: String? = null): Boolean {
        val live = session ?: return false
        expireGroup(live)
        if (live.group != null || state != ConnectionState.CONNECTED) return false
        val host = if (kind == AuxKind.AI) GatewayOrigin.host(origin.orEmpty()) ?: return false else null
        live.auxiliaryFailed = false
        live.armedGateway = host
        live.consent.arm(kind)
        return true
    }
    @Synchronized fun auxiliaryState(): Pair<AuxKind?, AuxKind?> =
        session?.let { expireGroup(it); it.consent.pending() to it.group?.gate?.kind } ?: (null to null)
    @Synchronized fun auxiliaryFailed(): Boolean = session?.auxiliaryFailed == true
    @Synchronized fun cancelAuxiliary() {
        session?.let {
            it.consent.clear(); it.armedGateway = null; it.auxiliaryFailed = false; it.closeGroup()
        }
    }
    @Synchronized private fun endAuxiliary(expected: Session, group: UUID): Boolean {
        if (session !== expected) return false
        if (expected.group?.gate?.id == group) expected.closeGroup()
        expected.groupReplay.end(group)
        return true
    }
    @Synchronized private fun acceptAuxiliary(context: Context, expected: Session, endpoint: LanEndpoint,
        code: PairCode, offer: Payload.Auxiliary): Boolean {
        if (session !== expected) return false
        expireGroup(expected)
        // First offer consumes separate, short-lived consent. The next lane must belong to the
        // exact same gateway session, in order, and cannot change the independently approved host.
        // Even an offer denied for missing consent is consumed. A new approval
        // cannot resurrect that group under a different frame ID.
        if (expected.group?.gate?.id != offer.group && !expected.groupReplay.first(offer.group)) return true
        val group = expected.group ?: run {
            if (offer.index != 0 || expected.armedGateway != offer.gatewayHost ||
                !expected.consent.consume(offer.kind)) return true
            expected.armedGateway = null
            Group(AuxiliaryGroupGate(offer.group, offer.kind, offer.gatewayHost, now()))
                .also { expected.group = it }
        }
        if (!group.gate.accepts(offer, now())) return true
        val operation = PhoneAuxiliary(offer.kind)
        expected.auxiliaryFailed = false
        group.lanes[offer.index] = operation
        Thread {
            try {
                operation.run(context, endpoint, expected.socket.localAddress as? Inet4Address, code, offer) { temp ->
                    synchronized(this) {
                        session === expected && expected.group === group &&
                            group.lanes[offer.index] === operation && !operation.closed() &&
                            !group.gate.expired(now()) && RecordingInbox.commit(context, temp)
                    }
                }
            } catch (_: Exception) {
                // No endpoint, credentials, recording contents or provider payload in logs.
                synchronized(this) {
                    if (session === expected && expected.group === group && !operation.cancelled) {
                        expected.auxiliaryFailed = true
                        expected.closeGroup()
                    }
                }
            } finally {
                synchronized(this) {
                    if (expected.group === group) {
                        group.lanes.remove(offer.index)
                        if (group.lanes.isEmpty() && group.gate.allUsed()) expected.closeGroup()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        return true
    }
    /** Explicit user text only. Never enqueue a notification delta or retry text into a new epoch. */
    @Synchronized fun send(payload: Payload): Boolean {
        val live = session ?: return false
        if (payload !is Payload.Text || state != ConnectionState.CONNECTED) return false
        return runCatching { live.mailbox.enqueue(payload) }.getOrDefault(false)
    }
    /** Invalidate even an in-progress TLS attempt so it cannot install old authorization state. */
    @Synchronized fun policyChanged() { invalidateLocked() }
    private fun invalidateLocked() {
        ++policyVersion
        protocolNotice = CompanionProtocolNotice.NONE
        val previous = session
        session = null
        if (worker?.isAlive == true) status.value = Status(ConnectionState.CONNECTING)
        runCatching { active?.close() }
        active = null
        previous?.closeGroup()
        previous?.mailbox?.discardPending()
    }
    @Synchronized fun stop(keepFailure: Boolean = false) {
        ++lifetime
        ++policyVersion
        val previous = session
        session = null
        if (!keepFailure || state != ConnectionState.FAILED) {
            protocolNotice = CompanionProtocolNotice.NONE
            status.value = Status(ConnectionState.DISCONNECTED)
            connectionStep = "IDLE"
        }
        paired = false
        runCatching { active?.close() }; active = null
        previous?.closeGroup()
        previous?.mailbox?.discardPending()
        worker?.interrupt(); worker = null
    }
    @Synchronized fun forget(context: Context): Boolean {
        stop()
        return runCatching { vault(context).clear() }.isSuccess
    }
}
