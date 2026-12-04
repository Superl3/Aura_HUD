package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.ProviderResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationDisabledTest {
    @Test fun defaultProviderDoesNotDownloadOrTranslate() = runTest {
        val provider = MlKitTranslationProvider()
        assertEquals(ProviderResult.Unavailable("CONSENT_REQUIRED"), provider.prepareKoreanModel(false))
        assertEquals(ProviderResult.Unavailable("TRANSLATION_NOT_APPROVED"), provider.prepareKoreanModel(true))
        assertEquals(ProviderResult.Unavailable("TRANSLATION_NOT_APPROVED"),
            provider.translate("synthetic", "en-US", "ko-KR"))
    }
}
