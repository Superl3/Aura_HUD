package io.github.superl3.aurahud.renderer
import org.junit.Assert.*
import org.junit.Test

class NativeOwnerRetryTest {
    @Test fun recreatedActivityWaitsUntilOldWorkerActuallyReleases() {
        val old=XrSessionOwnership.acquire(XrBackend.NATIVE)!!
        val new=NativeOwnerRetry(500)
        try {
            new.resume()
            assertSame(OwnerAttempt.Retry,new.attempt(0))
            assertSame(OwnerAttempt.Retry,new.attempt(100))
            assertNull(XrSessionOwnership.acquire(XrBackend.MANAGED))
            old.close()
            val lease=(new.attempt(200) as OwnerAttempt.Acquired).lease
            try { assertNull(XrSessionOwnership.acquire(XrBackend.MANAGED)) }
            finally { lease.close() }
            val managed=XrSessionOwnership.acquire(XrBackend.MANAGED)!!
            try { assertNull(XrSessionOwnership.acquire(XrBackend.NATIVE)) }
            finally { managed.close() }
        } finally { old.close() }
    }
    @Test fun pauseAndDestroyCancelRetryAndDoNotAcquireAfterRelease() {
        val old=XrSessionOwnership.acquire(XrBackend.NATIVE)!!
        try {
            val new=NativeOwnerRetry()
            new.resume()
            assertSame(OwnerAttempt.Retry,new.attempt(0))
            new.pause()
            old.close()
            assertSame(OwnerAttempt.Disabled,new.attempt(100))
            new.resume()
            val lease=(new.attempt(200) as OwnerAttempt.Acquired).lease
            lease.close()
            new.pause()
            assertSame(OwnerAttempt.Disabled,new.attempt(300))
        } finally { old.close() }
    }
    @Test fun busyTimeoutAndRuntimeFailureAreTerminalNotInfiniteRetry() {
        val old=XrSessionOwnership.acquire(XrBackend.MANAGED)!!
        try {
            val new=NativeOwnerRetry(500)
            new.resume()
            assertSame(OwnerAttempt.Retry,new.attempt(100))
            assertSame(OwnerAttempt.Retry,new.attempt(599))
            assertSame(OwnerAttempt.TimedOut,new.attempt(600))
            old.close()
            new.resume()
            assertSame(OwnerAttempt.Disabled,new.attempt(700))
            val failed=NativeOwnerRetry()
            failed.resume()
            failed.fail()
            failed.resume()
            assertSame(OwnerAttempt.Disabled,failed.attempt(800))
        } finally { old.close() }
    }
}
