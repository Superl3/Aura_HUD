package io.github.superl3.aurahud.hardware

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*

data class CameraStreamSize(val size: MediaSize, val minimumFrameNanos: Long?)
data class CameraMediaInfo(
    val cameraId: String,
    val backFacing: Boolean,
    val activeArray: MediaRect?,
    val pixelArray: MediaSize?,
    val physicalWidthMm: Float?,
    val physicalHeightMm: Float?,
    val focalLengthsMm: List<Float>,
    val sensorOrientation: Int?,
    val timestampSource: Int?,
    val hardwareLevel: Int?,
    val fpsRanges: List<Pair<Int, Int>>,
    val videoSizes: List<CameraStreamSize>,
    val yuvSizes: List<CameraStreamSize>
)

internal class MediaFailure(val reason: MediaEnd) : Exception(reason.name)
internal fun cameraStartupRejection(failure: MediaEnd?, allowed: Boolean, closing: Boolean): MediaEnd? =
    failure ?: MediaEnd.AUTHORIZATION_REVOKED.takeIf { !allowed || closing }

/** Only high-rate capture progress callbacks may be shed. CameraDevice/session
 * ownership callbacks use a separate, never-dropping lifecycle handler. */
internal class CameraProgressWorker : Executor {
    val dropped = AtomicLong()
    private val pool = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(32), { task -> Thread(task, "AuraHUD-camera-progress") },
        { _, _ -> dropped.incrementAndGet() })
    override fun execute(command: Runnable) { pool.execute(command) }
    fun closeAndConfirm(): Boolean {
        pool.shutdownNow()
        return pool.awaitTermination(2, TimeUnit.SECONDS)
    }
}

internal data class CameraPlan(
    val info: CameraMediaInfo, val profile: VideoProfile?, val imageSize: MediaSize?,
    val fpsRange: Pair<Int, Int>?
)

internal fun cameraInventory(manager: CameraManager): List<CameraMediaInfo> =
    manager.cameraIdList.map { id ->
        val c = manager.getCameraCharacteristics(id)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val physical = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        fun nanos(block: () -> Long) = runCatching(block).getOrNull()?.takeIf { it > 0 }
        CameraMediaInfo(id,
            c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK,
            active?.let { MediaRect(it.left, it.top, it.right, it.bottom) },
            pixels?.let { MediaSize(it.width, it.height) }, physical?.width, physical?.height,
            c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty(),
            c.get(CameraCharacteristics.SENSOR_ORIENTATION),
            c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE),
            c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL),
            c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.map { it.lower to it.upper }.orEmpty(),
            runCatching { map?.getOutputSizes(MediaCodec::class.java)?.map {
                CameraStreamSize(MediaSize(it.width, it.height),
                    nanos { map.getOutputMinFrameDuration(MediaCodec::class.java, it) })
            }.orEmpty() }.getOrDefault(emptyList()),
            map?.getOutputSizes(ImageFormat.YUV_420_888)?.map {
                CameraStreamSize(MediaSize(it.width, it.height),
                    nanos { map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, it) })
            }.orEmpty())
    }

internal fun chooseImageSizes(sizes: List<CameraStreamSize>, video: MediaSize?, fps: Int): List<MediaSize> =
    sizes.filter { it.size.pixels <= 640L * 480 && it.size.width % 2 == 0 && it.size.height % 2 == 0 &&
        (it.minimumFrameNanos == null || it.minimumFrameNanos <= 1_050_000_000L / fps) }
        .sortedWith(compareBy<CameraStreamSize>(
            { if (video == null) 0.0 else kotlin.math.abs(
                it.size.width.toDouble() / it.size.height - video.width.toDouble() / video.height) },
            { -it.size.pixels }))
        .map { it.size }.distinct()

internal fun fpsRangeFor(ranges: List<Pair<Int, Int>>, fps: Int): Pair<Int, Int>? =
    ranges.filter { fps in it.first..it.second && it.second == fps }
        .maxByOrNull { it.first }

/** Advertised single-stream formats are only candidates, never proof of combination support.
 * Try 1080p30, 720p30, then lower rate/sizes with hardware AVC encoders only.
 */
