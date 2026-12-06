package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*

/** Live integration boundary; null ports are explicit initialization failures/pending adapters.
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
        FeatureId.NOTIFICATIONS -> FeatureCapability(
            if (companion != null) Availability.UNKNOWN else Availability.UNAVAILABLE, DataOrigin.DEVICE,
            if (companion != null) "PAIRING_OR_SNAPSHOT_REQUIRED" else "AUTHENTICATED_TRANSPORT_INIT_FAILED")
        FeatureId.VOICE, FeatureId.CONVERSATE -> FeatureCapability(
            if (hardware != null) Availability.UNKNOWN else Availability.UNAVAILABLE,
            DataOrigin.DEVICE, if (hardware != null) "EXPLICIT_MIC_CONSENT_REQUIRED" else "SHARED_CAPTURE_INIT_FAILED")
        FeatureId.TRANSLATION -> FeatureCapability(Availability.UNAVAILABLE,
            DataOrigin.DEVICE, "TRANSLATION_NOT_APPROVED")
        FeatureId.ASSISTANT -> FeatureCapability(Availability.UNKNOWN, DataOrigin.DEVICE,
            "TYPED_REQUEST_REQUIRES_CONSENT_CREDENTIAL_NETWORK")
    }
}
