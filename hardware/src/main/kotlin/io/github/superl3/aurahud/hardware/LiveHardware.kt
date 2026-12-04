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

/** M owns lifecycle and session configuration. This class never creates a session. */
class LiveHardware internal constructor(private val context: Context,
    gestures: GestureConfig, pinch: PinchConfig): HardwareProvider, Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = MutableStateFlow<Long?>(null)
    private val lock = Any()
    private var generation = 0L
    private var closed = false
    private var trackingJob: Job? = null
    private var native = false
    private var headExpected = false
    private var handExpected = false
    private var trackingAttachedAt = 0L
    private var managed = false
    private var lastHead = 0L
    private val lastHand = mutableMapOf<HandSide,Long>()
    private val state = MutableStateFlow(HardwareCapabilities(origin=DataOrigin.DEVICE))
    override val capabilities = state.asStateFlow()
    private val poseBus = MutableSharedFlow<HeadPose>(extraBufferCapacity=1,onBufferOverflow=BufferOverflow.DROP_OLDEST)
    private val eventBus = MutableSharedFlow<InputEvent>(extraBufferCapacity=16,onBufferOverflow=BufferOverflow.DROP_OLDEST)
    private val handState = MutableStateFlow<Map<HandSide,HandSample>>(emptyMap())
    val hands = handState.asStateFlow()
    private val headDetector = HeadGestureDetector(gestures)
    private val pinchDetectors = HandSide.entries.associateWith { PinchDetector(pinch) }
    private val gate = InputGate()
    private val pad = TouchpadInput()
    private val headPermission = "android.permission.HEAD_TRACKING"
    private val handPermission = "android.permission.HAND_TRACKING"
    private fun permitted(p: String) = context.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private val media = AndroidMedia(context,active,::permitted,::mediaStatus,::mediaIdle)
    override val audio = media.audio
    override val camera = media.camera
    override val headPose = object: HeadPoseProvider { override fun poses()=poseBus.asSharedFlow() }
    override val input = object: InputProvider { override fun events()=eventBus.asSharedFlow() }

    private fun mediaStatus(g: Long,camera: Boolean,s: Availability) = synchronized(lock) {
        if(active.value==g) state.update { if(camera) it.copy(camera=s) else it.copy(microphone=s) }
    }
    private fun mediaIdle(g: Long,camera: Boolean) = synchronized(lock) {
        if(active.value==g) state.update {
            if(camera && it.camera==Availability.AVAILABLE) it.copy(camera=Availability.UNKNOWN)
            else if(!camera && it.microphone==Availability.AVAILABLE) it.copy(microphone=Availability.UNKNOWN) else it
        }
    }
    /** Call after explicit foreground activation; no capture until a consumer collects. */
    fun start(): Long = synchronized(lock) {
        check(!closed)
        active.value?.let { return@synchronized it }
        generation++
        active.value=generation
        state.value=HardwareCapabilities(origin=DataOrigin.DEVICE)
        generation
    }
    fun stop() = synchronized(lock) {
        active.value=null
        trackingJob?.cancel(); trackingJob=null
        native=false; managed=false; headExpected=false; handExpected=false; trackingAttachedAt=0
        resetTracking()
        gate.reset(); pad.disconnect(); pad.reset()
        state.value=HardwareCapabilities(origin=DataOrigin.DEVICE)
    }
    override fun close() = synchronized(lock) {
        if(!closed) { stop(); closed=true; scope.cancel() }
    }
    private fun resetTracking() {
        lastHead=0; lastHand.clear(); handState.value=emptyMap()
        headDetector.reset(); pinchDetectors.values.forEach { it.reset() }
    }
    fun configureTouchpad(mapping: PadMapping?) = synchronized(lock) {
        pad.configure(mapping)
        state.update { it.copy(touchpad=if(pad.mappedDevicePresent()) Availability.UNKNOWN else Availability.UNAVAILABLE) }
    }
    /** D/M must acquire this lease BEFORE starting SpeechRecognizer and close AFTER stopping it. */
    fun tryAcquireExternalMicrophone(): Closeable? = synchronized(lock) {
        if(active.value==null || !permitted(android.Manifest.permission.RECORD_AUDIO) ||
            !media.audioBusy.compareAndSet(false,true)) return@synchronized null
        val released=java.util.concurrent.atomic.AtomicBoolean()
        Closeable { if(released.compareAndSet(false,true)) media.audioBusy.set(false) }
    }
    fun diagnostics(): List<PadDiagnostic> = synchronized(lock) { pad.diagnostics() }
    fun cameraFormats(): List<CameraFormat> = if(permitted(android.Manifest.permission.CAMERA)) {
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
        val event=InputEvent(source,kind,time)
        return gate.accept(event) && eventBus.tryEmit(event)
    }

    /** Call with the already configured M-owned Session (SPATIAL and/or BOTH). */
    fun attachManaged(session: Session, headEnabled: Boolean, handEnabled: Boolean) = synchronized(lock) {
        val g=active.value ?: return@synchronized
        check(!native && !managed)
        managed=true
        headExpected=headEnabled; handExpected=handEnabled
        trackingAttachedAt=SystemClock.elapsedRealtimeNanos()
        trackingJob=scope.launch {
            supervisorScope {
                if(headEnabled) launch {
                    try {
                        ArDevice.getInstance(session).state.collect { st ->
                            val pose=st.devicePose
                            acceptHead(g,if(st.trackingState==TrackingState.TRACKING)
                                JointPose(pose.translation.x,pose.translation.y,pose.translation.z,
                                    pose.rotation.x,pose.rotation.y,pose.rotation.z,pose.rotation.w) else null)
                        }
                    } catch(e:CancellationException){throw e}
                    catch(_:Exception){trackingFailure(g,null)}
                }
                if(handEnabled) HandSide.entries.forEach { side -> launch {
                    try {
                        val hand=if(side==HandSide.LEFT) Hand.left(session) else Hand.right(session)
                        hand.state.collect { st ->
                            val joints=if(st.trackingState==TrackingState.TRACKING) st.handJoints.mapValues { (_,p) ->
                                JointPose(p.translation.x,p.translation.y,p.translation.z,p.rotation.x,p.rotation.y,p.rotation.z,p.rotation.w)
                            }.mapKeys { it.key.name } else null
                            acceptHand(g,side,joints)
                        }
                    } catch(e:CancellationException){throw e}
                    catch(_:Exception){trackingFailure(g,side)}
                } }
            }
        }
    }
    /** Existing native session owner supplies tracked LOCAL-relative poses, no second XR session. */
    fun attachNative(headSupported: Boolean, handSupported: Boolean): Long? = synchronized(lock) {
        val g=active.value ?: return@synchronized null
        check(!managed && !native)
        native=true
        headExpected=headSupported; handExpected=handSupported
        trackingAttachedAt=SystemClock.elapsedRealtimeNanos()
        state.update { it.copy(headPose=if(headSupported) Availability.UNKNOWN else Availability.UNAVAILABLE,
            handTracking=if(handSupported) Availability.UNKNOWN else Availability.UNAVAILABLE) }
        g
    }
    fun nativeHead(token: Long, pose: JointPose?) = synchronized(lock) {
        if(native && headExpected) acceptHead(token,pose)
    }
    fun nativeHand(token: Long, side: HandSide, joints: Map<String,JointPose>?) = synchronized(lock) {
        if(native && handExpected) acceptHand(token,side,joints)
    }
    private fun acceptHead(g: Long,p: JointPose?) = synchronized(lock) {
        if(active.value!=g) return@synchronized
        val permission=permitted(headPermission)
        val now=SystemClock.elapsedRealtimeNanos()
        val pose=if(permission && p!=null) normalizedPose(p,now) else null
        state.update { it.copy(headPose=if(!permission) Availability.PERMISSION_REQUIRED
            else if(pose==null) Availability.UNAVAILABLE else Availability.AVAILABLE) }
        if(pose==null) { lastHead=0; headDetector.reset() }
        else {
            lastHead=now; poseBus.tryEmit(pose)
            headDetector.sample(pitchDegrees(pose),now)?.let { dispatch(InputSource.HEAD_GESTURE,it,now) }
        }
    }
    private fun acceptHand(g: Long,side: HandSide,joints: Map<String,JointPose>?) = synchronized(lock) {
        if(active.value!=g) return@synchronized
        val permission=permitted(handPermission)
        val now=SystemClock.elapsedRealtimeNanos()
        val valid=if(permission) joints?.filterValues { normalizedPose(it,now)!=null } else null
        val sample=valid?.takeIf { it.isNotEmpty() }?.let { HandSample(it.toMap(),now) }
        if(sample==null) { lastHand.remove(side); handState.update { it-side } }
        else { lastHand[side]=now; handState.update { it+(side to sample) } }
        state.update { it.copy(handTracking=if(!permission) Availability.PERMISSION_REQUIRED
            else if(lastHand.isEmpty()) Availability.UNAVAILABLE else Availability.AVAILABLE) }
        if(pinchDetectors.getValue(side).sample(pinchDistance(sample),now)) dispatch(InputSource.HAND_TRACKING,InputKind.SELECT,now)
    }
    private fun trackingFailure(g: Long,side: HandSide?) = synchronized(lock) {
        if(active.value!=g) return@synchronized
        if(side==null) {
            acceptHead(g,null)
            if(permitted(headPermission)) state.update { it.copy(headPose=Availability.ERROR) }
        } else {
            acceptHand(g,side,null)
            if(permitted(handPermission) && lastHand.isEmpty()) state.update { it.copy(handTracking=Availability.ERROR) }
        }
    }
    /** M may call after permission result; polling also detects revocation and stale tracking. */
    fun refresh() {
        val g=active.value ?: return
        val mic=media.microphoneCandidate()
        val cam=media.cameraCandidate()
        synchronized(lock) {
            if(active.value!=g) return
            val now=SystemClock.elapsedRealtimeNanos()
            val hp=permitted(headPermission); val hand=permitted(handPermission)
            if(!hp || (headExpected && now-(if(lastHead!=0L) lastHead else trackingAttachedAt)>MAX_SAMPLE_GAP && state.value.headPose in setOf(Availability.UNKNOWN,Availability.AVAILABLE))) {
                lastHead=0; headDetector.reset()
                state.update { it.copy(headPose=if(!hp) Availability.PERMISSION_REQUIRED else Availability.UNAVAILABLE) }
            }
            for(side in HandSide.entries) if(!hand || lastHand[side]?.let { now-it>MAX_SAMPLE_GAP }==true) {
                lastHand.remove(side); handState.update { it-side }; pinchDetectors.getValue(side).reset()
            }
            if(!hand || (lastHand.isEmpty() && (state.value.handTracking==Availability.AVAILABLE || (handExpected && now-trackingAttachedAt>MAX_SAMPLE_GAP && state.value.handTracking==Availability.UNKNOWN))))
                state.update { it.copy(handTracking=if(!hand) Availability.PERMISSION_REQUIRED else Availability.UNAVAILABLE) }
            if(pad.hasMapping() && !pad.mappedDevicePresent()) {
                pad.disconnect(); state.update { it.copy(touchpad=Availability.UNAVAILABLE) }
            }
            state.update {
                fun probe(current: Availability, candidate: Availability): Availability =
                    if(candidate==Availability.UNKNOWN && current in listOf(Availability.AVAILABLE,Availability.ERROR)) current else candidate
                it.copy(microphone=probe(it.microphone,mic),camera=probe(it.camera,cam))
            }
        }
    }
    init {
        scope.launch(Dispatchers.IO) {
            while(isActive) { refresh(); delay(250) }
        }
    }
}
