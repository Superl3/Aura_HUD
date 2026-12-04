package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.Availability
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Each collection requires foreground generation and permission. No auto-resume after pause. */
internal fun <T> gatedCapture(
    active: StateFlow<Long?>, busy: AtomicBoolean,
    permitted: () -> Boolean,
    status: (Long, Availability) -> Unit,
    idle: (Long) -> Unit,
    source: (Long) -> Flow<T>
): Flow<T> = channelFlow {
    val generation = active.value ?: return@channelFlow
    if (!permitted()) {
        status(generation, Availability.PERMISSION_REQUIRED)
        return@channelFlow
    }
    if (!busy.compareAndSet(false, true)) return@channelFlow
    try {
        val producer = launch {
            try {
                source(generation).collect { frame ->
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
        try { idle(generation) } finally { busy.set(false) }
    }
}.buffer(0)
