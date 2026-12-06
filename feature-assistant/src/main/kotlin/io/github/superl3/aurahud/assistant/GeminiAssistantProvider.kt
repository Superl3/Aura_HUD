package io.github.superl3.aurahud.assistant

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Personal BYOK session only. Nothing persisted, no bundled keys, no arbitrary endpoints.
 * M must provide a masked local input and clear it on background/exit/revocation.
 * Distributed production deployments should use an authenticated backend instead.
 */
class SessionGeminiSettings {
    internal class Credential(val model: String, val key: String)
    private var credential: Credential? = null

    @Synchronized
    fun configure(model: String, apiKey: String, userApproved: Boolean): Boolean {
        credential = null
        if (!userApproved || !model.matches(Regex("[A-Za-z0-9._-]{1,100}")) ||
            apiKey.length !in 1..512 || apiKey.any { it.code !in 33..126 }) return false
        credential = Credential(model, apiKey)
        return true
    }

    @Synchronized fun clear() { credential = null }
    @Synchronized fun isConfigured(): Boolean = credential != null
    @Synchronized internal fun snapshot(): Credential? = credential
}

internal fun interface GeminiTransport {
    suspend fun generate(credential: SessionGeminiSettings.Credential, prompt: String,
        languageTag: String): ProviderResult<AssistantResponse>
}

/** Direct common-contract calls fail closed. Each send requires separate text approval. */
class GeminiAssistantProvider internal constructor(
    private val settings: SessionGeminiSettings,
    private val networkAvailable: () -> Boolean,
    private val transport: GeminiTransport
) : AssistantProvider {
    constructor(settings: SessionGeminiSettings, networkAvailable: () -> Boolean) :
        this(settings, networkAvailable, GeminiHttpTransport())

    override suspend fun respond(prompt: String, languageTag: String): ProviderResult<AssistantResponse> =
        ProviderResult.Unavailable(AssistantIssue.CLOUD_CONSENT_REQUIRED.name)

    suspend fun respondApproved(prompt: String, languageTag: String, userApproved: Boolean):
        ProviderResult<AssistantResponse> {
        if (!userApproved) return ProviderResult.Unavailable(AssistantIssue.CLOUD_CONSENT_REQUIRED.name)
        if (prompt.isBlank() || prompt.length > 6000)
            return ProviderResult.Unavailable(AssistantIssue.EMPTY_INPUT.name)
        val language = speechLanguage(languageTag)
            ?: return ProviderResult.Unavailable(AssistantIssue.LANGUAGE_UNSUPPORTED.name)
        val credential = settings.snapshot()
            ?: return ProviderResult.Unavailable(AssistantIssue.API_KEY_REQUIRED.name)
        if (!runCatching(networkAvailable).getOrDefault(false))
            return ProviderResult.Unavailable(AssistantIssue.NETWORK_UNAVAILABLE.name)
        return try {
            withTimeoutOrNull(25_000) { transport.generate(credential, prompt, language) }
                ?: ProviderResult.Unavailable(AssistantIssue.TIMEOUT.name)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ProviderResult.Failure(AssistantIssue.SERVICE_ERROR.name) }
    }
}

