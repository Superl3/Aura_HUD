package io.github.superl3.aurahud.renderer

/** Main-confined. One running request plus one replaceable pending request.
 * Completion advances the visible page even during an endless update stream,
 * but cannot cross hide, preview replacement, pause or native owner boundaries. */
internal class LatestRaster<T> {
    class Work<T>(val token: Long, val page: T, internal val epoch: Long)
    data class Completion<T>(val publish: Boolean, val next: Work<T>?)
    private var running: Work<T>? = null
    private var pending: Work<T>? = null
    private var epoch = 0L
    private var owner = 0L

    fun offer(token: Long, page: T): Work<T>? {
        if (owner != token) {
            invalidate()
            owner = token
        }
        val work = Work(token, page, epoch)
        if (running != null) {
            pending = work
            return null
        }
        running = work
        return work
    }

    fun invalidate() {
        ++epoch
        owner = 0
        pending = null
        // Keep the running slot until the actual worker completes.
    }

    fun complete(work: Work<T>): Completion<T> {
        if (running !== work) return Completion(false, null)
        val publish = owner == work.token && epoch == work.epoch
        running = pending
        pending = null
        return Completion(publish, running)
    }
}
