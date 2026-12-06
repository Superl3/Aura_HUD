package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.utility.UtilityController
import io.github.superl3.aurahud.utility.UtilityText

/** Main-thread confined. The same instance is injected into B2 and D2 when their adapters are ready.
 * No lifecycle reset: a cancelled producer retains its lease until real cleanup finishes. */
internal object ProcessResources {
    val microphone = MicrophoneArbiter()
}

/** Only authenticated v2 state may supply private HUD content. No v1 subscription exists here. */
internal class CompanionBoundary(private val current: () -> AuthenticatedCompanionState) {
    private var pending: CompanionDelivery<ImportText>? = null
    data class ImportText(val kind: FeatureId, val text: String) {
        init { require(kind == FeatureId.MEMO || kind == FeatureId.TELEPROMPTER) }
        override fun toString() = "ImportText(redacted)"
    }
    fun accepts(snapshot: AuthenticatedCompanionState?) =
        snapshot != null && current().accepts(snapshot) &&
            snapshot.notifications?.all { it.origin == DataOrigin.COMPANION } != false
    fun offer(value: CompanionDelivery<ImportText>): Boolean {
        invalidate()
        if (!current().accepts(value) || value.value.text.length > UtilityText.MAX_TEXT_LENGTH) return false
        pending = value
        return true
    }
    fun invalidate() { if (pending?.let { current().accepts(it) } != true) pending = null }
    fun clear() { pending = null }
    fun preview(): CompanionDelivery<ImportText>? { invalidate(); return pending }
    // Approval must refer to the exact preview, not simply the current pending item.
    fun approve(preview: CompanionDelivery<ImportText>): ImportText? {
        invalidate()
        if (pending !== preview || !current().accepts(preview)) return null
        pending = null
        return preview.value
    }


}

internal fun containsMock(state: HudState): Boolean = when (val c = state.content) {
    is HudContent.Dashboard -> c.data.origin == DataOrigin.MOCK
    is HudContent.Notifications -> c.items.any { it.origin == DataOrigin.MOCK }
    is HudContent.Memo -> c.origin == DataOrigin.MOCK
    is HudContent.Teleprompter -> c.origin == DataOrigin.MOCK
    is HudContent.Transcript -> c.data.origin == DataOrigin.MOCK
    is HudContent.Translation -> c.data.origin == DataOrigin.MOCK
    is HudContent.Assistant -> c.data.origin == DataOrigin.MOCK
    is HudContent.Message -> c.origin == DataOrigin.MOCK
    else -> false
}

/** C owns utility navigation/tick. M owns D lease and intentional-input deadline.
 * All calls occur on the main dispatcher; renderer never receives InputEvent. */
