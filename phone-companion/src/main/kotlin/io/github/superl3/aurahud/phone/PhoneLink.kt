package io.github.superl3.aurahud.phone

import android.content.Context
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*
import java.io.IOException
import java.net.Socket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only a user-started foreground service owns the connection worker. */
internal object PhoneLink {
    data class Status(val connection: ConnectionState, val generation: CompanionGeneration? = null)
    private val status = MutableStateFlow(Status(ConnectionState.DISCONNECTED))
    val connection = status.asStateFlow()
    val state get() = status.value.connection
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
    }
    private var session: Session? = null
    private val main = Handler(Looper.getMainLooper())
    private fun vault(context: Context) = SecretVault(context, "aurahud.phone.credentials.v1")
    private fun name(code: PairCode) = "AuraHUD-" + code.pin.take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun saved(context: Context): Boolean = runCatching { vault(context).hasSaved() }.getOrDefault(false)
    @Synchronized fun currentGeneration() = session?.generation
    @Synchronized fun isCurrent(generation: CompanionGeneration) = session?.generation === generation

    @Synchronized fun start(context: Context, pairing: PairCode?) {
        stop()
        val ctx = context.applicationContext
        val token = ++lifetime
        status.value = Status(ConnectionState.CONNECTING)
        worker = Thread {
            var code: PairCode? = null
            try {
                code = pairing ?: vault(ctx).load()?.let { PairCode.parse(it) }
                val approved = code ?: throw IOException("No approved pairing")
                var confirmed = pairing == null
                var delayMs = 1000L
                val deadline = android.os.SystemClock.elapsedRealtime() + 180_000L
                fun allowed() = confirmed || android.os.SystemClock.elapsedRealtime() < deadline
                while (lifetime == token && allowed()) {
                    try {
                        val endpoints = Lan.discover(ctx, name(approved), 3500)
                        for (endpoint in endpoints) {
                            if (lifetime != token || !allowed() || Thread.currentThread().isInterrupted) break
                            val policy = policyVersion
                            var socket: Socket? = null
                            var live: Session? = null
                            try {
                                val secure = Lan.connect(ctx, endpoint, approved) { opening ->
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
                                val (input, output) = Tls.authenticatePhone(secure, approved)
                                val authenticated = synchronized(this) {
                                    if (lifetime != token || policyVersion != policy || active !== secure || !allowed())
                                        throw IOException("Cancelled")
                                    if (!confirmed) { vault(ctx).save(approved.encode()); confirmed = true }
                                    paired = true
                                    Session(secure).also {
                                        session = it
                                        status.value = Status(ConnectionState.CONNECTED, it.generation)
                                    }
                                }
                                live = authenticated
                                delayMs = 1000L
                                main.post { refreshSnapshot(ctx, authenticated.generation) }
                                WireSession(secure, input, output, authenticated.mailbox) { payload ->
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
                            } catch (_: Exception) {
                                // Wrong pin/secret, stale epoch, timeout or broken link. Try next hint.
                            } finally {
                                runCatching { socket?.close() }
                                synchronized(this) {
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
                live.snapshots.publish(if (access) items.orEmpty() else emptyList())
                if (filter.battery) live.snapshots.dashboard(battery, System.currentTimeMillis())
            }
        } catch (_: Exception) {
            synchronized(this) { if (session?.generation === expected) invalidateLocked() }
        }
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
        val previous = session
        session = null
        if (worker?.isAlive == true) status.value = Status(ConnectionState.CONNECTING)
        runCatching { active?.close() }
        active = null
        previous?.mailbox?.discardPending()
    }
    @Synchronized fun stop(keepFailure: Boolean = false) {
        ++lifetime
        ++policyVersion
        val previous = session
        session = null
        if (!keepFailure || state != ConnectionState.FAILED) status.value = Status(ConnectionState.DISCONNECTED)
        paired = false
        runCatching { active?.close() }; active = null
        previous?.mailbox?.discardPending()
        worker?.interrupt(); worker = null
    }
    @Synchronized fun forget(context: Context): Boolean {
        stop()
        return runCatching { vault(context).clear() }.isSuccess
    }
}
