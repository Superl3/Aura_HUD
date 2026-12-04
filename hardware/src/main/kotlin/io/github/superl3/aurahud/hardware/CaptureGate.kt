package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** A failed device release is not proof of teardown. Keep the lease fail-closed. */
internal class CaptureCleanup {
    private val safe = AtomicBoolean(true)
    fun unconfirmed() { safe.set(false) }
    fun confirmed() = safe.get()
}

/** Each collection requires foreground generation and permission. No auto-resume after pause. */
internal fun <T> gatedCapture(
    active: StateFlow<Long?>, busy: AtomicBoolean,
    permitted: () -> Boolean,
    status: (Long, Availability) -> Unit,
    idle: (Long) -> Unit,
    source: (Long) -> Flow<T>
): Flow<T> = leasedCapture(active, {
    if (busy.compareAndSet(false, true)) AutoCloseable { busy.set(false) } else null
}, permitted, status, idle) { generation, _ -> source(generation) }

internal fun <T> pcmCapture(
    active: StateFlow<Long?>, microphone: MicrophoneLeaseProvider,
    permitted: () -> Boolean, status: (Long, Availability) -> Unit,
    idle: (Long) -> Unit, source: (Long, CaptureCleanup) -> Flow<T>
): Flow<T> = leasedCapture(active, { microphone.tryAcquire(MicrophoneUse.PCM) },
    permitted,status,idle,source)

internal fun <T> leasedCapture(
    active: StateFlow<Long?>, acquire: () -> AutoCloseable?,
    permitted: () -> Boolean, status: (Long, Availability) -> Unit,
    idle: (Long) -> Unit, source: (Long, CaptureCleanup) -> Flow<T>
): Flow<T> = channelFlow {
    val generation = active.value ?: return@channelFlow
    if (!permitted()) {
        status(generation, Availability.PERMISSION_REQUIRED)
        return@channelFlow
    }
    val lease = acquire() ?: return@channelFlow
    val cleanup = CaptureCleanup()
    try {
        if (active.value != generation) return@channelFlow
        if (!permitted()) {
            status(generation, Availability.PERMISSION_REQUIRED)
            return@channelFlow
        }
        val producer = launch {
            try {
                if (active.value != generation) return@launch
                if (!permitted()) {
                    status(generation, Availability.PERMISSION_REQUIRED)
                    return@launch
                }
                source(generation,cleanup).collect { frame ->
                    if (active.value != generation || !permitted()) {
                        if (active.value == generation) status(generation, Availability.PERMISSION_REQUIRED)
                        throw CancellationException("Capture gate closed")
                    }
                    send(frame)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: SecurityException) { status(generation, Availability.PERMISSION_REQUIRED) }
            catch (_: Exception) { status(generation, Availability.ERROR) }
        }
        val lifecycle = launch {
            active.first { it != generation }
            producer.cancel()
        }
        val permission = launch {
            while (isActive) {
                if (!permitted()) {
                    status(generation, Availability.PERMISSION_REQUIRED)
                    producer.cancel()
                    break
                }
                delay(100)
            }
        }
        try { producer.join() }
        finally {
            // Downstream cancellation also cancels this channelFlow body. Keep the
            // lease until the producer (including flowOn/callback cleanup) has
            // actually released its device; cancellable joins can return too soon.
            withContext(NonCancellable) {
                producer.cancelAndJoin()
                lifecycle.cancelAndJoin()
                permission.cancelAndJoin()
            }
        }
    } finally {
        try {
            if (cleanup.confirmed()) idle(generation) else status(generation, Availability.ERROR)
        } finally {
            if (cleanup.confirmed()) lease.close()
        }
    }
}.buffer(0)
