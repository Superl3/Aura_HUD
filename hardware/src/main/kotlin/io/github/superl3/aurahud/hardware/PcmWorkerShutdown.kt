package io.github.superl3.aurahud.hardware

import kotlinx.coroutines.*

/** Join must prove the read loop returned before AudioRecord.close. On timeout,
 * install exactly one completion continuation. Late cleanup never releases the
 * arbiter lease: this capture already reported uncertain ownership. */
internal suspend fun stopPcmWorker(
    worker: Job?, timeoutMs: Long = 2000L,
    close: () -> Boolean,
    quarantine: () -> Unit,
    scheduleLate: (() -> Unit) -> Unit,
    lateResult: (Boolean) -> Unit
): Boolean {
    worker?.cancel()
    val joined = worker == null || withTimeoutOrNull(timeoutMs) { worker.join(); true } == true
    if (joined) {
        val confirmed = runCatching(close).getOrDefault(false)
        if (!confirmed) quarantine()
        return confirmed
    }
    quarantine()
    checkNotNull(worker).invokeOnCompletion {
        scheduleLate { lateResult(runCatching(close).getOrDefault(false)) }
    }
    return false
}


/** Actual shared PCM read loop. Only the worker calls AudioRecord.read; all
 * output (local ingress and external fanout) is guarded again after a late read. */
internal suspend fun pumpPcm(
    allowed: () -> Boolean, epoch: () -> Long?, localRecording: Boolean,
    read: (Long?) -> CapturedPcm?, lastReadNanos: () -> Long,
    now: () -> Long = System::nanoTime,
    onChunk: (CapturedPcm, Long?) -> Unit
) {
    while (currentCoroutineContext().isActive && allowed()) {
        val before = epoch()
        if (!localRecording && before == null) break
        val chunk = read(before)
        if (chunk != null) {
            if (!currentCoroutineContext().isActive || !allowed()) break
            onChunk(chunk, before)
        } else {
            if (now() - lastReadNanos() > 3_000_000_000L)
                throw MediaFailure(MediaEnd.AUDIO_ERROR)
            delay(2)
        }
    }
}
