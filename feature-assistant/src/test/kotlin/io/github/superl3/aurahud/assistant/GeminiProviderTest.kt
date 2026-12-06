package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.net.URL
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

@OptIn(ExperimentalCoroutinesApi::class)
class GeminiProviderTest {
    @Test fun noKeyOrNetworkNeverCallsTransport() = runTest {
        val settings = SessionGeminiSettings()
        var calls = 0
        val transport = GeminiTransport { _, _, _ ->
            calls++
            ProviderResult.Failure("SERVICE_ERROR")
        }
        val provider = GeminiAssistantProvider(settings, { false }, transport)
        assertEquals(ProviderResult.Unavailable("CLOUD_CONSENT_REQUIRED"), provider.respond("test", "en"))
        assertEquals(ProviderResult.Unavailable("CLOUD_CONSENT_REQUIRED"), provider.respondApproved("test", "en", false))
        assertEquals(ProviderResult.Unavailable("API_KEY_REQUIRED"), provider.respondApproved("test", "en", true))
        assertFalse(settings.configure("test-model", "synthetic-test-only", false))
        assertTrue(settings.configure("test-model", "synthetic-test-only", true))
        assertEquals(ProviderResult.Unavailable("NETWORK_UNAVAILABLE"), provider.respondApproved("test", "en", true))
        settings.clear()
        assertFalse(settings.isConfigured())
        assertEquals(0, calls)
    }

    @Test fun cancellationPropagates() = runTest {
        val settings = SessionGeminiSettings()
        settings.configure("test-model", "synthetic-test-only", true)
        var released = false
        val provider = GeminiAssistantProvider(settings, { true }, GeminiTransport { _, _, _ ->
            try { awaitCancellation() } finally { released = true }
        })
        val job = launch { provider.respondApproved("test", "en", true) }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(released)
    }

    @Test fun invalidModelCannotChangeEndpoint() {
        val settings = SessionGeminiSettings()
        assertFalse(settings.configure("../other", "synthetic-test-only", true))
        assertFalse(settings.isConfigured())
    }

    @Test fun modelSpecificThinkingAndCloudErrors() {
        assertEquals(0,geminiGenerationConfig("gemini-2.5-flash").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        assertEquals(128,geminiGenerationConfig("gemini-2.5-pro").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        assertEquals("minimal",geminiGenerationConfig("gemini-3.6-flash").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertFalse(geminiGenerationConfig("test-model").has("thinkingConfig"))
        assertEquals(512,geminiGenerationConfig("gemini-2.5-pro").getInt("maxOutputTokens"))
        assertEquals(ProviderResult.Unavailable("CLOUD_MODEL_MISSING"),geminiHttpIssue(404))
        assertEquals(ProviderResult.Unavailable("RATE_LIMIT"),geminiHttpIssue(429))
        assertEquals(ProviderResult.Unavailable("BILLING_REQUIRED"),geminiHttpIssue(402))
        assertEquals(ProviderResult.Unavailable("API_KEY_REQUIRED"),geminiHttpIssue(401))
    }

    private class HttpEdge(url:URL,val status:Int,val json:String):HttpsURLConnection(url) {
        val body=ByteArrayOutputStream()
        var readBody=false
        var disconnected=false
        override fun getResponseCode()=status
        override fun getOutputStream()=body
        override fun getInputStream():ByteArrayInputStream {
            readBody=true
            return ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        }
        override fun getErrorStream():java.io.InputStream = error("must not read private error body")
        override fun connect()=Unit
        override fun disconnect(){ disconnected=true }
        override fun usingProxy()=false
        override fun getCipherSuite()="SYNTHETIC"
        override fun getLocalCertificates():Array<Certificate>?=null
        override fun getServerCertificates():Array<Certificate>?=null
    }

    @Test fun actualHttpTransportUsesFixedEndpointThinkingAndSanitizedErrors()=runBlocking {
        val key=SessionGeminiSettings.Credential("gemini-2.5-flash","synthetic-only")
        for((status,issue) in listOf(400 to "CLOUD_CONFIGURATION",404 to "CLOUD_MODEL_MISSING",429 to "RATE_LIMIT",402 to "BILLING_REQUIRED")) {
            lateinit var edge:HttpEdge
            val provider=GeminiHttpTransport { url ->
                assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",url.toString())
                HttpEdge(url,status,"PRIVATE_SYNTHETIC").also { edge=it }
            }
            assertEquals(ProviderResult.Unavailable(issue),provider.generate(key,"synthetic question","en-US"))
            assertFalse(edge.readBody)
            assertTrue(edge.disconnected)
            val config=JSONObject(edge.body.toString("UTF-8")).getJSONObject("generationConfig")
            assertEquals(512,config.getInt("maxOutputTokens"))
            assertEquals(0,config.getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        }
        val empty=GeminiHttpTransport { url -> HttpEdge(url,200,
            """{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"thought":true,"text":"private thought"}]}}]}""") }
        assertEquals(ProviderResult.Failure("OUTPUT_LIMIT"),empty.generate(key,"synthetic question","en-US"))
    }

    @Test fun gemini400DoesNotPretendKeyOrConfigurationIsKnown() {
        val state=AssistantState(issue=AssistantIssue.CLOUD_CONFIGURATION)
        fun message(lang:String)=(state.hudAction(lang) as HudAction.ShowContent).content as HudContent.Message
        assertTrue(message("en").text.contains("key or configuration"))
        assertTrue(message("ko").text.contains("\ud0a4 \ub610\ub294 \uc124\uc815"))
    }
}
