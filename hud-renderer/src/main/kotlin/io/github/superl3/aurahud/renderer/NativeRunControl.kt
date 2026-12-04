package io.github.superl3.aurahud.renderer

import java.util.concurrent.atomic.AtomicReference

/** Per-worker identity, independent of foreground epochs. Cancellation permanently
 * disables that worker even if the same Activity resumes before it returns. */
internal class NativeRunControl {
    private val current=AtomicReference<Run?>(null)
    class Run internal constructor(val token: Long)
    fun begin(token: Long): Run {
        require(token!=0L)
        val run=Run(token)
        check(current.compareAndSet(null,run))
        return run
    }
    fun invalidate(run: Run) { current.compareAndSet(run,null) }
    fun current(run: Run): Boolean=current.get()===run
}

/** Native ABI terminal result: actual XR ownership not confirmed destroyed. */
internal const val NATIVE_TEARDOWN_UNCONFIRMED=4
