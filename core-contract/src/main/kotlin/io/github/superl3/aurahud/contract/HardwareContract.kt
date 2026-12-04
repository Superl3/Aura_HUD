package io.github.superl3.aurahud.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class Availability { UNKNOWN, AVAILABLE, UNAVAILABLE, PERMISSION_REQUIRED, ERROR }

/** Availability is a runtime observation, not the repository's evidence classification. */
data class HardwareCapabilities(
    val headPose: Availability = Availability.UNKNOWN,
    val touchpad: Availability = Availability.UNKNOWN,
    val handTracking: Availability = Availability.UNKNOWN,
    val microphone: Availability = Availability.UNKNOWN,
    val camera: Availability = Availability.UNKNOWN,
    val origin: DataOrigin
)

/** Right-handed coordinates, meters, orientation quaternion x/y/z/w; local elapsed-realtime nanoseconds.
 * Legacy valid-pose stream only. Loss is explicit in NativeTrackingSink or the capability stream. */
data class HeadPose(
    val x: Float, val y: Float, val z: Float,
    val qx: Float, val qy: Float, val qz: Float, val qw: Float,
    val monotonicNanos: Long,
    val origin: DataOrigin
)

interface HeadPoseProvider { fun poses(): Flow<HeadPose> }
interface InputProvider { fun events(): Flow<InputEvent> }

/** PCM signed 16-bit little-endian, interleaved. Ownership transfers to consumer. */
data class AudioFrame(
    val pcm: ByteArray, val sampleRateHz: Int, val channels: Int,
    val monotonicNanos: Long, val origin: DataOrigin
)
/** Cold PCM source. Live B must acquire the composition's microphone lease internally and retain it through cleanup. */
interface AudioSource { fun frames(): Flow<AudioFrame> }

/** RGBA8888, tightly packed, owned copy. Do not persist or log pixel bytes. */
data class CameraFrame(
    val rgba: ByteArray, val width: Int, val height: Int,
    val monotonicNanos: Long, val origin: DataOrigin
)
interface CameraSource { fun frames(): Flow<CameraFrame> }

interface HardwareProvider {
    val capabilities: StateFlow<HardwareCapabilities>
    val headPose: HeadPoseProvider
    val input: InputProvider
    val audio: AudioSource
    val camera: CameraSource
}
