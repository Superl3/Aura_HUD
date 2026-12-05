package io.github.superl3.aurahud.hardware

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/** Only bounded top-level ISO BMFF boxes; no private payload is logged or read by recovery. */
internal enum class Mp4Structure { COMPLETE, INCOMPLETE, UNKNOWN }
internal fun mp4Structure(file: File): Mp4Structure = try {
    RandomAccessFile(file, "r").use { input ->
        var moov = false
        var mdat = false
        var boxes = 0
        val length = input.length()
        while (input.filePointer < length && boxes++ < 4096) {
            val start = input.filePointer
            if (length - start < 8) return@use if (moov) Mp4Structure.UNKNOWN else Mp4Structure.INCOMPLETE
            var size = input.readInt().toLong() and 0xffffffffL
            val type = input.readInt()
            if (size == 1L) {
                if (length - start < 16) return@use if (moov) Mp4Structure.UNKNOWN else Mp4Structure.INCOMPLETE
                size = input.readLong()
            } else if (size == 0L) size = length - start
            val header = input.filePointer - start
            if (size < header || size > length - start)
                return@use if (moov || type == 0x6d6f6f76) Mp4Structure.UNKNOWN else Mp4Structure.INCOMPLETE
            if (type == 0x6d6f6f76 && size > header) moov = true // moov
            if (type == 0x6d646174 && size > header) mdat = true // mdat
            input.seek(start + size)
        }
        if (input.filePointer != length) Mp4Structure.UNKNOWN
        else if (moov && mdat) Mp4Structure.COMPLETE else Mp4Structure.INCOMPLETE
    }
} catch (_: Exception) { Mp4Structure.UNKNOWN }

/** Validate both track types and readable first/tail samples. This is structural/extractor
 * validation, NOT a claim that all samples decode on Puck. Never export partial paths. */
internal fun inspectMp4(file: File, audioRequired: Boolean = false,
    videoDurationUs: Long? = null, audioDurationUs: Long? = null): Boolean {
    if (mp4Structure(file) != Mp4Structure.COMPLETE) return false
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        var video = false
        var audio = false
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            val isVideo = mime == MediaFormat.MIMETYPE_VIDEO_AVC
            val isAudio = mime == MediaFormat.MIMETYPE_AUDIO_AAC
            if (!isVideo && !isAudio) continue
            extractor.selectTrack(i)
            try {
                extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                fun readable(): Boolean {
                    val size = extractor.sampleSize
                    if (size <= 0 || size > 8L * 1024 * 1024 || extractor.sampleTrackIndex != i) return false
                    return extractor.readSampleData(ByteBuffer.allocate(size.toInt()), 0) == size.toInt()
                }
                if (!readable() || (isVideo && extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0))
                    return false
                val first = extractor.sampleTime
                val expectedDuration = if (isVideo) videoDurationUs else audioDurationUs
                // MP4 muxer can shift track PTS to start at zero. Compare span, not
                // the session-origin absolute timestamp.
                val tail = if (expectedDuration != null) first + expectedDuration
                    else if (format.containsKey(MediaFormat.KEY_DURATION))
                        first + format.getLong(MediaFormat.KEY_DURATION) else return false
                val toleranceUs = if (expectedDuration != null) 5_000L else 100_000L
                extractor.seekTo(tail, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var readableTail = false
                for (sample in 0 until 1024) {
                    if (extractor.sampleTrackIndex != i) break
                    if (extractor.sampleTime >= tail - toleranceUs && readable()) {
                        readableTail = true
                        break
                    }
                    if (!extractor.advance()) break
                }
                if (!readableTail) return false
                if (isVideo) video = true else audio = true
            } finally { extractor.unselectTrack(i) }
        }
        return video && (!audioRequired || audio)
    } catch (_: Exception) { return false }
    finally { runCatching { extractor.release() } }
}

internal fun commitRecording(part: File, destination: File) {
    require(part.parentFile == destination.parentFile)
    // No replace: an occupied target or rename error leaves the source intact.
    Files.move(part.toPath(), destination.toPath())
}

/** Shared production finalization boundary. Codec drain failure still permits a
 * verified prefix; stop/validation/move failure never publishes or deletes the part.
 * Inject Android calls only in host tests, using real MP4 and filesystem operations. */
