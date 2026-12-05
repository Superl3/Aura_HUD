package io.github.superl3.aurahud.hardware

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.MotionEvent
import androidx.xr.runtime.Session
import androidx.xr.arcore.*
import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.BufferOverflow
import java.io.Closeable

/** M owns lifecycle, user initiation and session configuration; B never creates an XR session. */
class LiveHardware internal constructor(private val context: Context,
    gestures: GestureConfig, pinch: PinchConfig,
    private val microphone: MicrophoneLeaseProvider): HardwareProvider, Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = MutableStateFlow<Long?>(null)
    private val lock = Any()
    private var generation = 0L
    private var closed = false
    private var trackingJob: Job? = null
    private var managed = false
    private val state = MutableStateFlow(HardwareCapabilities(origin=DataOrigin.DEVICE))
    override val capabilities = state.asStateFlow()
    private val poseBus = MutableSharedFlow<HeadPose>(extraBufferCapacity=1,onBufferOverflow=BufferOverflow.DROP_OLDEST)
    private data class ScopedInput(val foreground: Long, val native: TrackingGeneration?, val event: InputEvent)
    private val eventBus = MutableSharedFlow<ScopedInput>(extraBufferCapacity=16,onBufferOverflow=BufferOverflow.DROP_OLDEST)
    private val trackingState = MutableStateFlow(TrackingSnapshot())
    /** Authoritative nullable pose and gesture availability; consume instead of replaying poses(). */
    val tracking = trackingState.asStateFlow()
    private val handState = MutableStateFlow<Map<HandSide,HandSample>>(emptyMap())
    val hands = handState.asStateFlow()
    private val gate = InputGate()
    private val pad = TouchpadInput()
    private val headPermission = "android.permission.HEAD_TRACKING"
    private val handPermission = "android.permission.HAND_TRACKING"
    private fun permitted(p: String) = context.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private val media = AndroidMedia(context,active,::permitted,::mediaStatus,::mediaIdle,microphone)
    override val audio = media.audio
    override val camera = media.camera
    override val headPose = object: HeadPoseProvider {
        override fun poses()=poseBus.filter { p -> synchronized(lock) {
            active.value!=null && tracker.snapshot.headPose==p &&
                SystemClock.elapsedRealtimeNanos()-p.monotonicNanos in 0..MAX_SAMPLE_GAP
        } }
    }
    override val input = object: InputProvider {
        override fun events()=eventBus.filter { item -> synchronized(lock) {
            val s=tracker.snapshot
            active.value==item.foreground &&
                SystemClock.elapsedRealtimeNanos()-item.event.monotonicNanos in 0..MAX_SAMPLE_GAP &&
                when(item.event.source) {
                    InputSource.HEAD_GESTURE -> s.generation===item.native && s.headOrientationUsable
                    InputSource.HAND_TRACKING -> s.generation===item.native &&
                        (s.naturalGesture?.matches(item.event,SystemClock.elapsedRealtimeNanos(),s.pinchHands)
                            ?: s.pinchHands.isNotEmpty())
                    else -> true
                }
        } }.map { it.event }
    }
    private val mailbox = NativeTrackingMailbox()
    private val tracker = TrackingController(gestures,pinch,SystemClock::elapsedRealtimeNanos,
        { permitted(headPermission) to permitted(handPermission) },
        { snapshot ->
            trackingState.value=snapshot
            handState.value=snapshot.handSamples
            state.update { it.copy(headPose=snapshot.headAvailability,handTracking=snapshot.handAvailability) }
        },
        { poseBus.tryEmit(it) },
        { source,kind,time -> dispatch(source,kind,time) })

    private fun mediaStatus(g: Long,camera: Boolean,s: Availability) = synchronized(lock) {
        if(active.value==g) state.update { if(camera) it.copy(camera=s) else it.copy(microphone=s) }
    }
    private fun mediaIdle(g: Long,camera: Boolean) = synchronized(lock) {
        if(active.value==g) state.update {
            if(camera && it.camera==Availability.AVAILABLE) it.copy(camera=Availability.UNKNOWN)
            else if(!camera && it.microphone==Availability.AVAILABLE) it.copy(microphone=Availability.UNKNOWN) else it
        }
    }

    /** Activate before starting the native owner; media only opens on explicit collection. */
    fun start(): Long = synchronized(lock) {
        check(!closed)
        active.value?.let { return@synchronized it }
        generation++
        state.value=HardwareCapabilities(origin=DataOrigin.DEVICE)
        active.value=generation
        tracker.start()
        mailbox.reset(generation)
        generation
    }

    fun stop() = synchronized(lock) {
        active.value=null
        mailbox.reset(null)
        trackingJob?.cancel(); trackingJob=null
        managed=false
        tracker.stop()
        gate.reset(); pad.disconnect(); pad.reset()
        state.value=HardwareCapabilities(origin=DataOrigin.DEVICE)
    }
    override fun close() = synchronized(lock) {
        if(!closed) { stop(); closed=true; mailbox.signal.close(); scope.cancel() }
    }

    /** Bind a fresh sink to start()'s foreground token. Rebind on each activation, never retag old callbacks. */
    fun nativeTrackingSink(foregroundToken: Long): NativeTrackingSink = synchronized(lock) {
        check(!closed && active.value==foregroundToken && !managed)
        mailbox.sink(foregroundToken)
    }

    /** User-initiated neutral calibration; no calibration without a current usable orientation. */
    fun calibrateNeutral(expected: TrackingGeneration? = null): Boolean = synchronized(lock) {
        tracker.calibrateNeutral(expected)
    }

    fun configureTouchpad(mapping: PadMapping?) = synchronized(lock) {
        if(active.value==null) return@synchronized
        pad.configure(mapping)
        state.update { it.copy(touchpad=if(pad.mappedDevicePresent()) Availability.UNKNOWN else Availability.UNAVAILABLE) }
    }
    /** Legacy-only convenience: uses the SAME injected arbiter. Do not call around D2. */
    @Deprecated("D2 acquires its injected MicrophoneLeaseProvider internally; do not double-acquire")
    fun tryAcquireExternalMicrophone(): Closeable? = synchronized(lock) {
        if(active.value==null || !permitted(android.Manifest.permission.RECORD_AUDIO)) return@synchronized null
        val lease=microphone.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER) ?: return@synchronized null
        Closeable { lease.close() }
    }

    fun diagnostics(): List<PadDiagnostic> = synchronized(lock) { pad.diagnostics() }
    fun cameraFormats(): List<CameraFormat> = if(active.value!=null && permitted(android.Manifest.permission.CAMERA)) {
        runCatching { media.formats() }.getOrDefault(emptyList())
    } else emptyList()
    fun onMotionEvent(e: MotionEvent): Boolean = synchronized(lock) {
        if(active.value==null) return@synchronized false
        val result=pad.event(e)
        if(result!=null) {
            state.update { it.copy(touchpad=Availability.AVAILABLE) }
            dispatch(InputSource.PUCK_TOUCHPAD,result,SystemClock.elapsedRealtimeNanos())
        } else false
    }
    private fun dispatch(source: InputSource,kind: InputKind,time: Long): Boolean {
        val foreground=active.value ?: return false
        val event=InputEvent(source,kind,time)
        return gate.accept(event) && eventBus.tryEmit(ScopedInput(foreground,tracker.snapshot.generation,event))
    }

    /** Attach only the already configured M-owned managed Session.
     * Disabled configuration is not evidence of lack of support: pass false only for known unsupported.
     */
    fun attachManaged(session: Session, headEnabled: Boolean, handEnabled: Boolean,
        headSupported: Boolean? = if(headEnabled) true else null,
        handSupported: Boolean? = if(handEnabled) true else null) = synchronized(lock) {
        val g=active.value ?: return@synchronized
        check(!managed && !mailbox.hasSession() && tracker.snapshot.generation==null)
        require(!headEnabled || headSupported==true)
        require(!handEnabled || handSupported==true)
        managed=true
        mailbox.reset(null)
        tracker.attachManaged(headSupported,handSupported)
        trackingJob=scope.launch {
            supervisorScope {
                if(headEnabled) launch {
                    try {
                        ArDevice.getInstance(session).state.collect { st ->
                            val p=st.devicePose
                            val sample=if(st.trackingState==TrackingState.TRACKING)
                                JointPose(p.translation.x,p.translation.y,p.translation.z,
                                    p.rotation.x,p.rotation.y,p.rotation.z,p.rotation.w).toTrackingSample() else null
                            synchronized(lock) {
                                if(active.value==g && managed) tracker.managedHead(sample,SystemClock.elapsedRealtimeNanos())
                            }
                        }
                    } catch(e:CancellationException){throw e}
                    catch(_:Exception){managedFailure(g,null)}
                }
                if(handEnabled) HandSide.entries.forEach { side -> launch {
                    try {
                        val hand=if(side==HandSide.LEFT) Hand.left(session) else Hand.right(session)
                        hand.state.collect { st ->
                            val joints=if(st.trackingState==TrackingState.TRACKING) st.handJoints.mapValues { (_,p) ->
                                JointPose(p.translation.x,p.translation.y,p.translation.z,p.rotation.x,p.rotation.y,p.rotation.z,p.rotation.w)
                            }.mapKeys { it.key.name } else null
                            val sample=joints?.let { NativeHandSample(true,it["THUMB_TIP"]?.toTrackingSample(),
                                it["INDEX_TIP"]?.toTrackingSample()) }
                            synchronized(lock) {
                                if(active.value==g && managed)
                                    tracker.managedHand(side,sample,SystemClock.elapsedRealtimeNanos(),joints)
                            }
                        }
                    } catch(e:CancellationException){throw e}
                    catch(_:Exception){managedFailure(g,side)}
                } }
            }
        }
    }

    private fun managedFailure(g: Long,side: HandSide?) = synchronized(lock) {
        if(active.value==g && managed) tracker.managedFailure(side)
    }

    /** Permission-result callback and runtime refresh; does not start capture. */
    fun refresh() {
        val g=active.value ?: return
        synchronized(lock) {
            if(active.value!=g) return
            tracker.refresh()
            if(pad.hasMapping() && !pad.mappedDevicePresent()) {
                pad.disconnect(); state.update { it.copy(touchpad=Availability.UNAVAILABLE) }
            }
        }
        val mic=media.microphoneCandidate()
        val cam=media.cameraCandidate()
        synchronized(lock) {
            if(active.value!=g) return
            state.update {
                fun probe(current: Availability, candidate: Availability): Availability =
                    if(candidate==Availability.UNKNOWN && current in listOf(Availability.AVAILABLE,Availability.ERROR)) current else candidate
                it.copy(microphone=probe(it.microphone,mic),camera=probe(it.camera,cam))
            }
        }
    }

    init {
        scope.launch(Dispatchers.Default) {
            for(ignored in mailbox.signal) {
                val batch=mailbox.drain()
                synchronized(lock) {
                    if(batch.token==null || active.value!=batch.token || managed || !mailbox.current(batch)) return@synchronized
                    val current=tracker.snapshot.generation
                    if(current!=null && current!==batch.session?.generation) tracker.onTrackingEnded(current)
                    batch.session?.let(tracker::onTrackingStarted)
                    if(batch.gap) tracker.discontinuity()
                }
                for(frame in batch.frames) synchronized(lock) {
                    if(active.value==batch.token && !managed && mailbox.current(batch)) tracker.onTrackingPacket(frame)
                }
            }
        }
        scope.launch(Dispatchers.Default) {
            while(isActive) {
                synchronized(lock) { if(active.value!=null) tracker.refresh() }
                delay(25)
            }
        }
        scope.launch(Dispatchers.IO) {
            while(isActive) { refresh(); delay(250) }
        }
    }
}
