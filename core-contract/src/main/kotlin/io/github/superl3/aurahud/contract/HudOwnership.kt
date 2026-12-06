package io.github.superl3.aurahud.contract

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HudOwner { UTILITY, ASSISTANT }

/** Identity token, local to this composition. Capture at work/collection start, never relabel old emissions. */
class HudOwnerLease internal constructor(val owner: HudOwner, val feature: FeatureId? = null)

/**
 * Main-thread confined. M owns this arbiter; C owns utility input/menu/idle; A renders only.
 * Switching feature, hiding or stopping revokes the previous lease before publishing the new state.
 * No replay of C's prior visible state on assistant exit: M resets C and supplies an explicit return state.
 */
class HudFeatureOwnership {
    private val mutable = MutableStateFlow(HudState())
    val state = mutable.asStateFlow()
    var currentLease = HudOwnerLease(HudOwner.UTILITY)
        private set

    fun beginAssistant(feature: FeatureId, initial: HudContent.Active): HudOwnerLease {
        require(feature in assistantFeatures && assistantContent(initial))
        currentLease = HudOwnerLease(HudOwner.ASSISTANT, feature)
        mutable.value = HudState(HudMode.ACTIVE, initial)
        return currentLease
    }

    fun publish(lease: HudOwnerLease, next: HudState): Boolean {
        if (lease !== currentLease) return false
        if (lease.owner == HudOwner.ASSISTANT) {
            if (next.mode != HudMode.ACTIVE || !assistantContent(next.content)) return false
        } else if (!utilityContent(next)) return false
        mutable.value = next
        return true
    }

    fun returnToUtility(lease: HudOwnerLease, next: HudState = HudState()): HudOwnerLease? {
        if (lease !== currentLease || lease.owner != HudOwner.ASSISTANT) return null
        require(utilityContent(next))
        return replaceUtility(next)
    }

    /** Lifecycle/explicit hide/idle expiry: revoke D first and clear displayed payload. */
    fun hide(): HudOwnerLease = replaceUtility(HudState())

    private fun replaceUtility(next: HudState): HudOwnerLease {
        currentLease = HudOwnerLease(HudOwner.UTILITY)
        mutable.value = next
        return currentLease
    }

    private fun utilityContent(state: HudState) = state.mode != HudMode.ACTIVE ||
        state.content is HudContent.Notifications || state.content is HudContent.Memo ||
        state.content is HudContent.Teleprompter || state.content is HudContent.Message

    private fun assistantContent(content: HudContent) = content is HudContent.Transcript ||
        content is HudContent.Translation || content is HudContent.Assistant || content is HudContent.Message

    private companion object {
        val assistantFeatures = setOf(FeatureId.VOICE, FeatureId.TRANSLATION, FeatureId.CONVERSATE, FeatureId.ASSISTANT)
    }
}

/** Runtime availability, not evidence that a feature was tested on a real device. */
data class FeatureCapability(val availability: Availability, val origin: DataOrigin, val reasonCode: String? = null)
