package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.channels.Channel

/** Worker ingress never waits on permission queries, media, or the consumer dispatcher.
 * Queue overflow drops the old run of frames and marks a discontinuity.
 * Each foreground attachment uses its own token; known ended identities cannot be restarted.
 */
internal class NativeTrackingMailbox(private val capacity: Int = 64) {
    init { require(capacity > 0) }
    data class Batch(val revision: Long, val token: Long?, val session: NativeTrackingSession?,
        val frames: List<NativeTrackingFrame>, val gap: Boolean)

    val signal = Channel<Unit>(Channel.CONFLATED)
    private val retired = Collections.newSetFromMap(WeakHashMap<TrackingGeneration, Boolean>())
    private val queue = ArrayDeque<NativeTrackingFrame>()
    private var token: Long? = null
    private var session: NativeTrackingSession? = null
    private var revision = 0L
    private var gap = false

    @Synchronized fun reset(next: Long?) {
        session?.generation?.let { retired.add(it) }
        token = next
        session = null
        queue.clear()
        gap = false
        revision++
        signal.trySend(Unit)
    }

    @Synchronized fun hasSession() = session != null

    fun sink(foregroundToken: Long): NativeTrackingSink = object : NativeTrackingSink {
        override fun onTrackingStarted(session: NativeTrackingSession) = started(foregroundToken,session)
        override fun onTrackingFrame(frame: NativeTrackingFrame) = this@NativeTrackingMailbox.frame(foregroundToken,frame)
        override fun onTrackingEnded(generation: TrackingGeneration) = ended(foregroundToken,generation)
    }

    @Synchronized private fun started(t: Long, next: NativeTrackingSession) {
        if (token != t || next.generation in retired || session?.generation === next.generation) return
        session?.generation?.let { retired.add(it) }
        session = next
        queue.clear()
        gap = false
        revision++
        signal.trySend(Unit)
    }

    @Synchronized private fun frame(t: Long, value: NativeTrackingFrame) {
        if (token != t || session?.generation !== value.generation) return
        if (queue.size >= capacity) {
            queue.clear()
            gap = true
            revision++
        }
        queue.addLast(value)
        signal.trySend(Unit)
    }

    @Synchronized private fun ended(t: Long, generation: TrackingGeneration) {
        if (token != t) return
        retired.add(generation)
        if (session?.generation !== generation) return
        session = null
        queue.clear()
        gap = false
        revision++
        signal.trySend(Unit)
    }

    @Synchronized fun drain(): Batch {
        val result = Batch(revision,token,session,queue.toList(),gap)
        queue.clear()
        gap = false
        return result
    }

    @Synchronized fun current(batch: Batch) = batch.revision == revision && batch.token == token
}
