package io.github.superl3.aurahud

import android.content.Context
import android.os.SystemClock
import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.contract.CompanionGeneration
import io.github.superl3.aurahud.contract.ExternalMediaGrant
import io.github.superl3.aurahud.transport.PuckCompanionTransport
import io.github.superl3.aurahud.transport.ApprovedGatewayProxy
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** One-use approval, not a saved provider credential. Separate phone relay
 * approval captures the authenticated peer generation before handoff. */
internal class GatewayApproval(
    val origin:String, val credential:String, val mode:RealtimeMode,
    val source:VisualSource, val relayGeneration:CompanionGeneration?,
    val expiresAt:Long
) {
    override fun toString()="GatewayApproval(redacted)"
    fun validInput():Boolean {
        val url=origin.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            url.encodedPath=="/" && url.query==null && url.fragment==null &&
            credential.length in 24..256 && credential.all { it.code in 33..126 } &&
            source!=VisualSource.APPROVED_SCREEN &&
            (mode==RealtimeMode.ASSISTANT || source==VisualSource.NONE) &&
            (relayGeneration==null || url.port==443)
    }
}

internal class ApprovedRealtimeGateway(
    private val approval:GatewayApproval,
    private val phone:PuckCompanionTransport?,
    private val allowed:()->Boolean
):RealtimeConnector,AutoCloseable {
    private var proxy:ApprovedGatewayProxy?=null
    private var client:OkHttpClient?=null
    private var transport:RealtimeTransport?=null
    private var closed=false
    override suspend fun connect():RealtimeTransport {
        if(closed || !allowed()) throw RealtimeFailure(RealtimeIssue.CONSENT)
        try {
            val b=OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectionPool(ConnectionPool(0,1,TimeUnit.SECONDS))
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(8,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS)
                .pingInterval(15,TimeUnit.SECONDS)
            approval.relayGeneration?.let { generation ->
                val peer=phone ?: throw RealtimeFailure(RealtimeIssue.NETWORK)
                if(peer.authenticatedState.value.generation!==generation)
                    throw RealtimeFailure(RealtimeIssue.CONSENT)
                val h=peer.prepareApprovedGatewayProxy(generation,approval.origin)
                proxy=h
                b.proxy(h.start()).proxyAuthenticator { _,response ->
                    if(response.request.header("Proxy-Authorization")!=null) null
                    else response.request.newBuilder().header("Proxy-Authorization",h.proxyAuthorization).build()
                }
            }
            val http=b.build(); client=http
            val wire=GatewayConnector(approval.origin,{ if(allowed()) approval.credential else null },http).connect()
            transport=wire
            if(closed || !allowed()) throw RealtimeFailure(RealtimeIssue.CONSENT)
            return ApprovedRealtimeTransport(wire,{ !closed && allowed() },::close)
        } catch(e:CancellationException) { close(); throw e }
        catch(e:RealtimeFailure) { close(); throw e }
        catch(_:Exception) { close(); throw RealtimeFailure(RealtimeIssue.NETWORK) }
    }
    override fun close() {
        // A suspended connect may return after revocation. Always drain newly acquired resources.
        closed=true
        transport?.close(); transport=null
        client?.dispatcher?.cancelAll(); client?.connectionPool?.evictAll(); client=null
        proxy?.close(); proxy=null
    }
}

/** Shared consent/epoch check at both actual enqueue boundaries. */
internal class ApprovedRealtimeTransport(
    private val wire:RealtimeTransport,
    private val allowed:()->Boolean,
    private val closeOwner:()->Unit
):RealtimeTransport {
    override val events=wire.events
    override fun send(json:String)=allowed() && wire.send(json)
    override fun sendVisual(json:String)=allowed() && wire.sendVisual(json)
    override fun sendAudio(json:String)=if(allowed()) wire.sendAudio(json) else AudioSendResult.REJECTED
    override fun close()=closeOwner()
}

/** Process-scoped AI lease retained through controller and speaker cleanup.
 * All starts/stops are serialized on Main. The IO playback gate reads the
 * atomic flag, the shared ledger, live permissions and peer generation. */
