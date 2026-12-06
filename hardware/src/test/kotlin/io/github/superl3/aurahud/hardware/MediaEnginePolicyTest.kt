package io.github.superl3.aurahud.hardware

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaEnginePolicyTest {
    @Test fun defaultConsentDeniesAllMedia() {
        val auth = MediaAuthorization()
        assertFalse(auth.captureAllowed)
        assertFalse(auth.localRecordingAllowed)
        assertNull(auth.imageEpoch)
        assertNull(auth.pcmEpoch)
    }

    @Test fun recordingAndImageConsentAreIndependent() {
        val local = MediaAuthorization(captureAllowed = true, localRecordingAllowed = true)
        val live = local.copy(imageEpoch = 10, pcmEpoch = 11)
        val disconnected = live.copy(imageEpoch = null, pcmEpoch = null)
        assertTrue(disconnected.localRecordingAllowed)
        assertNull(disconnected.imageEpoch)
        assertNull(disconnected.pcmEpoch)
        assertFalse(MediaAuthorization(captureAllowed = true, imageEpoch = 9).localRecordingAllowed)
    }

    @Test fun cameraLeaseSingleOwnerAndStaleCloseCannotReleaseNewOwner() {
        val one = checkNotNull(CameraOwnership.acquire())
        try {
            assertNull(CameraOwnership.acquire())
            one.close()
            val two = checkNotNull(CameraOwnership.acquire())
            try {
                one.close()
                assertNull(CameraOwnership.acquire())
            } finally { two.close() }
        } finally { one.close() }
        checkNotNull(CameraOwnership.acquire()).close()
    }

    @Test fun epochsRejectRevokedAndDelayedMedia() {
        var now = 100L
        val fence = EpochFence { now }
        assertEquals(4L, fence.observe { 4L })
        assertFalse(fence.permits(4, 99))
        assertTrue(fence.permits(4, 100))
        now = 200
        assertNull(fence.observe { null })
        assertFalse(fence.permits(4, 150))
        assertNull(fence.observe { 4L })
        assertEquals(5L, fence.observe { 5L })
        assertFalse(fence.permits(4, 250))
        assertFalse(fence.permits(5, 199))
        assertTrue(fence.permits(5, 200))
        assertNull(fence.observe { 3L })
        assertFalse(fence.permits(5, 250))
    }

    private data class Frame(val seq: Int, val epoch: Long, val time: Long, val data: ByteArray)

    @Test fun fanoutDeliversOwnedCopiesWithoutReplay() = runTest {
        var now = 100L
        var epoch: Long? = 1
        var active = true
        val bus = MediaFanout({ now }, { epoch }, { active }, Frame::time, Frame::epoch,
            { it.copy(data = it.data.copyOf()) }, 50)
        val seed = Frame(0, 1, 100, byteArrayOf(3))
        assertFalse(bus.publish(seed))
        val a = mutableListOf<Frame>()
        val b = mutableListOf<Frame>()
        val first = launch { bus.frames().collect { a += it; it.data[0] = 9 } }
        val second = launch { bus.frames().collect { b += it } }
        try {
            runCurrent()
            assertTrue(a.isEmpty())
            assertTrue(b.isEmpty())
            assertTrue(bus.publish(seed))
            runCurrent()
            assertEquals(1, a.size)
            assertEquals(1, b.size)
            assertEquals(3.toByte(), b[0].data[0])
            assertEquals(3.toByte(), seed.data[0])
            epoch = null
            assertFalse(bus.publish(seed))
            epoch = 2
            assertFalse(bus.publish(seed))
            now = 151
            assertFalse(bus.publish(seed.copy(epoch = 2)))
            active = false
            assertFalse(bus.publish(seed.copy(epoch = 2, time = now)))
        } finally { first.cancelAndJoin(); second.cancelAndJoin() }
    }

    @Test fun slowConsumerCannotBackpressureProducerAndRevokedQueueIsDiscarded() = runTest {
        var epoch: Long? = 1
        val bus = MediaFanout({ 100L }, { epoch }, { true }, Frame::time, Frame::epoch,
            { it.copy(data = it.data.copyOf()) }, 100)
        val received = mutableListOf<Int>()
        val resume = CompletableDeferred<Unit>()
        val slow = launch {
            bus.frames().collect {
                received += it.seq
                if (it.seq == 1) resume.await()
            }
        }
        try {
            runCurrent()
            assertTrue(bus.publish(Frame(1, 1, 100, byteArrayOf(1))))
            runCurrent()
            repeat(1000) { i ->
                assertTrue(bus.publish(Frame(i + 2, 1, 100, byteArrayOf(1))))
            }
            epoch = null
            resume.complete(Unit)
            runCurrent()
            assertEquals(listOf(1), received)
            epoch = 2
            assertTrue(bus.publish(Frame(1002, 2, 100, byteArrayOf(1))))
            runCurrent()
            assertEquals(listOf(1, 1002), received)
        } finally { slow.cancelAndJoin() }
    }

    @Test fun completionTerminatesIdleStream() = runTest {
        val complete = CompletableDeferred<Unit>()
        val subscribed = CompletableDeferred<Unit>()
        val unsubscribed = CompletableDeferred<Unit>()
        val source = flow<Int> {
            subscribed.complete(Unit)
            try { awaitCancellation() } finally { unsubscribed.complete(Unit) }
        }
        val collector = launch { untilMediaCompletion(source, complete).collect() }
        runCurrent()
        assertTrue(subscribed.isCompleted)
        complete.complete(Unit)
        runCurrent()
        assertTrue(unsubscribed.isCompleted)
        assertTrue(collector.isCompleted)
        assertTrue(untilMediaCompletion(flowOf(5), complete).toList().isEmpty())
    }

    @Test fun audioSampleClockUsesHardwareAnchorAndReportsDrift() {
        val timeline = AudioTimeline(16000)
        val start = 10_000_000_000L
        assertEquals(start, timeline.firstSample(0, 320, start + 30_000_000,
            320, start + 20_000_000))
        assertEquals(MediaClockQuality.MONOTONIC, timeline.quality)
        assertEquals(start + 20_020_000, timeline.firstSample(320, 320,
            start + 45_000_000, 640, start + 41_000_000))
        assertEquals(1000L, timeline.maxErrorUs)
        assertEquals(start + 20_000 + 30L * 60 * 1_000_000_000L,
            timeline.firstSample(16000L * 30 * 60, 320,
                start + 30L * 60 * 1_000_000_000L + 20_000_000L, null, null))
    }

    @Test fun estimatedAudioClockSlewsWhenHardwareTimestampArrives() {
        val timeline = AudioTimeline(16000)
        assertEquals(980_000_000, timeline.firstSample(0, 320, 1_000_000_000, null, null))
        assertEquals(MediaClockQuality.AUDIO_ESTIMATED, timeline.quality)
        assertEquals(1_000_020_000L, timeline.firstSample(320, 320,
            1_030_000_000, 640, 1_021_000_000))
        assertEquals(1000L, timeline.maxErrorUs)
    }

    @Test fun sharedTrackOriginAndStrictMonotonicity() {
        val origin = 1_000_000_000L
        assertEquals(20_000L, relativePtsUs(origin + 20_000_000, origin, origin + 50_000_000))
        assertEquals(33_333L, relativePtsUs(origin + 33_333_333, origin, origin + 50_000_000))
        val pts = TrackPts()
        pts.accept(0)
        pts.accept(33_333)
        assertEquals(2L, pts.count)
        assertEquals(0L, pts.first)
        assertEquals(33_333L, pts.last)
        assertThrows(IllegalArgumentException::class.java) { pts.accept(33_333) }
        assertThrows(IllegalArgumentException::class.java) {
            relativePtsUs(origin + 1_000_000_000, origin, origin)
        }
    }

    @Test fun bootTimeMappingAndImageSelectionRespectAspectAndRate() {
        assertEquals(12_000L, elapsedTimestamp(9_000, 10_000, 13_000))
        val candidate = listOf(
            CameraStreamSize(MediaSize(640, 480), 30_000_000),
            CameraStreamSize(MediaSize(640, 360), 30_000_000),
            CameraStreamSize(MediaSize(320, 180), 60_000_000),
            CameraStreamSize(MediaSize(1280, 720), 30_000_000)
        )
        assertEquals(listOf(MediaSize(640, 360), MediaSize(640, 480)),
            chooseImageSizes(candidate, MediaSize(1920, 1080), 30))
        assertEquals(30 to 30, fpsRangeFor(listOf(15 to 30, 30 to 30, 30 to 60), 30))
        assertNull(fpsRangeFor(listOf(30 to 60), 24))
    }
}
