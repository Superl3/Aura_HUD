package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*

/** The only future live integration boundary. Base M0 does not supply B2/E2/D2 yet.
 * A2 receives nativeTracking directly, not another managed Session.
 * B2 and D2 must receive exactly microphone, not a second gate or raw source. */
internal class ProductionBindings(
    val microphone: MicrophoneArbiter = ProcessResources.microphone,
    val hardware: HardwareProvider? = null,
    val nativeTracking: NativeTrackingSink? = null,
    val companion: AuthenticatedCompanionTransport? = null
) {
    fun authenticatedState(): AuthenticatedCompanionState =
        companion?.authenticatedState?.value ?: AuthenticatedCompanionState()

    fun capability(feature: FeatureId): FeatureCapability = when (feature) {
        FeatureId.MEMO, FeatureId.TELEPROMPTER ->
            FeatureCapability(Availability.AVAILABLE, DataOrigin.DEVICE)
        FeatureId.NOTIFICATIONS -> FeatureCapability(Availability.UNAVAILABLE, DataOrigin.DEVICE,
            "AUTHENTICATED_SNAPSHOT_ADAPTER_REQUIRED")
        FeatureId.VOICE, FeatureId.CONVERSATE -> FeatureCapability(Availability.UNAVAILABLE,
            DataOrigin.DEVICE, "SHARED_MIC_PROVIDER_REQUIRED")
        FeatureId.TRANSLATION -> FeatureCapability(Availability.UNAVAILABLE,
            DataOrigin.DEVICE, "TRANSLATION_NOT_APPROVED")
        FeatureId.ASSISTANT -> FeatureCapability(Availability.UNKNOWN, DataOrigin.DEVICE,
            "TYPED_REQUEST_REQUIRES_CONSENT_CREDENTIAL_NETWORK")
    }
}
