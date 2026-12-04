package io.github.superl3.aurahud.renderer

/** Main-thread policy uses real process lease and injected monotonic time. */
internal sealed interface OwnerAttempt {
    data class Acquired(val lease: XrSessionOwnership.Lease) : OwnerAttempt
    data object Retry : OwnerAttempt
    data object TimedOut : OwnerAttempt
    data object Disabled : OwnerAttempt
}
internal class NativeOwnerRetry(private val maxWaitMs: Long=5_000) {
    init { require(maxWaitMs>0) }
    private var deadline: Long?=null
    private var foreground=false
    private var terminal=false
    fun resume() { if (!terminal) foreground=true }
    fun pause() { foreground=false; deadline=null }
    fun fail() { terminal=true; pause() }
    fun attempt(now: Long): OwnerAttempt {
        if (!foreground || terminal) return OwnerAttempt.Disabled
        val limit=deadline
        if (limit!=null && now>=limit) {
            fail()
            return OwnerAttempt.TimedOut
        }
        val lease=XrSessionOwnership.acquire(XrBackend.NATIVE)
        if (lease!=null) {
            deadline=null
            return OwnerAttempt.Acquired(lease)
        }
        if (limit==null) deadline=now+maxWaitMs
        return OwnerAttempt.Retry
    }
}
