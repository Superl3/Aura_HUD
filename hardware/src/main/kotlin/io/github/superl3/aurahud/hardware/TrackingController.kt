package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.sqrt

/** Nullable current tracking; unlike legacy poses(), explicitly represents loss. */
data class TrackingSnapshot(
    val generation: TrackingGeneration? = null,
    val headPose: HeadPose? = null,
    val headOrientationUsable: Boolean = false,
    val pinchHands: Set<HandSide> = emptySet(),
    val headAvailability: Availability = Availability.UNKNOWN,
    val handAvailability: Availability = Availability.UNKNOWN,
    val handSamples: Map<HandSide, HandSample> = emptyMap(),
    val headCalibrated: Boolean = false,
    val headGesturePhase: HeadGesturePhase = HeadGesturePhase.OFF,
    val leftPinchPhase: PinchPhase = PinchPhase.OFF,
    val rightPinchPhase: PinchPhase = PinchPhase.OFF,
    val naturalGesture: NaturalGestureSnapshot? = null,
    val wristGesture: WristGestureSnapshot? = null
)

/** Serialized by LiveHardware; synthetic JVM tests exercise the exact same sink. */
internal class TrackingController(
    gestures: GestureConfig, private val pinch: PinchConfig,
    private val clock: () -> Long,
    private val permissions: () -> Pair<Boolean, Boolean>,
    private val publish: (TrackingSnapshot) -> Unit,
    private val pose: (HeadPose) -> Unit,
    private val input: (InputSource, InputKind, Long) -> Unit
) : NativeTrackingSink {
    private val retired = Collections.newSetFromMap(WeakHashMap<TrackingGeneration, Boolean>())
    private var active = false
    private var session: NativeTrackingSession? = null
    private var managed = false
    private var headSupported: Boolean? = null
    private var handSupported: Boolean? = null
    private var headSeen = false
    private var handSeen = false
    private var headError = false
    private val handErrors = mutableSetOf<HandSide>()
    private var headPose: HeadPose? = null
    private var pitchAt: Long? = null
    private var currentPitch: Float? = null
    private var lastNative: Long? = null
    private var managedHeadAt: Long? = null
    private val managedHandAt = mutableMapOf<HandSide, Long>()
    private val handAt = mutableMapOf<HandSide, Long>()
    private val handSamples = mutableMapOf<HandSide, HandSample>()
    private val headDetector = HeadGestureDetector(gestures)
    private val pinchDetectors = HandSide.entries.associateWith { PinchDetector(pinch) }
    private val natural = if (pinch.enabled && pinch.naturalInteraction) NaturalGestureDetector(pinch) else null
    private val wrist = if (natural != null && pinch.wristInvocation) WristGestureDetector() else null
    private var pendingHeadAction: InputKind? = null
    private var headGranted = false
    private var handGranted = false
    private var headPermissionAt = Long.MIN_VALUE
    private var handPermissionAt = Long.MIN_VALUE
    var snapshot = TrackingSnapshot()
        private set

    fun start() {
        stop()
        active = true
        updatePermissions()
        emit()
    }

    fun stop() {
        session?.generation?.let { retired.add(it) }
        session = null
        managed = false
        active = false
        resetAttachment()
        headSupported = null
        handSupported = null
        emit()
    }

    private fun resetAttachment() {
        lastNative = null
        managedHeadAt = null
        managedHandAt.clear()
        headSeen = false
        handSeen = false
        headError = false
        handErrors.clear()
        clearHead()
        clearHands()
        headDetector.clearCalibration()
    }

    private fun clearHead() {
        natural?.reset()
        wrist?.reset()
        pendingHeadAction = null
        pitchAt = null
        headPose = null
        currentPitch = null
        headDetector.reset()
    }

    private fun clearHand(side: HandSide) {
        natural?.loss(side)
        wrist?.loss(side)
        handAt.remove(side)
        handSamples.remove(side)
        pinchDetectors.getValue(side).reset()
    }
    private fun clearHands() {
        HandSide.entries.forEach(::clearHand)
        natural?.reset()
        wrist?.reset()
    }

    private fun updatePermissions() {
        val (hp, hand) = permissions()
        if (hp != headGranted) {
            headPermissionAt = clock()
            clearHead()
            headSeen = false
            headError = false
            headDetector.clearCalibration()
        }
        if (hand != handGranted) {
            handPermissionAt = clock()
            clearHands()
            handSeen = false
            handErrors.clear()
        }
        headGranted = hp
        handGranted = hand
    }

    private fun expire(now: Long) {
        if (pitchAt?.let { now - it > MAX_SAMPLE_GAP } == true) clearHead()
        for (side in HandSide.entries) {
            if (handAt[side]?.let { now - it > MAX_SAMPLE_GAP } == true) clearHand(side)
        }
    }

    private fun availability(supported: Boolean?, granted: Boolean, seen: Boolean,
        usable: Boolean, error: Boolean): Availability = when {
        !active || supported == null -> Availability.UNKNOWN
        !supported -> Availability.UNAVAILABLE
        !granted -> Availability.PERMISSION_REQUIRED
        error -> Availability.ERROR
        usable -> Availability.AVAILABLE
        seen -> Availability.UNAVAILABLE
        else -> Availability.UNKNOWN
    }

    private fun emit() {
        snapshot = TrackingSnapshot(session?.generation, headPose, currentPitch != null,
            handAt.keys.toSet(),
            availability(headSupported, headGranted, headSeen, headPose != null, headError),
            availability(handSupported, handGranted, handSeen, handAt.isNotEmpty(),
                handAt.isEmpty() && handErrors.isNotEmpty()), handSamples.toMap(), headDetector.calibrated,
            headDetector.phase(currentPitch != null),
            natural?.legacyPhase(HandSide.LEFT) ?: pinchDetectors.getValue(HandSide.LEFT).phase(HandSide.LEFT in handAt),
            natural?.legacyPhase(HandSide.RIGHT) ?: pinchDetectors.getValue(HandSide.RIGHT).phase(HandSide.RIGHT in handAt),
            natural?.snapshot(),wrist?.snapshot())
        publish(snapshot)
    }

    fun refresh() {
        if (!active) return
        updatePermissions()
        expire(clock())
        natural?.expireReceipt(clock())
        wrist?.expireReceipt(clock())
        emit()
    }

    /** Explicit neutral calibration, never silently calibrate on an elevated head after loss. */
    fun calibrateNeutral(expected: TrackingGeneration? = null): Boolean {
        refresh()
        if (!active || (expected != null && session?.generation !== expected)) return false
        val value = currentPitch ?: return false
        headDetector.calibrate(value)
        // Do not inherit a pinch that started before this calibration.
        pinchDetectors.values.forEach(PinchDetector::reset)
        natural?.reset()
        wrist?.reset()
        emit()
        return true
    }

    override fun onTrackingStarted(session: NativeTrackingSession) {
        if (session.generation in retired || this.session?.generation === session.generation) return
        if (!active || managed) {
            retired.add(session.generation)
            return
        }
        this.session?.generation?.let { retired.add(it) }
        resetAttachment()
        this.session = session
        headSupported = session.headSupported
        handSupported = session.handSupported
        updatePermissions()
        emit()
    }

    override fun onTrackingEnded(generation: TrackingGeneration) {
        retired.add(generation)
        if (session?.generation !== generation) return
        session = null
        clearHead()
        headDetector.clearCalibration()
        clearHands()
        headSeen = true
        handSeen = true
        headError = false
        handErrors.clear()
        updatePermissions()
        emit()
    }

    fun discontinuity() {
        clearHead()
        clearHands()
        headSeen = true
        handSeen = true
        emit()
    }

    override fun onTrackingFrame(frame: NativeTrackingFrame) =
        onTrackingPacket(TrackingPacket(frame))

    /** Only the paired packet from the generation-bound mailbox reaches this path. */
    fun onTrackingPacket(packet: TrackingPacket) {
        val frame=packet.frame
        if (!active || managed || session?.generation !== frame.generation) return
        val t = frame.receivedElapsedRealtimeNanos
        if (lastNative?.let { t <= it } == true) return
        val now = clock()
        updatePermissions()
        expire(now)
        if (t > now) { discontinuity(); return }
        lastNative = t
        if (now - t > MAX_SAMPLE_GAP) { discontinuity(); return }
        pendingHeadAction=null
        acceptHead(frame.head, t)
        acceptHand(HandSide.LEFT, frame.leftHand, t)
        acceptHand(HandSide.RIGHT, frame.rightHand, t)
        // Natural mode uses a single frame for both hands and the head. No
        // asynchronous Managed sample or legacy two-tip fallback is accepted.
        var headAction=pendingHeadAction
        val gesture = natural?.let { detector ->
            fun geometry(side: HandSide, sample: NativeHandSample?): GestureGeometry? {
                if (handAt[side]!=t || sample==null || headPose?.monotonicNanos!=t) return null
                val joints=if(side==HandSide.LEFT) packet.leftJoints else packet.rightJoints
                if(joints.isEmpty()) return null
                return NaturalHandGeometry.measure(headPose ?: return null,side,sample,joints)
            }
            val left=geometry(HandSide.LEFT,frame.leftHand)
            val right=geometry(HandSide.RIGHT,frame.rightHand)
            val phase=headDetector.phase(currentPitch!=null)
            if (headAction==InputKind.TOGGLE || phase==HeadGesturePhase.LOOK_UP) {
                wrist?.reset()
                detector.reset()
                null
            } else {
                // A wrist look often includes a downward head tilt. Suppress
                // nod BACK during a wrist hold/latch; never suppress look-up.
                if (detector.snapshot().owner==null) wrist?.sample(t,left?.wrist,right?.wrist)
                else wrist?.reset()
                if (wrist?.occupies()==true) {
                    headAction=null
                    headDetector.cancelNod()
                    detector.reset()
                    null
                } else if (headAction!=null || phase==HeadGesturePhase.NOD_DOWN ||
                    phase==HeadGesturePhase.NOD_RETURN) {
                    detector.reset()
                    null
                } else detector.sample(t,left,right)
            }
        }
        // Publish first, then issue the exact matching semantic event.
        emit()
        headAction?.let { input(InputSource.HEAD_GESTURE,it,t) }
        gesture?.let { input(InputSource.HAND_TRACKING,it.kind,it.monotonicNanos) }
    }

    fun attachManaged(headSupport: Boolean?, handSupport: Boolean?) {
        check(active && session == null && !managed)
        resetAttachment()
        managed = true
        headSupported = headSupport
        handSupported = handSupport
        refresh()
    }

    fun managedHead(sample: NativePoseSample?, time: Long) {
        if (!active || !managed || managedHeadAt?.let { time <= it } == true) return
        managedHeadAt = time
        updatePermissions()
        expire(clock())
        acceptHead(sample, time)
        emit()
    }

    fun managedHand(side: HandSide, sample: NativeHandSample?, time: Long, joints: Map<String, JointPose>? = null) {
        if (!active || !managed || managedHandAt[side]?.let { time <= it } == true) return
        managedHandAt[side] = time
        updatePermissions()
        expire(clock())
        acceptHand(side, sample, time, joints)
        emit()
    }

    fun managedFailure(side: HandSide?) {
        if (!active || !managed) return
        updatePermissions()
        if (side == null) {
            clearHead()
            if (headSupported == true && headGranted) headError = true
        } else {
            clearHand(side)
            if (handSupported == true && handGranted) handErrors.add(side)
        }
        emit()
    }

    private fun acceptHead(sample: NativePoseSample?, t: Long) {
        if (headSupported != true || !headGranted || t < headPermissionAt) return
        headSeen = true
        headError = false
        val orientation = sample?.takeIf { it.usableOrientation }
        if (orientation == null) { clearHead(); return }
        val n = sqrt(orientation.qx*orientation.qx + orientation.qy*orientation.qy +
            orientation.qz*orientation.qz + orientation.qw*orientation.qw)
        val qx = orientation.qx/n; val qy = orientation.qy/n
        val qz = orientation.qz/n; val qw = orientation.qw/n
        if (pitchAt?.let { t - it > MAX_SAMPLE_GAP } == true) headDetector.reset()
        currentPitch = pitchDegrees(qx,qy,qz,qw)
        pitchAt = t
        headPose = if (orientation.usablePose) HeadPose(orientation.x, orientation.y, orientation.z,
            qx,qy,qz,qw,t,DataOrigin.DEVICE) else null
        headPose?.let(pose)
        headDetector.sample(currentPitch, t)?.let {
            if (natural==null || managed) input(InputSource.HEAD_GESTURE,it,t)
            else pendingHeadAction=it
        }
    }

    private fun acceptHand(side: HandSide, sample: NativeHandSample?, t: Long, joints: Map<String, JointPose>? = null) {
        if (handSupported != true || !handGranted || t < handPermissionAt) return
        handSeen = true
        handErrors.remove(side)
        if (sample?.usablePinch != true) { clearHand(side); return }
        val a = sample.thumbTip!!
        val b = sample.indexTip!!
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        val distance = sqrt(dx*dx + dy*dy + dz*dz)
        if (!distance.isFinite()) { clearHand(side); return }
        if (handAt[side]?.let { t - it > MAX_SAMPLE_GAP } == true) pinchDetectors.getValue(side).reset()
        handAt[side] = t
        // Only complete normalized poses enter the legacy joint map.
        val complete = if (joints != null) joints.mapNotNull { (name,p) ->
            normalizedPose(p,t)?.let { name to JointPose(it.x,it.y,it.z,it.qx,it.qy,it.qz,it.qw) }
        }.toMap() else mapOf("THUMB_TIP" to a, "INDEX_TIP" to b).mapNotNull { (name,p) ->
            if (!p.usablePose) null else normalizedPose(JointPose(p.x,p.y,p.z,p.qx,p.qy,p.qz,p.qw),t)
                ?.let { name to JointPose(it.x,it.y,it.z,it.qx,it.qy,it.qz,it.qw) }
        }.toMap()
        if (complete.isEmpty()) handSamples.remove(side)
        else handSamples[side] = HandSample(complete,t)
        if (natural == null && pinchDetectors.getValue(side).sample(distance,t))
            input(InputSource.HAND_TRACKING, if (side == HandSide.LEFT) pinch.leftAction else pinch.rightAction, t)
    }
}

internal fun JointPose.toTrackingSample() = NativePoseSample(x,y,z,qx,qy,qz,qw,
    positionValid=true, orientationValid=true, positionTracked=true, orientationTracked=true)
