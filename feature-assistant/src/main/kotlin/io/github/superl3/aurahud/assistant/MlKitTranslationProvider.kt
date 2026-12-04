package io.github.superl3.aurahud.assistant

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** No automatic model download and no cloud translation fallback. English is built in. */
class MlKitTranslationProvider : TranslationProvider {
    private fun language(tag: String): String? = when (speechLanguage(tag)) {
        "ko-KR" -> TranslateLanguage.KOREAN
        "en-US" -> TranslateLanguage.ENGLISH
        else -> null
    }
    private fun koreanModel() = TranslateRemoteModel.Builder(TranslateLanguage.KOREAN).build()

    suspend fun prepareKoreanModel(userApproved: Boolean): ProviderResult<Unit> {
        if (!userApproved) return ProviderResult.Unavailable(AssistantIssue.CONSENT_REQUIRED.name)
        return try {
            withTimeoutOrNull(120_000) {
                RemoteModelManager.getInstance().download(koreanModel(),
                    DownloadConditions.Builder().requireWifi().build()).awaitTask()
                ProviderResult.Success(Unit, DataOrigin.DEVICE)
            } ?: ProviderResult.Unavailable(AssistantIssue.TIMEOUT.name)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ProviderResult.Failure(AssistantIssue.MODEL_MISSING.name) }
    }

    override suspend fun translate(text: String, sourceLanguageTag: String?, targetLanguageTag: String):
        ProviderResult<TranslationData> {
        if (text.isBlank() || text.length > 2000)
            return ProviderResult.Unavailable(AssistantIssue.EMPTY_INPUT.name)
        val source = sourceLanguageTag?.let(::language)
            ?: return ProviderResult.Unavailable(if (sourceLanguageTag == null)
                AssistantIssue.SOURCE_LANGUAGE_REQUIRED.name else AssistantIssue.LANGUAGE_UNSUPPORTED.name)
        val target = language(targetLanguageTag)
            ?: return ProviderResult.Unavailable(AssistantIssue.LANGUAGE_UNSUPPORTED.name)
        if (source == target) return ProviderResult.Success(
            TranslationData(text, sourceLanguageTag, targetLanguageTag, DataOrigin.DEVICE), DataOrigin.DEVICE)
        return try {
            withTimeoutOrNull(15_000) {
                if (!RemoteModelManager.getInstance().isModelDownloaded(koreanModel()).awaitTask())
                    return@withTimeoutOrNull ProviderResult.Unavailable(AssistantIssue.MODEL_MISSING.name)
                val translator = Translation.getClient(TranslatorOptions.Builder()
                    .setSourceLanguage(source).setTargetLanguage(target).build())
                try {
                    val translated = translator.translate(text).awaitTask()
                    ProviderResult.Success(TranslationData(translated, sourceLanguageTag,
                        targetLanguageTag, DataOrigin.DEVICE), DataOrigin.DEVICE)
                } finally { translator.close() }
            } ?: ProviderResult.Unavailable(AssistantIssue.TIMEOUT.name)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ProviderResult.Failure(AssistantIssue.SERVICE_ERROR.name) }
    }
}

/** Cancellation drops late results; ML Kit Task has no general cancellation API. */
private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (continuation.isActive) {
            when {
                task.isCanceled -> continuation.cancel()
                task.isSuccessful -> continuation.resume(task.result)
                else -> continuation.resumeWithException(
                    task.exception ?: AssistantException(AssistantIssue.SERVICE_ERROR))
            }
        }
    }
}
