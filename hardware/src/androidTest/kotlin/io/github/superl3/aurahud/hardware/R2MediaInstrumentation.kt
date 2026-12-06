package io.github.superl3.aurahud.hardware

import android.app.Activity
import android.app.Instrumentation
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.os.Bundle
import android.view.Surface
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Explicit S7 diagnostic only. Synthetic GL/PCM, no camera/mic, no network, no
 * production state mutation. Uses actual MediaCodec, MediaMuxer and MediaExtractor.
 * The test APK must be invoked by an authorized device operator; CI only builds it. */
class R2MediaInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val output = Bundle()
        val report = StringBuilder("\n")
        val root = File(targetContext.cacheDir, "r2-media-${System.nanoTime()}")
        var stage = "create synthetic directory"
        var passed = false
        try {
            check(root.mkdirs())
            runBlocking {
                stage = "original failing Puck fixture"
                val fixture = File(root, "s7-original.mp4")
                targetContext.assets.open("r3-03-synthetic.mp4").use { input ->
                    fixture.outputStream().use { input.copyTo(it) }
                }
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(fixture.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
                check(digest == "dbc697d7c9dc6fc6f584157aba4ac4af31fad4f413b91d5ba529e5d7ce1e4e5b")
                report.appendLine("fixture sha256=$digest")
                // Reproduce the old terminal-duration predicate using the real
                // Android extractor, independently of the corrected validator.
                val tail = describeTrack(fixture, MediaFormat.MIMETYPE_AUDIO_AAC)
                report.appendLine("fixture AAC: $tail")
                check(tail.endUs - tail.lastUs > 100_000L) {
                    "Original 100 ms rejection not reproduced: $tail"
                }
                checkFile(fixture, report, 75, 23)
                stage = "negative validation"
                check(!inspectMp4(fixture, true, 10_000_000L, 10_000_000L)) {
                    "Known PTS span falsely accepted"
                }
                val truncated = File(root, "truncated.mp4")
                fixture.inputStream().use { input ->
                    truncated.outputStream().use { it.write(input.readBytes().copyOf(64)) }
                }
                check(!inspectMp4(truncated, true)) { "Truncated container falsely accepted" }
                val corruptTail = File(root, "corrupt-terminal-size.mp4")
                val bytes = fixture.readBytes()
                val table = java.nio.ByteBuffer.wrap(bytes)
                check(table.getInt(2375) == 135)
                table.putInt(2375, bytes.size)
                corruptTail.writeBytes(bytes)
                check(mp4Structure(corruptTail) == Mp4Structure.COMPLETE)
                check(!inspectMp4(corruptTail, true)) { "Out-of-file terminal sample falsely accepted" }
                report.appendLine("PASS negative known-span, truncated-file and corrupt terminal sample validation")
                stage = "EOS fault salvage"
                val salvaged = record(root, "salvaged", collision = false)
                checkFile(salvaged.file, report, salvaged.video, salvaged.audio)
                stage = "rename collision"
                val retained = record(root, "collision", collision = true)
                checkFile(retained.file, report, retained.video, retained.audio)
                // Simulated missing acknowledgement, not physical camera/mic failure.
                for ((camera, mic) in listOf(false to true, true to false)) {
                    stage = "prefix camera=$camera mic=$mic"
                    val prefix = record(root, "prefix-$camera-$mic", collision = false,
                        cameraConfirmed = camera, micConfirmed = mic)
                    checkFile(prefix.file, report, prefix.video, prefix.audio)
                }
            }
            passed = true
        } catch (error: Throwable) {
            report.appendLine("FAIL R2-004/R3-03 stage=$stage: ${error.javaClass.simpleName}: ${error.message}")
            report.appendLine(error.stackTrace.take(8).joinToString("\n"))
        } finally {
            // finish() may immediately kill the instrumentation process. Cleanup
            // and verify it BEFORE reporting a terminal result, on both paths.
            val clean = runCatching { root.deleteRecursively() && !root.exists() }.getOrDefault(false)
            report.appendLine("synthetic cleanup=${if (clean) "PASS" else "FAIL"}")
            passed = passed && clean
        }
        if (passed) report.appendLine("PASS R2-004/R3-03 fixture, AVC/AAC EOS fault, rename collision, both unconfirmed-close prefixes and cleanup")
        output.putString("stream", report.toString())
        finish(if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED, output)
    }

    private data class TrackTail(val firstUs: Long, val previousUs: Long?, val lastUs: Long,
        val endUs: Long, val count: Int)

    private fun describeTrack(file: File, mime: String): TrackTail {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime
            }
            val duration = extractor.getTrackFormat(track).getLong(MediaFormat.KEY_DURATION)
            extractor.selectTrack(track)
            val first = extractor.sampleTime
            var previous: Long? = null
            var last = first
            var count = 0
            do {
                val pts = extractor.sampleTime
                check(pts >= 0 && count < 1024)
                if (count > 0) previous = last
                last = pts
                count++
            } while (extractor.advance())
            return TrackTail(first, previous, last, Math.addExact(first, duration), count)
        } finally { extractor.release() }
    }

    private fun checkFile(file: File, report: StringBuilder, expectedVideo: Int, expectedAudio: Int) {
        val label = file.name
        report.appendLine("$label bytes=${file.length()} video=${describeTrack(file, MediaFormat.MIMETYPE_VIDEO_AVC)} audio=${describeTrack(file, MediaFormat.MIMETYPE_AUDIO_AAC)}")
        check(inspectMp4(file, true)) { "$label strict extractor validation failed" }
        val declared = checkNotNull(declaredMp4Tails(file))
        check(declared[MediaFormat.MIMETYPE_VIDEO_AVC]?.count == expectedVideo)
        check(declared[MediaFormat.MIMETYPE_AUDIO_AAC]?.count == expectedAudio)
        check(describeTrack(file, MediaFormat.MIMETYPE_VIDEO_AVC).count == expectedVideo)
        check(describeTrack(file, MediaFormat.MIMETYPE_AUDIO_AAC).count == expectedAudio)
        val video = decodeTrack(file, MediaFormat.MIMETYPE_VIDEO_AVC)
        check(video == expectedVideo) { "$label AVC decoded $video expected $expectedVideo" }
        val audio = decodeTrack(file, MediaFormat.MIMETYPE_AUDIO_AAC)
        check(audio == expectedAudio) { "$label AAC decoded $audio expected $expectedAudio" }
        report.appendLine("PASS $label strict validation and decoder EOS video=$video audio=$audio")
    }

    private data class Recorded(val file: File, val video: Int, val audio: Int)
    private suspend fun record(root: File, name: String, collision: Boolean,
        cameraConfirmed: Boolean = true, micConfirmed: Boolean = true): Recorded {
        val size = MediaSize(320, 240)
        val encoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.isHardwareAccelerated }
            .firstOrNull { info ->
                runCatching {
                    info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                        .videoCapabilities?.areSizeAndRateSupported(size.width, size.height, 30.0) == true
                }.getOrDefault(false)
            } ?: error("No supported hardware AVC encoder")
        val target = File(root, "$name.mp4")
        var eosCalled = false
        val capture = Mp4Capture(target, VideoProfile(size, 30, encoder.name, 1_000_000),
            true, System.nanoTime(), null, beforeEos = {
                eosCalled = true
                throw MediaFailure(MediaEnd.ENCODER_ERROR)
            })
        try {
            capture.start()
            GlProducer(capture.inputSurface, size).use { gl ->
                // Let hardware produce both formats and keyframe; record >2 seconds.
                repeat(75) { frame ->
                    gl.frame(frame)
                    val stamp = System.nanoTime()
                    val pcm = CapturedPcm(ByteArray(640), stamp, 320)
                    withTimeout(1000) {
                        while (!capture.queueAudio(pcm)) { capture.drain(); delay(2) }
                    }
                    capture.drain()
                    delay(33)
                }
                if (!cameraConfirmed || !micConfirmed) {
                    repeat(20) { capture.drain(); delay(5) }
                    check(capture.videoPts.count > 20 && capture.audioPts.count > 10)
                    val finalized = finishCaptureRecording(cameraConfirmed, micConfirmed,
                        flushPcm = { error("Unconfirmed input must not flush") },
                        finish = { mode ->
                            val file = capture.finish(mode)
                            CaptureFinalization(file, capture.finalizationIssue)
                        })
                    check(finalized.completedFile == target) { "Prefix failed: ${finalized.issue}" }
                    check(!eosCalled)
                    check(capture.inputSurface.isValid) { "Producer surface released before close confirmation" }
                    check(runCatching { capture.drain() }.isFailure) { "Writer not sealed" }
                    // Diagnostic actually closes GL before cleanup. Production
                    // must quarantine the recorder when camera close is unknown.
                    return Recorded(target, Math.toIntExact(capture.videoPts.count), Math.toIntExact(capture.audioPts.count))
                }
            }
            repeat(20) { capture.drain(); delay(5) }
            check(capture.videoPts.count > 20 && capture.audioPts.count > 10)
            if (collision) target.writeText("existing destination")
            if (!collision) {
                check(capture.finish() == target)
                check(capture.finalizationIssue == MediaEnd.ENCODER_ERROR)
                return Recorded(target, Math.toIntExact(capture.videoPts.count), Math.toIntExact(capture.audioPts.count))
            }
            val failure = runCatching { capture.finish() }.exceptionOrNull()
            check(failure is java.io.IOException) { "Expected rename collision, got $failure" }
            check(target.readText() == "existing destination")
            return Recorded(root.listFiles()!!.single { it.name.endsWith(".mp4.partial") }, Math.toIntExact(capture.videoPts.count), Math.toIntExact(capture.audioPts.count))
        } finally { check(capture.closeAndConfirm()) { "Codec release unconfirmed" } }
    }

    /** Full synthetic track decode, with an explicit deadline rather than a file-size check. */
    private fun decodeTrack(file: File, mime: String): Int {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime
            }
            extractor.selectTrack(track)
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(extractor.getTrackFormat(track), null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputEnd = false
            var samples = 0
            val deadline = System.nanoTime() + 10_000_000_000L
            while (System.nanoTime() < deadline) {
                if (!inputEnd) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(index))
                        buffer.clear()
                        val bytes = extractor.readSampleData(buffer, 0)
                        if (bytes < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnd = true
                        } else {
                            codec.queueInputBuffer(index, 0, bytes, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index >= 0) {
                    if (info.size > 0) samples++
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(index, false)
                    if (ended) return samples
                }
            }
            error("Decoder did not reach EOS")
        } finally {
            decoder?.let { runCatching { it.stop() }; it.release() }
            extractor.release()
        }
    }

    private class GlProducer(surface: Surface, private val size: MediaSize) : AutoCloseable {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: android.opengl.EGLContext
        private val window: android.opengl.EGLSurface
        init {
            val versions = IntArray(2)
            check(EGL14.eglInitialize(display, versions, 0, versions, 1))
            val attrs = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, 0x3142, 1, EGL14.EGL_NONE)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT)
            window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(window != EGL14.EGL_NO_SURFACE)
            check(EGL14.eglMakeCurrent(display, window, window, context))
        }
        fun frame(i: Int) {
            GLES20.glViewport(0, 0, size.width, size.height)
            GLES20.glClearColor((i % 10) / 10f, 0.2f, 0.4f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            check(EGLExt.eglPresentationTimeANDROID(display, window, System.nanoTime()))
            check(EGL14.eglSwapBuffers(display, window))
        }
        override fun close() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, window)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }
}
