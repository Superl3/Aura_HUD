package io.github.superl3.aurahud.renderer

/** Process-wide opt-in lease. M must acquire MANAGED before Session.create and
 * retain it until the managed Activity/session is actually destroyed.
 * Native retains its lease until the worker returns after native cleanup. */
enum class XrBackend { NATIVE, MANAGED }
object XrSessionOwnership {
    private var current: Lease? = null
    class Lease internal constructor(val backend: XrBackend) : AutoCloseable {
        override fun close() = XrSessionOwnership.release(this)
        fun isCurrent(): Boolean = XrSessionOwnership.isCurrent(this)
    }
    @Synchronized fun acquire(backend: XrBackend): Lease? {
        if (current != null) return null
        return Lease(backend).also { current = it }
    }
    @Synchronized private fun release(lease: Lease) {
        if (current === lease) current = null
    }
    @Synchronized private fun isCurrent(lease: Lease) = current === lease
}
