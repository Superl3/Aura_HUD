package io.github.superl3.aurahud.renderer

/** Main-confined, one running request and one replaceable pending request.
 * Identity, not page equality, fences hide, replacement and worker generation.
 * Completion is accepted only for the latest submitted request. */
internal class LatestRaster<T> {
    class Work<T>(val token: Long, val page: T)
    data class Completion<T>(val publish: Boolean, val next: Work<T>?)
    private var running: Work<T>? = null
    private var pending: Work<T>? = null
    private var latest: Work<T>? = null

    fun offer(token: Long, page: T): Work<T>? {
        val work = Work(token, page)
        latest = work
        if (running != null) {
            pending = work
            return null
        }
        running = work
        return work
    }

    fun invalidate() {
        latest = null
        pending = null
        // Keep the running slot until the actual worker completes.
    }

    fun complete(work: Work<T>): Completion<T> {
        if (running !== work) return Completion(false, null)
        val publish = latest === work
        running = pending
        pending = null
        if (publish) latest = null
        return Completion(publish, running)
    }
}