internal fun cameraPlans(info: CameraMediaInfo, record: Boolean, images: Boolean): List<CameraPlan> {
    if (!info.backFacing) return emptyList()
    if (!record) {
        return listOf(30, 24, 15).flatMap { fps ->
            val range = fpsRangeFor(info.fpsRanges, fps)
            if (range == null && info.fpsRanges.isNotEmpty()) emptyList()
            else chooseImageSizes(info.yuvSizes, null, fps).take(2).map { CameraPlan(info, null, it, range) }
        }.distinct()
    }
    val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
        it.isEncoder && it.isHardwareAccelerated && it.supportedTypes.any { type ->
            type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
    }
    val targets = listOf(1920 to 1080, 1280 to 720, 960 to 540, 640 to 480)
    val plans = mutableListOf<CameraPlan>()
    for (fps in listOf(30, 24, 15)) {
        val range = fpsRangeFor(info.fpsRanges, fps)
        if (range == null) continue // do not promise a fixed cadence without an advertised range
        val sizes = info.videoSizes.filter { it.size.width <= 1920 && it.size.height <= 1080 &&
            (it.minimumFrameNanos == null || it.minimumFrameNanos <= 1_050_000_000L / fps) }
            .sortedWith(compareBy<CameraStreamSize>(
                { val rank = targets.indexOf(it.size.width to it.size.height)
                    if (rank < 0) targets.size else rank }, { -it.size.pixels }))
        for (stream in sizes) {
            val size = stream.size
            val profile = codecs.firstNotNullOfOrNull { codec ->
                runCatching {
                    val cap = codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    val vc = checkNotNull(cap.videoCapabilities)
                    if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in cap.colorFormats ||
                        !vc.areSizeAndRateSupported(size.width, size.height, fps.toDouble())) null
                    else VideoProfile(size, fps, codec.name,
                        vc.bitrateRange.clamp((size.pixels * fps / 8).toInt().coerceIn(1_000_000, 8_000_000)))
                }.getOrNull()
            } ?: continue
            val imageSizes = if (images) chooseImageSizes(info.yuvSizes, size, fps).take(2).map { it }
                else listOf(null)
            for (image in imageSizes) plans += CameraPlan(info, profile, image, range)
        }
    }
    return plans.distinct().take(12)
}

/** A single attempt; device-close callback and image worker termination precede lease release.
 * Rejected stream combinations may be retried by the owner only after confirmed cleanup.
 */
