package io.github.superl3.aurahud.hardware

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class R3MediaRegressionTest {
    private fun fixture() = checkNotNull(javaClass.getResourceAsStream("/r2/av.mp4")).use { it.readBytes() }

    @Test fun cameraAndMicUnconfirmedBothExecuteProductionPrefixFinalizeWithoutEosOrPcmFlush() = runTest {
        for ((camera, mic) in listOf(false to true, true to false, false to false)) {
            val dir = Files.createTempDirectory("r3-prefix").toFile()
            try {
                val bytes = fixture()
                val part = File(dir, ".aurahud-prefix.mp4.partial").apply { writeBytes(bytes) }
                val target = File(dir, "exact-capture.mp4")
                val fence = RecordingWriterFence()
                var stopped = false
                val result = finishCaptureRecording(camera, mic, flushPcm = {
                    error("Unconfirmed producer must not flush PCM")
                }, finish = { mode ->
                    assertEquals(RecordingFinishMode.PREFIX_ONLY, mode)
                    fence.finish {
                        val issue = finalizeRecordingPrefix(part, target,
                            drain = { throw MediaFailure(MediaEnd.ENCODER_ERROR) },
                            stop = { stopped = true },
                            validate = { stopped && mp4Structure(it) == Mp4Structure.COMPLETE })
                        CaptureFinalization(target, issue)
                    }
                })
                assertEquals(target, result.completedFile)
                assertEquals(MediaEnd.ENCODER_ERROR, result.issue)
                val terminal = captureTermination(MediaEnd.CAMERA_ERROR, result.issue,
                    result.completedFile, true, true, camera, mic, camera)
                assertEquals(MediaPhase.FAILED, terminal.phase)
                assertEquals(MediaEnd.CLEANUP_UNCONFIRMED, terminal.end)
                assertEquals(MediaEnd.CAMERA_ERROR, terminal.captureIssue)
                assertTrue(stopped)
                assertFalse(part.exists())
                assertArrayEquals(bytes, target.readBytes())
                assertThrows(IllegalStateException::class.java) { fence.write { error("must not execute") } }
            } finally { dir.deleteRecursively() }
        }
    }

    @Test fun busyWriterCannotFinalizeOrReleaseAndFailedValidationRetainsPrivateBytes() = runTest {
        val dir = Files.createTempDirectory("r3-writer").toFile()
        val fence = RecordingWriterFence()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writing = CoroutineScope(Dispatchers.IO).launch {
            fence.write { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val busy = finishCaptureRecording(false, true, { error("no flush") }) {
                fence.finish { error("cannot acquire busy writer") }
            }
            assertEquals(MediaEnd.CLEANUP_UNCONFIRMED, busy.issue)
            assertNull(busy.completedFile)
            assertFalse(fence.cleanup { error("cannot release busy writer") })
            release.countDown()
            writing.join()
            val bytes = fixture()
            val part = File(dir, ".aurahud-prefix.mp4.partial").apply { writeBytes(bytes) }
            val target = File(dir, "record.mp4")
            val failed = finishCaptureRecording(true, false, { error("no flush") }) {
                fence.finish {
                    val issue = finalizeRecordingPrefix(part, target, { null }, {}, { false })
                    CaptureFinalization(target, issue)
                }
            }
            assertEquals(MediaEnd.STORAGE_ERROR, failed.issue)
            assertNull(failed.completedFile)
            assertArrayEquals(bytes, part.readBytes())
            assertFalse(target.exists())
            assertThrows(IllegalStateException::class.java) { fence.write { Unit } }
        } finally { release.countDown(); writing.cancelAndJoin(); dir.deleteRecursively() }
    }

    @Test fun scheduledPcmWorkerContinuesForTwoSecondEncoderStallThenDrainsInOrder() = runTest {
        val queue = RecordingPcmQueue()
        var overflow = 0
        val received = mutableListOf<Long>()
        // Exercise the actual production PCM pump with a timed synthetic read
        // boundary. Virtual time controls 20ms samples and the encoder stall.
        var next = 0
        var delivered = 0
        var lastRead = 0L
        val producer = launch {
            pumpPcm(allowed = { delivered < 125 }, epoch = { 1L }, localRecording = true,
                read = {
                    if (testScheduler.currentTime < next * 20L) null
                    else {
                        lastRead = testScheduler.currentTime * 1_000_000L
                        val n = next++
                        CapturedPcm(ByteArray(640), n.toLong(), 320, authorizationEpoch = 1)
                    }
                }, lastReadNanos = { lastRead },
                now = { testScheduler.currentTime * 1_000_000L }) { chunk, _ ->
                if (!queue.offer(chunk)) overflow++
                delivered++
            }
        }
        val consumer = launch {
            delay(2000)
            repeat(150) {
                while (true) received += (queue.poll() ?: break).nanos
                delay(5)
            }
        }
        advanceUntilIdle()
        producer.join(); consumer.join()
        assertEquals(0, overflow)
        assertEquals((0L..124L).toList(), received)
    }

    @Test fun largeForwardClockStepReanchorsAfterFiveAdvancingSamplesAndNeverOnRepeatedStamp() {
        val clock = AudioTimeline(16000)
        val origin = 1_000_000_000L
        var last = clock.firstSample(0, 320, origin + 22_000_000L, 320, origin + 20_000_000L)
        val jump = 400_000_000L
        repeat(4) { n ->
            val frame = n + 1L
            val start = origin + frame * 20_000_000L + jump
            val pts = clock.firstSample(frame * 320, 320, start + 22_000_000L, (frame + 1) * 320, start + 20_000_000L)
            assertTrue(pts > last); last = pts
            assertTrue(clock.recoveryPending)
            assertEquals(0L, clock.reanchors)
            assertTrue(start + 22_000_000L - clock.acquisitionNanos > 250_000_000L)
        }
        val start = origin + 5 * 20_000_000L + jump
        val pts = clock.firstSample(5 * 320L, 320, start + 22_000_000L, 6 * 320L, start + 20_000_000L)
        assertTrue(pts > last)
        assertFalse(clock.recoveryPending)
        assertEquals(1L, clock.reanchors)
        assertEquals(1L, clock.discontinuities)
        assertTrue(start + 22_000_000L - clock.acquisitionNanos in 0..250_000_000L)
        val fence = EpochFence { start + 1 }
        assertEquals(9L, fence.observe { 9L })
        assertFalse(fence.permits(9, clock.acquisitionNanos)) // new approval is after the acquired sample

        val repeated = AudioTimeline(16000)
        repeated.firstSample(0, 320, origin + 22_000_000L, 320, origin + 20_000_000L)
        repeat(10) { n ->
            repeated.firstSample((n+1L)*320, 320, origin+460_000_000L+n*20_000_000L,
                640, origin+440_000_000L)
        }
        assertTrue(repeated.recoveryPending)
        assertEquals(0L, repeated.reanchors)
    }

    @Test fun backlogAndBackwardsHardwareCounterCannotReanchorOldSamplesAsFresh() {
        val clock = AudioTimeline(16000)
        val origin = 1_000_000_000L
        clock.firstSample(0, 320, origin + 22_000_000L, 320, origin + 20_000_000L)
        repeat(10) { n ->
            val frame = n + 1L
            val start = origin + frame * 20_000_000L + 400_000_000L
            val backlog = 3200L
            clock.firstSample(frame*320,320,start+222_000_000L,(frame+1)*320+backlog,start+220_000_000L)
        }
        assertTrue(clock.recoveryPending)
        assertEquals(0L, clock.reanchors)
        clock.firstSample(11*320L,320,origin+700_000_000L,1,origin+699_000_000L)
        assertTrue(clock.recoveryPending)
        assertEquals(0L, clock.reanchors)
    }

    @Test fun lateRealWorkerReturnClosesExactlyOnceButLeaseRemainsPoisoned() = runBlocking {
        val arbiter = io.github.superl3.aurahud.contract.MicrophoneArbiter()
        val lease = checkNotNull(arbiter.tryAcquire(io.github.superl3.aurahud.contract.MicrophoneUse.PCM))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val closed = CompletableDeferred<Boolean>()
        val closeCount = AtomicInteger()
        val quarantine = AtomicInteger()
        val emitted = AtomicInteger()
        val worker = CoroutineScope(Dispatchers.IO).launch {
            pumpPcm(allowed = { true }, epoch = { 1L }, localRecording = true,
                read = {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    returned.countDown()
                    CapturedPcm(ByteArray(640), System.nanoTime(), 320, authorizationEpoch = 1)
                }, lastReadNanos = System::nanoTime) { _, _ -> emitted.incrementAndGet() }
        }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val confirmed = stopPcmWorker(worker, timeoutMs = 50,
                close = { assertEquals(0L, returned.count); closeCount.incrementAndGet(); true },
                quarantine = { quarantine.incrementAndGet() },
                scheduleLate = { action -> action() },
                lateResult = { closed.complete(it) })
            assertFalse(confirmed)
            assertEquals(0, closeCount.get())
            assertEquals(1, quarantine.get())
            assertNull(arbiter.tryAcquire(io.github.superl3.aurahud.contract.MicrophoneUse.SPEECH_RECOGNIZER))
            release.countDown()
            assertTrue(withTimeout(2000) { closed.await() })
            worker.join()
            assertEquals(1, closeCount.get())
            assertEquals(0, emitted.get())
            assertNull(arbiter.tryAcquire(io.github.superl3.aurahud.contract.MicrophoneUse.PCM))
        } finally { release.countDown(); worker.cancelAndJoin(); lease.close() }
    }

    @Test fun orphanScanTimeoutKeepsGateUntilActualWorkerReturn() {
        val gate = checkNotNull(CameraOwnership.acquire())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val exited = CountDownLatch(1)
        try {
            val result = recoverWithDeadline(gate, 100) { cancelled ->
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                check(cancelled())
                exited.countDown()
                RecoveryResult()
            }
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            assertTrue(result.timedOut)
            assertNull(CameraOwnership.acquire())
            release.countDown()
            assertTrue(exited.await(2, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + 2_000_000_000L
            var next: AutoCloseable? = null
            while (next == null && System.nanoTime() < deadline) {
                next = CameraOwnership.acquire()
                if (next == null) Thread.sleep(5)
            }
            assertNotNull(next)
            next?.close()
        } finally { release.countDown() }
    }

    @Test fun retainedOrphansNeverDeletedOrRepeatedlyConsumeInspectionBudget() {
        val dir = Files.createTempDirectory("r3-orphans").toFile()
        try {
            val now = System.currentTimeMillis()
            val old = now - 48 * 60 * 60 * 1000L
            val bytes = fixture()
            repeat(12) { n ->
                File(dir, ".aurahud-$n.mp4.partial").apply {
                    writeBytes(if (n == 11) bytes else bytes.copyOf(64))
                    check(setLastModified(old))
                }
            }
            val first = recoverPartials(dir, now) { true }
            assertTrue(first.scanLimited)
            assertEquals(8, first.recovered + first.retained)
            assertEquals(0, first.removed)
            val second = recoverPartials(dir, now) { true }
            assertEquals(4, second.recovered + second.retained)
            assertEquals(0, second.removed)
            assertEquals(1, first.recovered + second.recovered)
            assertEquals(11, first.retained + second.retained)
            assertEquals(12, dir.listFiles()!!.size)
            assertArrayEquals(bytes, File(dir, "aurahud-11.mp4.recovered").readBytes())
            assertArrayEquals(bytes.copyOf(64), File(dir, "aurahud-0.mp4.retained").readBytes())
            assertEquals(RecoveryResult(), recoverPartials(dir, now) { error("already classified") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun firstStopReasonIsPreservedForPolicyAndUserRaces() {
        val policy = MediaStopReason()
        policy.request(MediaEnd.POLICY_STOP)
        policy.request(MediaEnd.USER_STOP)
        assertEquals(MediaEnd.POLICY_STOP, policy.value)
        val user = MediaStopReason()
        user.request(MediaEnd.USER_STOP)
        user.request(MediaEnd.AUTHORIZATION_REVOKED)
        assertEquals(MediaEnd.USER_STOP, user.value)
        assertThrows(IllegalArgumentException::class.java) { user.request(MediaEnd.CAMERA_ERROR) }
    }

    @Test fun independentIoProducerFillsActualIngressWhileEncoderWorkerIsBlocked() = runBlocking {
        val q = RecordingPcmQueue()
        val encoderEntered = CountDownLatch(1)
        val produced = CountDownLatch(1)
        val failureCount = AtomicInteger()
        val received = mutableListOf<Long>()
        val encoder = launch(Dispatchers.IO) {
            encoderEntered.countDown()
            check(produced.await(10, TimeUnit.SECONDS))
            while (true) received += (q.poll() ?: break).nanos
        }
        val producer = launch(Dispatchers.IO) {
            var n = 0
            var accepted = 0
            val start = System.nanoTime()
            var lastRead = start
            pumpPcm(allowed = { accepted < 100 }, epoch = { 1L }, localRecording = true,
                read = {
                    if (System.nanoTime() - start < n * 20_000_000L) null
                    else {
                        lastRead = System.nanoTime()
                        CapturedPcm(ByteArray(640), (n++).toLong(), 320, authorizationEpoch = 1)
                    }
                }, lastReadNanos = { lastRead }) { chunk, _ ->
                if (!q.offer(chunk)) failureCount.incrementAndGet()
                accepted++
            }
            produced.countDown()
        }
        try {
            assertTrue(encoderEntered.await(2, TimeUnit.SECONDS))
            withTimeout(10_000) { producer.join(); encoder.join() }
            assertEquals(0, failureCount.get())
            assertEquals((0L..99L).toList(), received)
        } finally { produced.countDown(); producer.cancelAndJoin(); encoder.cancelAndJoin() }
    }

    @Test fun policyReasonSurvivesFinalizeFailureAndUnconfirmedRelease() {
        val stopped = captureTermination(MediaEnd.POLICY_STOP, null, File("saved.mp4"),
            true, true, true, true, true)
        assertEquals(MediaEnd.POLICY_STOP, stopped.end)
        assertEquals(MediaPhase.FINISHED, stopped.phase)
        val failed = captureTermination(MediaEnd.PERMISSION_REQUIRED, MediaEnd.STORAGE_ERROR, null,
            true, true, true, true, true)
        assertEquals(MediaEnd.STORAGE_ERROR, failed.end)
        assertEquals(MediaEnd.PERMISSION_REQUIRED, failed.captureIssue)
        val unconfirmed = captureTermination(MediaEnd.POLICY_STOP, null, File("saved.mp4"),
            true, true, true, false, true)
        assertEquals(MediaEnd.CLEANUP_UNCONFIRMED, unconfirmed.end)
        assertEquals(MediaEnd.POLICY_STOP, unconfirmed.captureIssue)
    }
}