/** Normal TLS validation, fixed host, no redirect or retry, bounded response, no payload logs. */
internal class GeminiHttpTransport(
    private val open:(URL)->HttpsURLConnection = { it.openConnection() as HttpsURLConnection }
) : GeminiTransport {
    override suspend fun generate(credential: SessionGeminiSettings.Credential, prompt: String,
        languageTag: String): ProviderResult<AssistantResponse> = runInterruptible(Dispatchers.IO) {
        val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/" +
            credential.model + ":generateContent")
        val connection = try { open(endpoint) }
            catch (_: java.io.IOException) {
                return@runInterruptible ProviderResult.Unavailable(AssistantIssue.NETWORK_UNAVAILABLE.name)
            }
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.doOutput = true
            connection.useCaches = false
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", credential.key)
            val instructions = if (languageTag == "ko-KR")
                "Answer in Korean. Use at most two short sentences suitable for a HUD."
                else "Answer in English. Use at most two short sentences suitable for a HUD."
            fun textPart(text: String) = JSONArray().put(JSONObject().put("text", text))
            val json = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", textPart(instructions)))
                .put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", textPart(prompt))))
                .put("generationConfig", geminiGenerationConfig(credential.model))
            val request = json.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(request.size)
            connection.outputStream.use { it.write(request) }
            val status = connection.responseCode
            if (status !in 200..299) {
                // Never read/log service error body, which may echo private input.
                return@runInterruptible geminiHttpIssue(status)
            }
            val bytes = connection.inputStream.use { stream ->
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val n = stream.read(chunk)
                    if (n < 0) break
                    if (out.size() + n > 65_536)
                        throw AssistantException(AssistantIssue.SERVICE_ERROR)
                    out.write(chunk, 0, n)
                }
                out.toByteArray()
            }
            val candidate = JSONObject(String(bytes, Charsets.UTF_8))
                .optJSONArray("candidates")?.optJSONObject(0)
            val reason = candidate?.optString("finishReason").orEmpty()
            if (reason !in setOf("", "STOP", "MAX_TOKENS"))
                return@runInterruptible ProviderResult.Failure(
                    if(reason in setOf("SAFETY","RECITATION","BLOCKLIST","PROHIBITED_CONTENT","SPII"))
                        AssistantIssue.CONTENT_BLOCKED.name else AssistantIssue.SERVICE_ERROR.name)
            val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            val answer = buildString {
                if (parts != null) for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (!part.optBoolean("thought", false)) append(part.optString("text", ""))
                }
            }.trim()
            if (answer.isBlank()) ProviderResult.Failure(
                if(reason=="MAX_TOKENS") AssistantIssue.OUTPUT_LIMIT.name else AssistantIssue.SERVICE_ERROR.name)
            else ProviderResult.Success(AssistantResponse(shortHudText(answer), DataOrigin.REMOTE_SERVICE),
                DataOrigin.REMOTE_SERVICE)
        } catch (_: java.net.SocketTimeoutException) {
            ProviderResult.Unavailable(AssistantIssue.TIMEOUT.name)
        } catch (_: java.io.IOException) {
            ProviderResult.Unavailable(AssistantIssue.NETWORK_UNAVAILABLE.name)
        } finally { connection.disconnect() }
    }
}

/** The operator still chooses the approved model. No fallback or automatic retry.
 * Only send model-specific fields for known compatible model families. */
internal fun geminiGenerationConfig(model:String):JSONObject {
    val config=JSONObject().put("maxOutputTokens",512)
    val thinking=when {
        model=="gemini-2.5-flash" || model=="gemini-2.5-flash-lite" ->
            JSONObject().put("thinkingBudget",0)
        model=="gemini-2.5-pro" -> JSONObject().put("thinkingBudget",128)
        model in setOf("gemini-3.6-flash","gemini-3.5-flash","gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite","gemini-3-flash-preview") -> JSONObject().put("thinkingLevel","minimal")
        model in setOf("gemini-3.1-pro-preview","gemini-3-pro-preview") ->
            JSONObject().put("thinkingLevel","low")
        else -> null
    }
    if(thinking!=null) config.put("thinkingConfig",thinking)
    return config
}

internal fun geminiHttpIssue(status:Int):ProviderResult<AssistantResponse> = when(status) {
    401,403 -> ProviderResult.Unavailable(AssistantIssue.API_KEY_REQUIRED.name)
    404 -> ProviderResult.Unavailable(AssistantIssue.CLOUD_MODEL_MISSING.name)
    429 -> ProviderResult.Unavailable(AssistantIssue.RATE_LIMIT.name)
    402 -> ProviderResult.Unavailable(AssistantIssue.BILLING_REQUIRED.name)
    400 -> ProviderResult.Unavailable(AssistantIssue.CLOUD_CONFIGURATION.name)
    else -> ProviderResult.Failure(AssistantIssue.SERVICE_ERROR.name)
}

internal fun shortHudText(text: String, max: Int = 240): String {
    if (text.length <= max) return text
    val end = if (Character.isHighSurrogate(text[max - 1])) max - 1 else max
    return text.take(end) + "…"
}

/** ACCESS_NETWORK_STATE must be declared by M. A missing permission fails closed. */
fun validatedNetwork(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
