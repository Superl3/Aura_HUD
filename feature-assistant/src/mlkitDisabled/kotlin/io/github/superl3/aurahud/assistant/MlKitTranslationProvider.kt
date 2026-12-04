package io.github.superl3.aurahud.assistant

import io.github.superl3.aurahud.contract.*

/** Default Puck build contains no ML Kit SDK; XR eligibility is unconfirmed. */
class MlKitTranslationProvider : TranslationProvider {
    suspend fun prepareKoreanModel(userApproved: Boolean): ProviderResult<Unit> =
        ProviderResult.Unavailable(if (!userApproved) AssistantIssue.CONSENT_REQUIRED.name
            else AssistantIssue.TRANSLATION_NOT_APPROVED.name)

    override suspend fun translate(text: String, sourceLanguageTag: String?, targetLanguageTag: String):
        ProviderResult<TranslationData> =
        ProviderResult.Unavailable(AssistantIssue.TRANSLATION_NOT_APPROVED.name)
}
