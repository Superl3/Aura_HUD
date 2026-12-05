package io.github.superl3.aurahud.hardware

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException

internal enum class RecordingFinishMode { CLOSED_INPUTS, PREFIX_ONLY }

/** OPEN -> WRITING -> OPEN; finishing is a one-way seal. Never infer muxer
 * writer ownership from producer closure or from the coroutine's thread ID.
 * A concurrent writer is rejected; cleanup cannot race an outstanding write. */
internal class RecordingWriterFence {
    private enum class State { OPEN, WRITING, FINALIZING, SEALED, CLEANING }
    private val state = AtomicReference(State.OPEN)
    fun <T> write(block: () -> T): T {
        check(state.compareAndSet(State.OPEN, State.WRITING)) { "RECORDING_WRITER_BUSY_OR_SEALED" }
        try { return block() }
        finally { check(state.compareAndSet(State.WRITING, State.OPEN)) }
    }
    suspend fun <T> finish(block: suspend () -> T): T {
        if (!state.compareAndSet(State.OPEN, State.FINALIZING))
            throw MediaFailure(MediaEnd.CLEANUP_UNCONFIRMED)
        try { return block() }
        finally { check(state.compareAndSet(State.FINALIZING, State.SEALED)) }
    }
    fun cleanup(block: () -> Boolean): Boolean {
        val prior = state.get()
        if (prior != State.OPEN && prior != State.SEALED) return false
        if (!state.compareAndSet(prior, State.CLEANING)) return false
        try { return block() }
        finally { check(state.compareAndSet(State.CLEANING, State.SEALED)) }
    }
}

internal data class CaptureFinalization(val completedFile: File?, val issue: MediaEnd?)

/** Called by runCapture after the only codec/muxer writer has left its capture loop.
 * Tests use this exact boundary and real files; Android diagnostic uses Mp4Capture.
 * The mic worker only enqueues PCM, camera only writes to the codec input surface.
 * No producer close acknowledgement is required to stop our own muxer. */
internal suspend fun finishCaptureRecording(
    cameraConfirmed: Boolean, micConfirmed: Boolean,
    flushPcm: suspend () -> MediaEnd?,
    finish: suspend (RecordingFinishMode) -> CaptureFinalization
): CaptureFinalization {
    val mode = if (cameraConfirmed && micConfirmed) RecordingFinishMode.CLOSED_INPUTS
        else RecordingFinishMode.PREFIX_ONLY
    val flushIssue = if (mode == RecordingFinishMode.CLOSED_INPUTS) {
        try { flushPcm() }
        catch (e: CancellationException) { throw e }
        catch (e: MediaFailure) { e.reason }
        catch (_: Exception) { MediaEnd.ENCODER_ERROR }
    } else null
    return try {
        val result = finish(mode)
        result.copy(issue = flushIssue ?: result.issue)
    } catch (e: CancellationException) { throw e }
    catch (e: MediaFailure) { CaptureFinalization(null, e.reason) }
    catch (_: IOException) { CaptureFinalization(null, MediaEnd.STORAGE_ERROR) }
    catch (_: Exception) { CaptureFinalization(null, MediaEnd.ENCODER_ERROR) }
}


internal fun MediaEnd.isGracefulCaptureStop() = this in setOf(
    MediaEnd.USER_STOP, MediaEnd.CANCELLED, MediaEnd.DURATION_LIMIT,
    MediaEnd.LOW_STORAGE, MediaEnd.THERMAL_LIMIT, MediaEnd.AUTHORIZATION_REVOKED,
    MediaEnd.PERMISSION_REQUIRED, MediaEnd.POLICY_STOP
)

internal data class CaptureTermination(val phase: MediaPhase, val end: MediaEnd, val captureIssue: MediaEnd?)

/** Recording success and release success are independent. A verified prefix is
 * not erased when cleanup fails; the end reason still says cleanup unconfirmed,
 * and the original capture or policy cause remains available. */
internal fun captureTermination(original: MediaEnd, finalizationIssue: MediaEnd?,
    completedFile: File?, captureStarted: Boolean, recording: Boolean,
    cameraConfirmed: Boolean, micConfirmed: Boolean, codecConfirmed: Boolean): CaptureTermination {
    val cleanupConfirmed = cameraConfirmed && micConfirmed && codecConfirmed
    val end = when {
        !cleanupConfirmed -> MediaEnd.CLEANUP_UNCONFIRMED
        original.isGracefulCaptureStop() && finalizationIssue != null -> finalizationIssue
        else -> original
    }
    val successful = end.isGracefulCaptureStop() && captureStarted && (!recording || completedFile != null)
    return CaptureTermination(if (successful) MediaPhase.FINISHED else MediaPhase.FAILED, end,
        original.takeUnless { it.isGracefulCaptureStop() && it == end })
}