internal suspend fun finalizeRecordingPrefix(part: File, destination: File,
    drain: suspend () -> MediaEnd?, stop: () -> Unit, validate: (File) -> Boolean): MediaEnd? {
    val issue = try { drain() }
        catch (e: CancellationException) { throw e }
        catch (e: MediaFailure) { e.reason }
        catch (_: Exception) { MediaEnd.ENCODER_ERROR }
    stop()
    if (!validate(part)) throw MediaFailure(MediaEnd.STORAGE_ERROR)
    commitRecording(part, destination)
    return issue
}

data class RecoveryResult(
    val recovered: Int = 0,
    /** Kept for existing status contract. R3 never auto-deletes recorded orphans. */
    val removed: Int = 0,
    val retained: Int = 0,
    val timedOut: Boolean = false,
    val scanLimited: Boolean = false,
    val failed: Boolean = false
)

/** Bounded caller wait, not an unsafe attempt to interrupt Android extractor JNI.
 * The worker owns the camera gate until it actually returns, even on timeout.
 * Subsequent capture/recovery attempts cannot race it. No destructive cleanup.
 */
internal fun recoverWithDeadline(
    gate: AutoCloseable, timeoutMs: Long = 2500,
    scan: (cancelled: () -> Boolean) -> RecoveryResult
): RecoveryResult {
    val cancelled = AtomicBoolean()
    val result = CompletableFuture<RecoveryResult>()
    val worker = Thread({
        val value = try { scan(cancelled::get) }
            catch (_: Exception) { RecoveryResult(failed = true) }
        finally { gate.close() }
        result.complete(value)
    }, "AuraHUD-orphan-recovery").apply { isDaemon = true }
    try { worker.start() }
    catch (_: Exception) {
        gate.close()
        return RecoveryResult(failed = true)
    }
    return try { result.get(timeoutMs, TimeUnit.MILLISECONDS) }
    catch (_: TimeoutException) { cancelled.set(true); RecoveryResult(timedOut = true) }
    catch (_: InterruptedException) {
        cancelled.set(true)
        Thread.currentThread().interrupt()
        RecoveryResult(timedOut = true)
    }
}

/** Caller holds CameraOwnership, directory is app-owned and canonical. Orphans
 * older than 24h are classified in bounded batches; INCOMPLETE/UNKNOWN/unreadable
 * files are renamed to private .retained (never deleted), valid to .recovered.
 * Neither extension can be exported by the ordinary recording API. Renaming
 * removes classified entries from future scans so a retained file cannot starve
 * later candidates. The count is per scan, not a total storage inventory.
 */
internal fun recoverPartials(dir: File, now: Long,
    cancelled: () -> Boolean = { false },
    validate: (File) -> Boolean = { inspectMp4(it) }
): RecoveryResult {
    if (!dir.isDirectory) return RecoveryResult()
    var recovered = 0
    var retained = 0
    var limited = false
    var failed = false
    try {
        Files.newDirectoryStream(dir.toPath(), ".aurahud-*.mp4.partial").use { entries ->
            val deadline = System.nanoTime() + 2_000_000_000L
            var scanned = 0
            var inspected = 0
            for (path in entries) {
                if (scanned++ >= 64 || inspected >= 8 || System.nanoTime() >= deadline || cancelled()) {
                    limited = true
                    break
                }
                val file = path.toFile()
                if (!file.name.startsWith(".aurahud-") || !file.name.endsWith(".mp4.partial") ||
                    !Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                if (now - file.lastModified() < 24L * 60 * 60 * 1000 || file.lastModified() <= 0) continue
                inspected++
                val valid = mp4Structure(file) == Mp4Structure.COMPLETE &&
                    runCatching { validate(file) }.getOrDefault(false)
                if (cancelled() || System.nanoTime() >= deadline) { limited = true; break }
                val suffix = if (valid) ".recovered" else ".retained"
                val base = file.name.removePrefix(".").removeSuffix(".mp4.partial")
                val preferred = File(dir, "$base.mp4$suffix")
                val target = if (!preferred.exists()) preferred
                    else File(dir, "$base-${java.util.UUID.randomUUID()}.mp4$suffix")
                try {
                    commitRecording(file, target) // no replacement, preserve all original bytes
                    if (valid) recovered++ else retained++
                } catch (_: Exception) {
                    // Do not rename to an alternate path or delete on collision.
                    failed = true
                }
            }
        }
    } catch (_: Exception) { failed = true }
    return RecoveryResult(recovered = recovered, retained = retained, scanLimited = limited, failed = failed)
}
