package io.github.superl3.aurahud.hardware

import org.junit.Assert.*
import org.junit.Test

class RecoveryTailRegressionTest {
    @Test fun actualS7AudioEndIsSampleEndNotLastPts() {
        // Measured from the exact Puck synthetic file (microseconds).
        assertTrue(unknownSpanTailMatches(1313L, 2705438L, 2480688L, 2593063L, true))
        assertTrue(2705438L - 2593063L > 100_000L)
    }

    @Test fun extendedTailRequiresCorroborationAndActualEos() {
        assertFalse(unknownSpanTailMatches(0, 2_700_000, null, 2_585_000, true))
        assertFalse(unknownSpanTailMatches(0, 2_700_000, 2_565_000, 2_585_000, true))
        assertFalse(unknownSpanTailMatches(0, 2_700_000, 2_470_000, 2_585_000, false))
        assertFalse(unknownSpanTailMatches(0, 3_000_000, 2_400_000, 2_700_000, true))
    }

    @Test fun rejectsInvalidBoundsAndNonmonotonicTail() {
        assertFalse(unknownSpanTailMatches(-1, 200_000, 1, 190_000, true))
        assertFalse(unknownSpanTailMatches(0, 200_000, 195_000, 190_000, true))
        assertFalse(unknownSpanTailMatches(0, 200_000, 190_000, 201_000, true))
        assertFalse(unknownSpanTailMatches(0, 0, null, 0, true))
        assertFalse(unknownSpanTailMatches(0, 200_000, 100_000, 180_000, false))
        assertTrue(unknownSpanTailMatches(0, 200_000, 100_000, 180_000, true))
    }

    @Test fun declaredTerminalSampleIsIndependentOfExtractorEos() {
        val source = java.io.File("src/androidTest/assets/r3-03-synthetic.mp4")
        assertTrue(source.isFile)
        val good = checkNotNull(declaredMp4Tails(source))
        assertEquals(75, good.getValue("video/avc").count)
        assertEquals(23, good.getValue("audio/mp4a-latm").count)
        val video = good.getValue("video/avc")
        assertTrue(video.matches(0, 2_733_900, 135))
        // R4-01: extractor short read can produce the same EOS sentinel.
        assertTrue(unknownSpanTailMatches(0, 2_770_600, null, 2_697_177, true))
        assertFalse(video.matches(0, 2_697_177, 135))
        assertFalse(video.matches(0, 2_733_900, 134))
        val bad = java.io.File.createTempFile("r4-tail", ".mp4")
        try {
            val bytes = source.readBytes()
            val table = java.nio.ByteBuffer.wrap(bytes)
            assertEquals(135, table.getInt(2375))
            table.putInt(2375, bytes.size)
            bad.writeBytes(bytes)
            assertEquals(Mp4Structure.COMPLETE, mp4Structure(bad))
            assertNull(declaredMp4Tails(bad))
        } finally { bad.delete() }
    }

    @Test fun completedSlowRecoveryMakesProgressWithoutDeletingOrReleasingEarly() {
        val dir = java.nio.file.Files.createTempDirectory("r4-slow-recovery").toFile()
        try {
            val now = System.currentTimeMillis()
            val bytes = checkNotNull(javaClass.getResourceAsStream("/r2/av.mp4")).use { it.readBytes() }
            val part = java.io.File(dir, ".aurahud-slow.mp4.partial")
            part.writeBytes(bytes)
            assertTrue(part.setLastModified(now - 48L * 60 * 60 * 1000))
            val calls = java.util.concurrent.atomic.AtomicInteger()
            val result = recoverPartials(dir, now) {
                calls.incrementAndGet()
                Thread.sleep(2100)
                true
            }
            assertEquals(1, result.recovered)
            assertTrue(result.scanLimited)
            assertFalse(result.timedOut)
            assertFalse(part.exists())
            assertArrayEquals(bytes, java.io.File(dir, "aurahud-slow.mp4.recovered").readBytes())
            assertEquals(0, recoverPartials(dir, now) { calls.incrementAndGet(); true }.recovered)
            assertEquals(1, calls.get())
        } finally { dir.deleteRecursively() }
    }

    @Test fun lateCompletedInspectionClassifiesWhileStillHoldingGate() {
        val dir = java.nio.file.Files.createTempDirectory("r4-late-recovery").toFile()
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val closed = java.util.concurrent.CountDownLatch(1)
        try {
            val now = System.currentTimeMillis()
            val bytes = checkNotNull(javaClass.getResourceAsStream("/r2/av.mp4")).use { it.readBytes() }
            val part = java.io.File(dir, ".aurahud-late.mp4.partial")
            part.writeBytes(bytes)
            assertTrue(part.setLastModified(now - 48L * 60 * 60 * 1000))
            val owned = checkNotNull(CameraOwnership.acquire())
            val result = recoverWithDeadline(AutoCloseable { owned.close(); closed.countDown() }, 100) { cancelled ->
                recoverPartials(dir, now, cancelled) {
                    entered.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    assertNull(CameraOwnership.acquire())
                    true
                }
            }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(result.timedOut)
            assertNull(CameraOwnership.acquire())
            assertTrue(part.exists())
            release.countDown()
            assertTrue(closed.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(part.exists())
            assertArrayEquals(bytes, java.io.File(dir, "aurahud-late.mp4.recovered").readBytes())
            checkNotNull(CameraOwnership.acquire()).close()
        } finally {
            release.countDown()
            closed.await(5, java.util.concurrent.TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }
}
