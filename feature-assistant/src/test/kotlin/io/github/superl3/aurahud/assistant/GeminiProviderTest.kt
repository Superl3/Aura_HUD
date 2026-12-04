package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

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
}