internal class LiveComposition(
    private val utility: UtilityController,
    private val elapsedMillis: () -> Long,
    private val render: (HudState) -> Unit,
    private val companion: CompanionBoundary,
    private val assistantStarted: (FeatureId, HudOwnerLease) -> Unit,
    private val assistantCleared: () -> Unit,
    private val assistantSelected: (HudOwnerLease) -> Unit = {},
    private val assistantInitial: (FeatureId) -> HudContent.Active = { feature ->
        HudContent.Message(if (feature == FeatureId.ASSISTANT) "Open controls to type a question"
            else "Pending shared capture integration", DataOrigin.DEVICE)
    },
    private val ownership: HudFeatureOwnership,
    private val utilityLeaseChanged: (HudOwnerLease?) -> Unit = {}
) {
    val state: HudState get() = ownership.state.value
    val lease: HudOwnerLease get() = ownership.currentLease
    private var foreground = false
    private var assistantDeadline: Long? = null
    private var realtimeDeadline: Long? = null
    val nextTickMillis: Long get() = if (utility.isTeleprompterPlaying) 200 else 500

    fun resume() { foreground = true; hide() }
    fun pause() { foreground = false; hide(); companion.clear(); utility.onStop() }
    fun failure() { pause() }

    fun input(event: InputEvent) {
        if (!foreground || event.source == InputSource.MOCK) return
        if (lease.owner == HudOwner.ASSISTANT) {
            when (event.kind) {
                InputKind.TOGGLE -> hide()
                InputKind.BACK -> endAssistantToMenu()
                InputKind.SELECT -> {
                    if(realtimeDeadline==null) assistantDeadline = elapsedMillis() + 15_000
                    assistantSelected(lease)
                }
                else -> if(realtimeDeadline==null) assistantDeadline = elapsedMillis() + 15_000
            }
            return
        }
        val captured = lease
        val delegated = utility.input(event)
        if (delegated is HudAction.SelectFeature) beginAssistant(delegated.feature)
        else syncUtility(allowWake = event.kind == InputKind.TOGGLE, captured = captured)
    }

    fun openFeature(feature: FeatureId) {
        if (!foreground) return
        if (lease.owner == HudOwner.ASSISTANT) hide()
        if (feature in assistantFeatures) beginAssistant(feature)
        else { utility.select(feature); syncUtility(allowWake = true) }
    }
    /** Explicit bounded realtime approval, no streamed-data or input extension. */
    fun openRealtime(feature:FeatureId) {
        openFeature(feature)
        if(foreground && lease.owner==HudOwner.ASSISTANT) {
            realtimeDeadline=elapsedMillis()+120_000
            assistantDeadline=realtimeDeadline
        }
    }
    fun showQuickMenu() {
        if(!foreground || lease.owner==HudOwner.ASSISTANT) return
        utility.openMenu(); syncUtility(allowWake=true)
    }
    fun showDashboard() {
        if (!foreground) return
        if (lease.owner == HudOwner.ASSISTANT) hide()
        utility.showDashboard(); syncUtility(allowWake = true)
    }
    /** Presentation-only refresh; never wakes, touches input, or extends idle. */
    fun redrawForFeedback() {
        if (!foreground || state.mode == HudMode.HIDDEN) return
        if (lease.owner == HudOwner.UTILITY) syncUtility(captured=lease)
        else if (expired()) hide() else render(state)
    }
    fun tick() {
        if (!foreground || state.mode == HudMode.HIDDEN) return
        if (lease.owner == HudOwner.ASSISTANT) {
            if (expired()) hide()
        } else {
            val captured = lease
            utility.tick(); syncUtility(captured = captured)
        }
    }

    private fun expired() = assistantDeadline?.let { elapsedMillis() >= it } ?: true

    private fun beginAssistant(feature: FeatureId) {
        require(feature in assistantFeatures)
        val old = lease
        val requested = assistantInitial(feature)
        val initial = if (containsMock(HudState(HudMode.ACTIVE, requested)))
            HudContent.Message("Unavailable", DataOrigin.DEVICE) else requested
        val captured = ownership.beginAssistant(feature, initial)
        utilityLeaseChanged(null)
        utility.detachPresentation(old)
        realtimeDeadline=null
        assistantDeadline = elapsedMillis() + 15_000
        render(state)
        assistantStarted(feature, captured)
    }

    fun publishAssistant(captured: HudOwnerLease, content: HudContent.Active): Boolean {
        if (!foreground || captured !== lease || captured.owner != HudOwner.ASSISTANT) return false
        if (expired()) { hide(); return false }
        val next = HudState(HudMode.ACTIVE, content)
        if (containsMock(next) || !ownership.publish(captured, next)) return false
        render(state)
        return true
    }

    private fun endAssistantToMenu() {
        val captured = lease
        val fresh = ownership.returnToUtility(captured, HudState()) ?: return
        render(state)
        assistantDeadline = null
        realtimeDeadline = null
        assistantCleared()
        attachUtility(fresh, HudMode.MENU)
        syncUtility(allowWake = true, captured = fresh)
    }

    private fun attachUtility(fresh: HudOwnerLease, initial: HudMode) {
        check(utility.attachPresentation(fresh, initial))
        utilityLeaseChanged(fresh)
    }

    fun hide() {
        val old = lease
        val fresh = ownership.hide()
        utilityLeaseChanged(null)
        utility.detachPresentation(old)
        assistantDeadline = null
        realtimeDeadline = null
        render(state)
        if (old.owner == HudOwner.ASSISTANT) assistantCleared()
        if (foreground) attachUtility(fresh, HudMode.HIDDEN)
    }

    /** C2 is the only producer of utility presentation. No untagged state replay.
     * A delayed collector must pass its captured lease; read current frame rather
     * than the dequeued value. A failed freshness check clears the HUD immediately. */
    fun syncUtility(allowWake: Boolean = false, captured: HudOwnerLease = lease): Boolean {
        if (!foreground || captured !== lease || captured.owner != HudOwner.UTILITY) return false
        val before = state.mode
        if (!utility.publishCurrent(captured)) {
            if (captured === lease) hide()
            return false
        }
        val frame = utility.currentForRender(captured)
        if (frame == null || frame.state != state || containsMock(frame.state) ||
            !utility.isCurrentPresentation(captured, frame) ||
            (!allowWake && before == HudMode.HIDDEN && frame.state.mode != HudMode.HIDDEN)) {
            if (captured === lease) hide()
            return false
        }
        if (frame.state.mode == HudMode.HIDDEN && before != HudMode.HIDDEN) {
            hide()
            return true
        }
        // No suspension or queued publication between the final C2 check and A.
        if (captured !== lease || !utility.isCurrentPresentation(captured, frame)) {
            if (captured === lease) hide()
            return false
        }
        render(frame.state)
        return true
    }

    /** Every auth change invalidates pending imports, including while D is active. */
    fun companionChanged() {
        companion.invalidate()
        utility.refreshCompanion()
        if (lease.owner == HudOwner.UTILITY) syncUtility()
    }

    private companion object {
        val assistantFeatures = setOf(FeatureId.VOICE, FeatureId.TRANSLATION,
            FeatureId.CONVERSATE, FeatureId.ASSISTANT)
    }
}