internal class M3RealtimeSession private constructor(
    context:Context,
    private val run:ProcessMedia.Run,
    private val grant:ExternalMediaGrant,
    private val approval:GatewayApproval,
    private val phone:PuckCompanionTransport?,
    private val tools:HudToolDispatcher
) {
    private val app=context.applicationContext
    private val active=AtomicBoolean(true)
    private val mutable=MutableStateFlow(RealtimeStatus(phase=RealtimeStatus.Phase.CONNECTING,source=approval.source))
    val state=mutable.asStateFlow()
    private val gateway=ApprovedRealtimeGateway(approval,phone,::allowed)
    private var controller:RealtimeController?=null
    private var job:Job?=null
    private fun allowed():Boolean=active.get() && ProcessMedia.permitted(run,grant) &&
        ProcessMedia.hasPermissions(app,grant.images,true) &&
        (approval.relayGeneration==null || phone?.authenticatedState?.value?.generation===approval.relayGeneration)
    // Use the authoritative controller snapshot, not the asynchronous HUD mirror.
    fun approvalPhase()=controller?.state?.value?.phase
    fun live()=allowed()
    fun recordingInThisSession()=run.grant.recording && allowed()
    fun stopRecording() { if(recordingInThisSession()) ProcessMedia.stop(run) }
    fun interrupt()=controller?.interrupt()==true
    fun summary()=controller?.requestSummary()==true
    fun stop() {
        active.set(false)
        ProcessMedia.revoke(run,grant)
        gateway.close()
        controller?.stop()
        mutable.value=RealtimeStatus(phase=RealtimeStatus.Phase.STOPPED)
    }
    private fun start() {
        job=ProcessMedia.scope.launch(start=CoroutineStart.LAZY) {
            try {
                val capture=withTimeoutOrNull(8000) { run.ready.await() }
                    ?: throw RealtimeFailure(RealtimeIssue.MEDIA)
                if(!allowed()) throw RealtimeFailure(RealtimeIssue.CONSENT)
                val media=PuckRealtimeMedia(capture,grant,::allowed)
                val playback=PuckRealtimePlayback(ProcessMedia.scope,ProcessMedia.engine(app).speaker,::allowed)
                val c=RealtimeController(ProcessMedia.scope,gateway,media,playback,tools,
                    { val ok=allowed(); RealtimeConsent(ok,ok,ok && grant.images,false) },
                    SystemClock::elapsedRealtimeNanos,halfDuplex=true)
                controller=c
                if(!c.start(approval.mode,approval.source)) throw RealtimeFailure(RealtimeIssue.CONSENT)
                val observer=launch {
                    c.state.collect { if(active.get()) mutable.value=it }
                }
                try { c.awaitStopped(); if(active.get()) mutable.value=c.state.value }
                finally { observer.cancel() }
            } catch(e:CancellationException) { throw e }
            catch(e:RealtimeFailure) {
                if(active.get()) mutable.value=RealtimeStatus(phase=RealtimeStatus.Phase.FAILED,issue=e.issue)
            } catch(_:Exception) {
                if(active.get()) mutable.value=RealtimeStatus(phase=RealtimeStatus.Phase.FAILED,issue=RealtimeIssue.MEDIA)
            } finally {
                active.set(false); ProcessMedia.revoke(run,grant); gateway.close()
                withContext(NonCancellable) { controller?.let { it.stop(); it.awaitStopped() } }
                if(owner===this@M3RealtimeSession) owner=null
            }
        }
        job?.start()
    }
    companion object {
        private var owner:M3RealtimeSession?=null
        fun busy()=owner!=null
        fun launch(context:Context,run:ProcessMedia.Run,grant:ExternalMediaGrant,
                   approval:GatewayApproval,phone:PuckCompanionTransport?,tools:HudToolDispatcher):M3RealtimeSession? {
            if(owner!=null || !approval.validInput() || SystemClock.elapsedRealtime()>approval.expiresAt) return null
            return M3RealtimeSession(context,run,grant,approval,phone,tools).also { owner=it; it.start() }
        }
    }
}
