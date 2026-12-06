package io.github.superl3.aurahud.hardware

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class R2MediaRegressionTest {
    private fun pcm(sequence: Long, stamp: Long, epoch: Long = 1) =
        MediaPcm(1, epoch, sequence, stamp, 16000, 1, ByteArray(640))

    @Test fun pcmSixtyMsConsumerStallDoesNotLoseFramesAndRevokeDiscardsBacklog() = runTest {
        var epoch: Long? = 1
        var now = 1_000_000_000L
        val bus = MediaFanout({ now }, { epoch }, { true }, MediaPcm::monotonicNanos,
            MediaPcm::authorizationEpoch, { it.copy(pcm = it.pcm.copyOf()) }, 250_000_000, 12)
        val received = mutableListOf<Long>()
        val collector = launch {
            bus.frames().collect {
                received += it.sequence
                if (it.sequence == 1L || it.sequence == 6L) delay(60)
            }
        }
        try {
            runCurrent()
            for (seq in 1L..5L) {
                assertTrue(bus.publish(pcm(seq, now)))
                advanceTimeBy(20)
                now += 20_000_000
                runCurrent()
            }
            assertEquals((1L..5L).toList(), received)
            assertTrue(bus.publish(pcm(6, now)))
            runCurrent()
            assertTrue(bus.publish(pcm(7, now)))
            epoch = null
            advanceTimeBy(60)
            runCurrent()
            assertEquals((1L..6L).toList(), received)
            epoch = 2
            assertTrue(bus.publish(pcm(8, now, 2)))
            runCurrent()
            assertEquals(8L, received.last())
        } finally { collector.cancelAndJoin() }
    }

    @Test fun gapCounterIsScopedToEpochAndCountsMissingFrames() {
        val gaps = PcmSequenceGaps()
        assertEquals(0L, gaps.accept(pcm(1, 10)))
        assertEquals(0L, gaps.accept(pcm(2, 20)))
        assertEquals(1L, gaps.accept(pcm(4, 40)))
        assertEquals(0L, gaps.accept(pcm(10, 50, 2)))
    }

    @Test fun encoderIngressSurvives500msStallAndRejectsOverflowWithoutOverwriting() {
        val q = RecordingPcmQueue()
        repeat(RecordingPcmQueue.CAPACITY) { n -> assertTrue(q.offer(CapturedPcm(byteArrayOf(n.toByte()), n.toLong(), 320))) }
        assertFalse(q.offer(CapturedPcm(byteArrayOf(100), RecordingPcmQueue.CAPACITY.toLong(), 320)))
        repeat(RecordingPcmQueue.CAPACITY) { n -> assertEquals(n.toLong(), q.poll()!!.nanos) }
        assertNull(q.poll())
    }

    @Test fun hardwareClockTracks100PpmForThirtyMinutesWithoutStaleOrBackwardPts() {
        val timeline = AudioTimeline(16000)
        val origin = 1_000_000_000L
        var previous = -1L
        repeat(90_000) { frame ->
            val position = frame.toLong() * 320
            val measured = origin + frame * 20_002_000L
            val receipt = measured + 22_000_000L
            val pts = timeline.firstSample(position, 320, receipt, position + 320, measured + 20_000_000L)
            assertTrue(pts > previous)
            assertTrue(kotlin.math.abs(pts - measured) <= 30_000)
            assertTrue(receipt - timeline.acquisitionNanos in 0..250_000_000L)
            previous = pts
        }
        assertEquals(0L, timeline.discontinuities)
        assertTrue((timeline.maxErrorUs ?: Long.MAX_VALUE) < 30)
    }

    @Test fun delayedReadOrTimestampResetDoesNotRelabelOldAudioAsFresh() {
        val clock = AudioTimeline(16000)
        clock.firstSample(0, 320, 1_020_000_000, 320, 1_020_000_000)
        val delayedReceipt = 1_540_000_000L
        clock.firstSample(320, 320, delayedReceipt, 640, 1_040_000_000)
        assertTrue(delayedReceipt - clock.acquisitionNanos > 250_000_000)
        clock.firstSample(640, 320, 1_560_000_000, 1, 1_550_000_000)
        assertTrue(clock.discontinuities > 0)
    }

    @Test fun recordingDurationAndByteBoundaryNeverWrapOrTruncateSilently() {
        val request = MediaCaptureRequest(recordingFile = File("unused.mp4"), maxDurationMillis = 4 * 60 * 60 * 1000L)
        assertEquals(30 * 60 * 1000L, request.effectiveDurationMillis)
        assertTrue(RecordingBudget.allows(RecordingBudget.MAX_SAMPLE_BYTES - 1, 1))
        assertFalse(RecordingBudget.allows(RecordingBudget.MAX_SAMPLE_BYTES - 1, 2))
        assertFalse(RecordingBudget.allows(Long.MAX_VALUE, 1))
    }

    private fun fixture(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/r2/$name")).use { it.readBytes() }

    @Test fun realMp4StructureAndRenameCollisionPreserveTheOriginalBytes() {
        val dir = Files.createTempDirectory("r2-recording").toFile()
        try {
            val part = File(dir, ".aurahud-a.mp4.partial")
            val original = fixture("av.mp4")
            part.writeBytes(original)
            assertEquals(Mp4Structure.COMPLETE, mp4Structure(part))
            val target = File(dir, "record.mp4").apply { writeText("occupied") }
            assertThrows(java.io.IOException::class.java) { commitRecording(part, target) }
            assertArrayEquals(original, part.readBytes())
            assertEquals("occupied", target.readText())
            target.delete()
            commitRecording(part, target)
            assertFalse(part.exists())
            assertArrayEquals(original, target.readBytes())
        } finally { dir.deleteRecursively() }
    }

    @Test fun orphanRecoveryIsAgeBoundedIdempotentAndPreservesUnknownOrValidData() {
        val dir = Files.createTempDirectory("r2-recovery").toFile()
        try {
            val now = System.currentTimeMillis()
            val old = now - 48L * 60 * 60 * 1000
            val valid = fixture("av.mp4")
            val good = File(dir, ".aurahud-good.mp4.partial").apply { writeBytes(valid); assertTrue(setLastModified(old)) }
            val bad = File(dir, ".aurahud-bad.mp4.partial").apply { writeBytes(valid.copyOf(64)); assertTrue(setLastModified(old)) }
            val young = File(dir, ".aurahud-active.mp4.partial").apply { writeBytes(byteArrayOf(1)); assertTrue(setLastModified(now)) }
            val unreadable = File(dir, ".aurahud-unknown.mp4.partial").apply { writeBytes(valid); assertTrue(setLastModified(old)) }
            val finished = File(dir, "keep.mp4").apply { writeBytes(valid); assertTrue(setLastModified(old)) }
            // Real BMFF scan and real moves/deletes. Android extractor result injected only
            // at the platform boundary; actual extractor/decoder verification is S7.
            val result = recoverPartials(dir, now) { it.name == good.name }
            assertEquals(RecoveryResult(1, 0, 2), result)
            assertArrayEquals(valid, File(dir, "aurahud-good.mp4.recovered").readBytes())
            assertFalse(bad.exists())
            assertArrayEquals(valid.copyOf(64), File(dir, "aurahud-bad.mp4.retained").readBytes())
            assertTrue(young.exists())
            assertFalse(unreadable.exists())
            assertArrayEquals(valid, File(dir, "aurahud-unknown.mp4.retained").readBytes())
            assertArrayEquals(valid, finished.readBytes())
            assertEquals(RecoveryResult(), recoverPartials(dir, now) { false })
        } finally { dir.deleteRecursively() }
    }

    @Test fun partialReadsCannotCrossConsentEpoch() {
        val fence = PcmChunkEpoch()
        fence.append(0, null)
        fence.append(100, 1)
        assertNull(fence.value)
        fence.reset()
        fence.append(0, 1)
        fence.append(100, 1)
        assertEquals(1L, fence.value)
        fence.append(200, 2)
        assertNull(fence.value)
    }

    @Test fun approvedMicSourceFallsBackOnBuilderFailureNotSecurityOrUncertainRelease() {
        val attempts = mutableListOf<Int>()
        val selected = openApprovedMicSource(listOf(7, 1), { true },
            build = { source ->
                attempts += source
                if (source == 7) throw IllegalArgumentException("unsupported source")
                source
            }, prepare = { true }, release = { true })
        assertEquals(1, selected)
        assertEquals(listOf(7, 1), attempts)
        attempts.clear()
        assertThrows(SecurityException::class.java) {
            openApprovedMicSource(listOf(7, 1), { true }, build = { source ->
                attempts += source
                throw SecurityException("permission")
            }, prepare = { _: Int -> true }, release = { true })
        }
        assertEquals(listOf(7), attempts)
        attempts.clear()
        val cleanup = assertThrows(MediaFailure::class.java) {
            openApprovedMicSource(listOf(7, 1), { true }, build = { source ->
                attempts += source
                source
            }, prepare = { false }, release = { false })
        }
        assertEquals(MediaEnd.CLEANUP_UNCONFIRMED, cleanup.reason)
        assertEquals(listOf(7), attempts)
    }

    @Test fun cameraStartupPreservesRealFailureRatherThanReportingRevoke() {
        assertEquals(MediaEnd.CAMERA_ERROR, cameraStartupRejection(MediaEnd.CAMERA_ERROR, true, false))
        assertEquals(MediaEnd.CAMERA_BUSY, cameraStartupRejection(MediaEnd.CAMERA_BUSY, false, true))
        assertEquals(MediaEnd.AUTHORIZATION_REVOKED, cameraStartupRejection(null, false, false))
        assertNull(cameraStartupRejection(null, true, false))
    }

    @Test fun productionFinalizeBoundarySalvagesActualMp4AfterDrainFault() = runTest {
        val dir = Files.createTempDirectory("r2-finalize").toFile()
        try {
            val bytes = fixture("av.mp4")
            val part = File(dir, ".aurahud-prefix.mp4.partial").apply { writeBytes(bytes) }
            val target = File(dir, "record.mp4")
            var stopped = false
            val issue = finalizeRecordingPrefix(part, target,
                drain = { throw MediaFailure(MediaEnd.ENCODER_ERROR) },
                stop = { stopped = true },
                validate = { stopped && mp4Structure(it) == Mp4Structure.COMPLETE })
            assertEquals(MediaEnd.ENCODER_ERROR, issue)
            assertTrue(stopped)
            assertFalse(part.exists())
            assertArrayEquals(bytes, target.readBytes())
        } finally { dir.deleteRecursively() }
    }

    @Test fun finalizeStopOrValidationFailureRetainsPartialAndNeverPublishes() = runTest {
        val dir = Files.createTempDirectory("r2-failed-finalize").toFile()
        try {
            val bytes = fixture("av.mp4")
            val part = File(dir, ".aurahud-prefix.mp4.partial").apply { writeBytes(bytes) }
            val target = File(dir, "record.mp4")
            val stopError = runCatching {
                finalizeRecordingPrefix(part, target, { null }, { throw IllegalStateException("stop") }, { true })
            }.exceptionOrNull()
            assertTrue(stopError is IllegalStateException)
            assertFalse(target.exists())
            assertArrayEquals(bytes, part.readBytes())
            val validation = runCatching {
                finalizeRecordingPrefix(part, target, { null }, {}, { false })
            }.exceptionOrNull() as MediaFailure
            assertEquals(MediaEnd.STORAGE_ERROR, validation.reason)
            assertFalse(target.exists())
            assertArrayEquals(bytes, part.readBytes())
        } finally { dir.deleteRecursively() }
    }

    @Test fun cameraProgressExecutorIsBoundedAndIndependentOfCallerStall() {
        val worker = CameraProgressWorker()
        val entered = java.util.concurrent.CountDownLatch(1)
        val unblock = java.util.concurrent.CountDownLatch(1)
        val ran = java.util.concurrent.CountDownLatch(1)
        try {
            worker.execute {
                entered.countDown()
                unblock.await(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            worker.execute { ran.countDown() }
            repeat(100) { worker.execute {} }
            assertEquals(69L, worker.dropped.get()) // 32 queue slots, 101 queued attempts
            unblock.countDown()
            assertTrue(ran.await(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally { unblock.countDown(); assertTrue(worker.closeAndConfirm()) }
    }
}
