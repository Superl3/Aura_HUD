package io.github.superl3.aurahud.phone

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.TimeUnit

/** Application-scoped, used only while the user-started foreground service is active. */
internal object PhoneLink {
    @Volatile var state = ConnectionState.DISCONNECTED
        private set
    @Volatile var paired = false
        private set
    @Volatile var detail = "idle"
        private set
    @Volatile private var generation = 0L
    private var worker: Thread? = null
    private var active: Socket? = null
    private val mailbox = Mailbox()
    private val main = Handler(Looper.getMainLooper())
    private fun vault(context: Context) = SecretVault(context, "aurahud.phone.credentials.v1")
    private fun name(code: PairCode) = "AuraHUD-" + code.pin.take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun saved(context: Context): Boolean = try { vault(context).hasSaved() } catch (_: Exception) { false }

    @Synchronized fun start(context: Context, pairing: PairCode?) {
        stop()
        val ctx = context.applicationContext
        val token = ++generation
        state = ConnectionState.CONNECTING
        detail = "connecting"
        worker = Thread {
            var code: PairCode? = null
            try {
                code = pairing ?: vault(ctx).load()?.let { PairCode.parse(it) }
                if (code == null) throw IllegalStateException("No approved pairing")
                val approved = code
                val expectedName = name(approved)
                var confirmed = pairing == null
                var delayMs = 1000L
                val deadline = android.os.SystemClock.elapsedRealtime() + 180_000L
                while (generation == token && (confirmed || android.os.SystemClock.elapsedRealtime() < deadline)) {
                    try {
                        val endpoints = Lan.discover(ctx, expectedName, 3500)
                        val endpoint = endpoints.firstOrNull() ?: throw java.io.IOException("Puck unavailable")
                        val socket = Lan.connect(ctx, endpoint, approved)
                        try {
                            synchronized(this) {
                                if (generation != token) return@Thread
                                active = socket
                            }
                            val input = DataInputStream(socket.inputStream)
                            val output = DataOutputStream(socket.outputStream)
                            Wire.authenticateClient(input, output, approved.secret)
                            synchronized(this) {
                                if (generation != token) return@Thread
                                if (!confirmed) { vault(ctx).save(approved.encode()); confirmed = true }
                                paired = true
                                state = ConnectionState.CONNECTED
                                detail = "connected"
                            }
                            delayMs = 1000L
                            main.post { if (generation == token && state == ConnectionState.CONNECTED) RelayListener.instance?.sync() }
                            WireSession(socket, input, output, mailbox) { payload ->
                                if (generation != token) false else when (payload) {
                                    is Payload.Core -> if (payload.message is CompanionMessage.DismissNotification) {
                                        val id = payload.message.id
                                        main.post {
                                            if (generation == token && state == ConnectionState.CONNECTED)
                                                RelayListener.instance?.dismiss(id)
                                        }
                                        true
                                    } else false
                                    is Payload.Text -> false
                                }
                            }.run()
                        } finally {
                            runCatching { socket.close() }
                            synchronized(this) {
                                if (generation == token) { active = null; state = ConnectionState.CONNECTING; detail = "reconnecting" }
                            }
                        }
                    } catch (_: InterruptedException) { break }
                    catch (_: Exception) {
                        synchronized(this) { if (generation == token) { state = ConnectionState.CONNECTING; detail = "reconnecting" } }
                    }
                    if (generation == token) {
                        Thread.sleep(delayMs)
                        delayMs = (delayMs * 2).coerceAtMost(30_000L)
                    }
                }
                synchronized(this) { if (generation == token) { state = ConnectionState.FAILED; detail = "expired" } }
            } catch (_: InterruptedException) {
            } catch (_: Exception) {
                synchronized(this) { if (generation == token) { state = ConnectionState.FAILED; detail = "failed" } }
            } finally { code?.secret?.fill(0) }
        }.apply { isDaemon = true; start() }
    }
    @Synchronized fun send(payload: Payload): Boolean {
        if (state != ConnectionState.CONNECTED) return false
        return try { mailbox.enqueue(payload) } catch (_: Exception) { false }
    }
    // Stop pending sensitive content and close the authenticated channel when settings change.
    @Synchronized fun policyChanged() {
        runCatching { active?.close() }
        mailbox.discardPending()
    }
    @Synchronized fun stop(keepFailure: Boolean = false) {
        ++generation
        if (!keepFailure || state != ConnectionState.FAILED) {
            state = ConnectionState.DISCONNECTED
            detail = "idle"
        }
        paired = false
        runCatching { active?.close() }; active = null
        worker?.interrupt(); worker = null
        mailbox.clear()
    }
    @Synchronized fun forget(context: Context): Boolean {
        stop()
        return try { vault(context).clear(); true } catch (_: Exception) { false }
    }
}
