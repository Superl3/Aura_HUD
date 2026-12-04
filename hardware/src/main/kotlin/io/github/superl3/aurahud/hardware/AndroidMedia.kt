package io.github.superl3.aurahud.hardware

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicBoolean

internal const val SAMPLE_RATE = 16000
private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
private const val FRAME_SAMPLES = 320
internal const val MAX_PIXELS = 4_194_304L

data class CameraFormat(val cameraId: String, val width: Int, val height: Int,
    val format: Int, val backFacing: Boolean)

internal class AndroidMedia(
    private val context: Context,
    private val active: StateFlow<Long?>,
    private val permitted: (String) -> Boolean,
    private val status: (Long, Boolean, Availability) -> Unit,
    private val idle: (Long, Boolean) -> Unit,
    private val microphone: MicrophoneLeaseProvider
) {
    // Camera remains independent of the shared process microphone arbiter.
    private companion object { val cameraBusy = AtomicBoolean() }
    private val cameraManager get() = context.getSystemService(CameraManager::class.java)
    private val microphonePermission = android.Manifest.permission.RECORD_AUDIO
    private val cameraPermission = android.Manifest.permission.CAMERA

    fun microphoneCandidate(): Availability {
        if (!permitted(microphonePermission)) return Availability.PERMISSION_REQUIRED
        return try {
            val manager = context.getSystemService(AudioManager::class.java)
            if (manager == null || manager.getDevices(AudioManager.GET_DEVICES_INPUTS).isEmpty() ||
                AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)<=0) Availability.UNAVAILABLE
            else Availability.UNKNOWN
        } catch (_: SecurityException) { Availability.PERMISSION_REQUIRED }
        catch (_: Exception) { Availability.ERROR }
    }
    fun formats(): List<CameraFormat> {
        val manager = cameraManager ?: return emptyList()
        return manager.cameraIdList.flatMap { id ->
            val c = manager.getCameraCharacteristics(id)
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val back = c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            (map?.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()).map {
                CameraFormat(id, it.width, it.height, ImageFormat.YUV_420_888, back)
            }
        }
    }
    fun cameraCandidate(): Availability {
        if (!permitted(cameraPermission)) return Availability.PERMISSION_REQUIRED
        return try {
            if (formats().none { it.backFacing && it.width>0 && it.height>0 && it.width.toLong()*it.height<=MAX_PIXELS })
                Availability.UNAVAILABLE else Availability.UNKNOWN
        } catch (_: SecurityException) { Availability.PERMISSION_REQUIRED }
        catch (_: Exception) { Availability.ERROR }
    }

    val audio = object : AudioSource {
        override fun frames(): Flow<AudioFrame> = pcmCapture(active,microphone,
            { permitted(microphonePermission) }, { g,s -> status(g,false,s) },
            { g -> idle(g,false) }, ::audioFrames)
    }
    val camera = object : CameraSource {
        override fun frames(): Flow<CameraFrame> = leasedCapture(active, {
            if (cameraBusy.compareAndSet(false,true)) AutoCloseable { cameraBusy.set(false) } else null
        }, { permitted(cameraPermission) }, { g,s -> status(g,true,s) },
            { g -> idle(g,true) }, ::cameraFrames)
    }

    @SuppressLint("MissingPermission")
    private fun audioFrames(generation: Long, cleanup: CaptureCleanup): Flow<AudioFrame> = flow {
        if (active.value != generation || !permitted(microphonePermission)) return@flow
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (min <= 0) { status(generation,false,Availability.UNAVAILABLE); return@flow }
        var record: AudioRecord? = null
        try {
            val r = AudioRecord(MediaRecorder.AudioSource.MIC,SAMPLE_RATE,CHANNEL,ENCODING,
                maxOf(min,FRAME_SAMPLES*2*4))
            record = r
            if (r.state != AudioRecord.STATE_INITIALIZED || r.sampleRate != SAMPLE_RATE || r.channelCount != 1) {
                status(generation,false,Availability.ERROR); return@flow
            }
            if (active.value != generation || !permitted(microphonePermission)) return@flow
            r.startRecording()
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                status(generation,false,Availability.ERROR); return@flow
            }
            val samples = ShortArray(FRAME_SAMPLES)
            var count=0
            var last=SystemClock.elapsedRealtimeNanos()
            while (currentCoroutineContext().isActive && active.value==generation) {
                if (!permitted(microphonePermission)) { status(generation,false,Availability.PERMISSION_REQUIRED); break }
                val n=r.read(samples,count,samples.size-count,AudioRecord.READ_NON_BLOCKING)
                when {
                    n<0 -> { status(generation,false,Availability.ERROR); break }
                    n==0 -> {
                        if (SystemClock.elapsedRealtimeNanos()-last>3_000_000_000L) {
                            status(generation,false,Availability.ERROR); break
                        }
                        delay(5)
                    }
                    else -> {
                        last=SystemClock.elapsedRealtimeNanos()
                        count+=n
                        if(count==samples.size) {
                            status(generation,false,Availability.AVAILABLE)
                            emit(AudioFrame(pcm16le(samples,count),SAMPLE_RATE,1,last,DataOrigin.DEVICE))
                            count=0
                        }
                    }
                }
            }
        } finally {
            record?.let { r ->
                runCatching { if(r.recordingState==AudioRecord.RECORDSTATE_RECORDING) r.stop() }
                runCatching { r.release() }.onFailure { cleanup.unconfirmed() }
            }
        }
    }.flowOn(Dispatchers.IO).buffer(0)

    /** Camera callback cleanup uses stable main executor so late open/config callbacks can close their handles. */
    @SuppressLint("MissingPermission")
    private fun cameraFrames(generation: Long, confirmation: CaptureCleanup): Flow<CameraFrame> = callbackFlow {
        if (active.value != generation || !permitted(cameraPermission)) { close(); return@callbackFlow }
        val manager=cameraManager
        if(manager==null) { status(generation,true,Availability.UNAVAILABLE); close(); return@callbackFlow }
        // S verified ID0 only; choose it if still back-facing and YUV-capable. Never assume a fixed size.
        val candidate=formats().filter { it.backFacing && it.width>0 && it.height>0 &&
            it.width.toLong()*it.height<=MAX_PIXELS }
            .minWithOrNull(compareBy<CameraFormat>({if(it.cameraId=="0") 0 else 1},{it.width.toLong()*it.height},{it.cameraId}))
        if(candidate==null) { status(generation,true,Availability.UNAVAILABLE); close(); return@callbackFlow }
        val lock=Any()
        var running=true
        var reader: ImageReader?=null
        var device: CameraDevice?=null
        var session: CameraCaptureSession?=null
        var thread: HandlerThread?=null
        var openRequested=false
        val deviceClosed=CompletableDeferred<Unit>()
        val lastFrame=java.util.concurrent.atomic.AtomicLong(SystemClock.elapsedRealtimeNanos())
        fun allowed()=running && active.value==generation && permitted(cameraPermission)
        fun fail(s: Availability) { status(generation,true,s); close() }
        fun closeDevice(value: CameraDevice) {
            runCatching { value.close() }.onFailure {
                confirmation.unconfirmed()
                deviceClosed.complete(Unit)
            }
        }
        fun cleanup() = synchronized(lock) {
            if (!running) return@synchronized
            running=false
            runCatching { session?.close() }.onFailure { confirmation.unconfirmed() }; session=null
            device?.let(::closeDevice); device=null
            runCatching { reader?.close() }.onFailure { confirmation.unconfirmed() }; reader=null
            runCatching { thread?.quitSafely() }.onFailure { confirmation.unconfirmed() }
        }
        var watchdog: Job?=null
        try {
            val worker=HandlerThread("AuraHUD-camera").also { it.start() }
            thread=worker
            val images=ImageReader.newInstance(candidate.width,candidate.height,ImageFormat.YUV_420_888,2)
            reader=images
            images.setOnImageAvailableListener({ source ->
                synchronized(lock) {
                    if(!allowed()) return@synchronized
                    try {
                        source.acquireLatestImage()?.use { image ->
                            val frame=convert(image)
                            if(allowed()) {
                                lastFrame.set(SystemClock.elapsedRealtimeNanos())
                                status(generation,true,Availability.AVAILABLE)
                                trySend(frame)
                            }
                        }
                    } catch (_: SecurityException) { fail(Availability.PERMISSION_REQUIRED) }
                    catch (_: Exception) { fail(Availability.ERROR) }
                }
            },Handler(worker.looper))
            val executor=context.mainExecutor
            if (active.value != generation || !permitted(cameraPermission)) {
                close(); return@callbackFlow
            }
            manager.openCamera(candidate.cameraId,executor,object: CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) = synchronized(lock) {
                    if(!allowed()) { closeDevice(camera); close(); return@synchronized }
                    device=camera
                    try {
                        val config=SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                            listOf(OutputConfiguration(images.surface)),executor,
                            object: CameraCaptureSession.StateCallback() {
                                override fun onConfigured(value: CameraCaptureSession): Unit = synchronized(lock) {
                                    if(!allowed()) { value.close(); return@synchronized }
                                    session=value
                                    try {
                                        val request=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                        request.addTarget(images.surface)
                                        value.setRepeatingRequest(request.build(),null,null)
                                        Unit
                                    } catch (_: SecurityException) { fail(Availability.PERMISSION_REQUIRED) }
                                    catch (_: Exception) { fail(Availability.ERROR) }
                                }
                                override fun onConfigureFailed(value: CameraCaptureSession) {
                                    value.close(); synchronized(lock) { if(running) fail(Availability.ERROR) }
                                }
                            })
                        camera.createCaptureSession(config)
                    } catch (_: SecurityException) { fail(Availability.PERMISSION_REQUIRED) }
                    catch (_: Exception) { fail(Availability.ERROR) }
                }
                override fun onDisconnected(camera: CameraDevice) {
                    synchronized(lock) { closeDevice(camera); if(running) fail(Availability.UNAVAILABLE) }
                }
                override fun onError(camera: CameraDevice,error: Int) {
                    synchronized(lock) { closeDevice(camera); if(running) fail(Availability.ERROR) }
                }
                override fun onClosed(camera: CameraDevice) { deviceClosed.complete(Unit) }
            })
            openRequested=true
            watchdog=launch {
                while(isActive) {
                    delay(250)
                    if(SystemClock.elapsedRealtimeNanos()-lastFrame.get()>5_000_000_000L) {
                        synchronized(lock) { if(running) fail(Availability.ERROR) }
                        break
                    }
                }
            }
            awaitClose { cleanup() }
        } finally {
            withContext(NonCancellable) {
                watchdog?.cancelAndJoin()
                cleanup()
                // A late onOpened closes its handle; retain camera ownership until onClosed.
                // Missing callback leaves this gate busy rather than allowing overlapping opens.
                if(openRequested) deviceClosed.await()
                thread?.let { worker ->
                    runCatching { worker.join() }.onFailure { confirmation.unconfirmed() }
                }
            }
        }
    }.flowOn(Dispatchers.IO).buffer(1,BufferOverflow.DROP_OLDEST)

    private fun convert(image: Image): CameraFrame {
        require(image.format==ImageFormat.YUV_420_888 && image.planes.size==3)
        val crop=image.cropRect
        val p=image.planes.map { YuvPlane(it.buffer,it.rowStride,it.pixelStride) }
        // Image timestamp source can be UNKNOWN; use monotonic receipt consistently with other providers.
        val timestamp=SystemClock.elapsedRealtimeNanos()
        return CameraFrame(yuvToRgba(crop.width(),crop.height(),crop.left,crop.top,p[0],p[1],p[2]),
            crop.width(),crop.height(),timestamp,DataOrigin.DEVICE)
    }
}