internal class CameraPipeline(
    private val context: Context,
    private val manager: CameraManager,
    private val plan: CameraPlan,
    private val videoSurface: Surface?,
    private val allowed: () -> Boolean,
    private val onImage: (Image) -> Unit,
    private val onCrop: (MediaRect) -> Unit
) {
    private val lock = Any()
    private val closing = AtomicBoolean()
    private val opened = CompletableDeferred<CameraDevice>()
    private val deviceClosed = CompletableDeferred<Unit>()
    private val configured = CompletableDeferred<CameraCaptureSession>()
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var worker: HandlerThread? = null
    private var cameraWorker: HandlerThread? = null
    private var progressWorker: CameraProgressWorker? = null
    val callbackDrops get() = progressWorker?.dropped?.get() ?: 0L
    private var reader: ImageReader? = null
    private var requested = false
    private val uncertain = AtomicBoolean()
    val failure = AtomicReference<MediaEnd?>()
    val captureCount = AtomicLong()
    val captureFailures = AtomicLong()
    val imageFailures = AtomicLong()
    val lastCaptureNanos = AtomicLong(System.nanoTime())
    val lastImageNanos = AtomicLong(System.nanoTime())

    private fun fail(reason: MediaEnd) { failure.compareAndSet(null, reason) }
    private fun closeDevice(value: CameraDevice) {
        runCatching { value.close() }.onFailure {
            uncertain.set(true); deviceClosed.complete(Unit)
        }
    }
    private fun checkAllowed() {
        cameraStartupRejection(failure.get(), allowed(), closing.get())?.let { throw MediaFailure(it) }
    }

    @SuppressLint("MissingPermission")
    suspend fun start() {
        checkAllowed()
        val callbackThread = HandlerThread("AuraHUD-camera").also { it.start() }
        cameraWorker = callbackThread
        val callbackHandler = Handler(callbackThread.looper)
        val executor = Executor { task ->
            if (!callbackHandler.post(task)) throw java.util.concurrent.RejectedExecutionException("CAMERA_CLOSED")
        }
        val surfaces = mutableListOf<Surface>()
        videoSurface?.let { surfaces.add(it) }
        plan.imageSize?.let { size ->
            val thread = HandlerThread("AuraHUD-ai-image").also { it.start() }
            worker = thread
            val images = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = images
            images.setOnImageAvailableListener({ source ->
                try {
                    source.acquireLatestImage()?.use { image ->
                        lastImageNanos.set(System.nanoTime())
                        if (!closing.get() && allowed()) onImage(image)
                    }
                } catch (_: IllegalStateException) {
                    if (!closing.get()) imageFailures.incrementAndGet()
                } catch (_: Exception) {
                    if (!closing.get()) imageFailures.incrementAndGet()
                }
            }, Handler(thread.looper))
            surfaces.add(images.surface)
        }
        require(surfaces.isNotEmpty())
        checkAllowed()
        try {
            requested = true
            manager.openCamera(plan.info.cameraId, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) = synchronized(lock) {
                    val rejection = cameraStartupRejection(failure.get(), allowed(), closing.get())
                    if (rejection != null) {
                        closeDevice(camera)
                        opened.completeExceptionally(MediaFailure(rejection))
                    } else {
                        device = camera
                        opened.complete(camera)
                    }
                    Unit
                }
                override fun onDisconnected(camera: CameraDevice) = synchronized(lock) {
                    fail(MediaEnd.CAMERA_ERROR)
                    opened.completeExceptionally(MediaFailure(MediaEnd.CAMERA_ERROR))
                    configured.completeExceptionally(MediaFailure(MediaEnd.CAMERA_ERROR))
                    closeDevice(camera)
                }
                override fun onError(camera: CameraDevice, error: Int) = synchronized(lock) {
                    val reason = if (error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE)
                        MediaEnd.CAMERA_BUSY else MediaEnd.CAMERA_ERROR
                    fail(reason)
                    opened.completeExceptionally(MediaFailure(reason))
                    configured.completeExceptionally(MediaFailure(reason))
                    closeDevice(camera)
                }
                override fun onClosed(camera: CameraDevice) { deviceClosed.complete(Unit) }
            })
        } catch (e: Exception) {
            requested = false
            throw e
        }
        val camera = withTimeoutOrNull(5000) { opened.await() } ?: throw MediaFailure(MediaEnd.CAMERA_ERROR)
        checkAllowed()
        val outputs = surfaces.map { OutputConfiguration(it).apply {
            // API 33+: explicitly same monotonic domain for both surfaces and AudioTimestamp.
            setTimestampBase(OutputConfiguration.TIMESTAMP_BASE_MONOTONIC)
        } }
        val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(value: CameraCaptureSession) = synchronized(lock) {
                    val rejection = cameraStartupRejection(failure.get(), allowed(), closing.get())
                    if (rejection != null) {
                        value.close()
                        configured.completeExceptionally(MediaFailure(rejection))
                    } else {
                        session = value
                        configured.complete(value)
                    }
                    Unit
                }
                override fun onConfigureFailed(value: CameraCaptureSession) {
                    value.close()
                    configured.completeExceptionally(MediaFailure(MediaEnd.UNSUPPORTED))
                }
            })
        val supported = try { camera.isSessionConfigurationSupported(config) }
            catch (_: UnsupportedOperationException) { null }
        if (supported == false) throw MediaFailure(MediaEnd.UNSUPPORTED)
        camera.createCaptureSession(config)
        val current = withTimeoutOrNull(5000) { configured.await() } ?: throw MediaFailure(MediaEnd.CAMERA_ERROR)
        checkAllowed()
        val request = camera.createCaptureRequest(if (videoSurface != null)
            CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
        surfaces.forEach { request.addTarget(it) }
        plan.fpsRange?.let { request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.first, it.second)) }
        val characteristics = manager.getCameraCharacteristics(plan.info.cameraId)
        if (characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.contains(1f) == true)
            request.set(CaptureRequest.CONTROL_ZOOM_RATIO, 1f)
        if (characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                ?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF) == true)
            request.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        val progress = CameraProgressWorker().also { progressWorker = it }
        current.setSingleRepeatingRequest(request.build(), progress, object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                if (!closing.get()) {
                    captureCount.incrementAndGet()
                    lastCaptureNanos.set(System.nanoTime())
                    result.get(CaptureResult.SCALER_CROP_REGION)?.let {
                        onCrop(MediaRect(it.left, it.top, it.right, it.bottom))
                    }
                }
            }
            override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
                captureFailures.incrementAndGet()
            }
            override fun onCaptureBufferLost(s: CameraCaptureSession, r: CaptureRequest, target: Surface, frameNumber: Long) {
                captureFailures.incrementAndGet()
            }
        })
    }

    /** Bounded wait. Late callbacks still close their handles; uncertain cleanup poisons lease. */
    suspend fun closeAndConfirm(): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        synchronized(lock) {
            closing.set(true)
            session?.let {
                runCatching { it.stopRepeating() }
                runCatching { it.close() }.onFailure { uncertain.set(true) }
            }
            session = null
            device?.let(::closeDevice)
            device = null
        }
        val progressConfirmed = runCatching { progressWorker?.closeAndConfirm() ?: true }.getOrDefault(false)
        if (!progressConfirmed) uncertain.set(true)
        val confirmed = !requested || withTimeoutOrNull(5000) { deviceClosed.await(); true } == true
        // Do not destroy an output surface/reader while an unconfirmed camera may use it.
        if (!confirmed) {
            // Quarantine: no new capture. Close reader only after a late device close arrives.
            deviceClosed.invokeOnCompletion {
                runCatching { reader?.setOnImageAvailableListener(null, null) }
                runCatching { worker?.quitSafely() }
                runCatching { worker?.join(5000) }
                if (worker?.isAlive != true) runCatching { reader?.close() }
                runCatching { cameraWorker?.quitSafely() }
            }
            return@withContext false
        }
        runCatching { reader?.setOnImageAvailableListener(null, null) }.onFailure { uncertain.set(true) }
        runCatching { worker?.quitSafely() }.onFailure { uncertain.set(true) }
        runCatching { worker?.join(5000) }.onFailure { uncertain.set(true) }
        runCatching { cameraWorker?.quitSafely() }.onFailure { uncertain.set(true) }
        runCatching { cameraWorker?.join(5000) }.onFailure { uncertain.set(true) }
        if (worker?.isAlive == true || cameraWorker?.isAlive == true) return@withContext false
        runCatching { reader?.close() }.onFailure { uncertain.set(true) }
        !uncertain.get()
    }
}
