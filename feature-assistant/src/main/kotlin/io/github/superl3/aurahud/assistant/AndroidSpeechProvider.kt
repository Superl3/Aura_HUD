package io.github.superl3.aurahud.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** On-device recognizer only; no implicit online service fallback or raw PCM collection. */
class AndroidSpeechProvider(context: Context, private val gate: MicrophoneLeaseProvider) : SpeechProvider {
    private val app = context.applicationContext

    private fun intent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

    private fun create(): SpeechRecognizer {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app))
            throw AssistantException(AssistantIssue.SPEECH_UNAVAILABLE)
        return SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
    }

    override fun transcribe(audio: AudioSource, languageTag: String): Flow<TranscriptData> = flow {
        if (audio !== RecognizerAudioSource && audio !== RecognizerOwnedAudio) throw AssistantException(AssistantIssue.PCM_UNSUPPORTED)
        val language = speechLanguage(languageTag)
            ?: throw AssistantException(AssistantIssue.LANGUAGE_UNSUPPORTED)
        val lease = gate.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)
            ?: throw AssistantException(AssistantIssue.MIC_BUSY)
        val events = Channel<TranscriptData>(Channel.CONFLATED)
        var recognizer: SpeechRecognizer? = null
        try {
            withContext(Dispatchers.Main.immediate) {
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    throw AssistantException(AssistantIssue.PERMISSION_REQUIRED)
                val r = create()
                recognizer = r
                r.setRecognitionListener(object : RecognitionListener {
                    private fun publish(bundle: Bundle?, final: Boolean) {
                        val text = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty().take(2000)
                        if (text.isNotBlank()) {
                            events.trySend(TranscriptData(text, language, final, DataOrigin.DEVICE))
                            if (final) events.close()
                        } else if (final) events.close(AssistantException(AssistantIssue.NO_SPEECH))
                    }
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) { events.close(AssistantException(issueFor(error))) }
                    override fun onResults(results: Bundle?) = publish(results, true)
                    override fun onPartialResults(partialResults: Bundle?) = publish(partialResults, false)
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                r.startListening(intent(language))
            }
            // Only the channel receive runs under timeout. Flow.emit must stay in the
            // original collector context (SafeCollector rejects emit inside withTimeout).
            val deadline = System.nanoTime() + 30_000_000_000L
            while (true) {
                val remainingMs = (deadline - System.nanoTime()) / 1_000_000L
                if (remainingMs <= 0) throw AssistantException(AssistantIssue.TIMEOUT)
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    throw AssistantException(AssistantIssue.PERMISSION_REQUIRED)
                val event = withTimeoutOrNull(minOf(remainingMs, 200L)) { events.receiveCatching() }
                    ?: continue
                if (event.isClosed) {
                    event.exceptionOrNull()?.let { throw it }
                    break
                }
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    throw AssistantException(AssistantIssue.PERMISSION_REQUIRED)
                emit(event.getOrThrow())
            }
        } catch (e: SecurityException) {
            throw AssistantException(AssistantIssue.PERMISSION_REQUIRED)
        } catch (e: UnsupportedOperationException) {
            throw AssistantException(AssistantIssue.SPEECH_UNAVAILABLE)
        } finally {
            events.cancel()
            // Quarantine the shared lease if vendor teardown throws; never let a
            // new AudioRecord/recognizer start while cleanup is uncertain.
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                recognizer?.let { r ->
                    try { r.cancel() } finally { r.destroy() }
                }
                lease.close()
            }
        }
    }

    /** Explicit user action only. Service may schedule a download instead of completing now. */
    suspend fun prepareLanguage(languageTag: String, userApproved: Boolean): ProviderResult<Unit> {
        if (!userApproved) return ProviderResult.Unavailable(AssistantIssue.CONSENT_REQUIRED.name)
        val language = speechLanguage(languageTag)
            ?: return ProviderResult.Unavailable(AssistantIssue.LANGUAGE_UNSUPPORTED.name)
        val lease = gate.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)
            ?: return ProviderResult.Unavailable(AssistantIssue.MIC_BUSY.name)
        var recognizer: SpeechRecognizer? = null
        val result = CompletableDeferred<ProviderResult<Unit>>()
        return try {
            withContext(Dispatchers.Main.immediate) {
                val r = create()
                recognizer = r
                r.triggerModelDownload(intent(language), app.mainExecutor, object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) = Unit
                    override fun onSuccess() { result.complete(ProviderResult.Success(Unit, DataOrigin.DEVICE)) }
                    override fun onScheduled() {
                        result.complete(ProviderResult.Unavailable(AssistantIssue.MODEL_MISSING.name))
                    }
                    override fun onError(error: Int) {
                        result.complete(ProviderResult.Failure(issueFor(error).name))
                    }
                })
            }
            withTimeoutOrNull(120_000) { result.await() }
                ?: ProviderResult.Unavailable(AssistantIssue.TIMEOUT.name)
        } catch (e: CancellationException) { throw e }
        catch (e: AssistantException) { ProviderResult.Unavailable(e.issue.name) }
        catch (_: Exception) { ProviderResult.Failure(AssistantIssue.SERVICE_ERROR.name) }
        finally {
            result.cancel()
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                recognizer?.destroy()
                lease.close()
            }
        }
    }

    private fun issueFor(error: Int) = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> AssistantIssue.PERMISSION_REQUIRED
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> AssistantIssue.MIC_BUSY
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> AssistantIssue.LANGUAGE_UNSUPPORTED
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> AssistantIssue.MODEL_MISSING
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> AssistantIssue.NO_SPEECH
        SpeechRecognizer.ERROR_AUDIO -> AssistantIssue.AUDIO_ERROR
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> AssistantIssue.NETWORK_UNAVAILABLE
        else -> AssistantIssue.SERVICE_ERROR
    }
}
