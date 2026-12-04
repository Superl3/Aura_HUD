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

    fun safeState(next: HudState, observed: AuthenticatedCompanionState?): HudState {
        val content = next.content
        val snapshotItems = observed?.notifications
        if (containsMock(next)) return HudState()
        return when (content) {
            is HudContent.Dashboard -> {
                val data = content.data
                val count = if (accepts(observed)) observed?.notifications?.size else null
                // C's wall time and battery are local. Do not trust a remote count.
                next.copy(content = HudContent.Dashboard(data.copy(notificationCount = count,
                    origin = if (count != null) DataOrigin.COMPANION else DataOrigin.DEVICE)))
            }
            is HudContent.Notifications -> if (accepts(observed) && snapshotItems != null &&
                content.items.all { it.origin == DataOrigin.COMPANION && snapshotItems.any { n -> n.id == it.id } })
                next else unavailable()
            is HudContent.Message -> if (content.origin == DataOrigin.COMPANION && !accepts(observed))
                unavailable() else next
            // Imported text becomes local only after explicit approval and generation recheck.
            is HudContent.Memo -> if (content.origin == DataOrigin.COMPANION) unavailable() else next
            is HudContent.Teleprompter -> if (content.origin == DataOrigin.COMPANION) unavailable() else next
            else -> next
        }
    }
    private fun unavailable() = HudState(HudMode.ACTIVE,
        HudContent.Message("Phone data unavailable / 휴대폰 데이터 없음", DataOrigin.DEVICE))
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
            else "Unavailable: shared capture not connected", DataOrigin.DEVICE)
    }
) {
    private val ownership = HudFeatureOwnership()
    val state: HudState get() = ownership.state.value
    val lease: HudOwnerLease get() = ownership.currentLease
    private var foreground = false
    private var assistantDeadline: Long? = null
    private var visibleSnapshot: AuthenticatedCompanionState? = null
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
                    assistantDeadline = elapsedMillis() + 15_000
                    assistantSelected(lease)
                }
                else -> assistantDeadline = elapsedMillis() + 15_000
            }
            return
        }
        val delegated = utility.input(event)
        if (delegated is HudAction.SelectFeature) beginAssistant(delegated.feature)
        else syncUtility(allowWake = event.kind == InputKind.TOGGLE)
    }

    // Explicit buttons in the Home Space controls; never called from data collectors.
    fun openFeature(feature: FeatureId) {
        if (!foreground) return
        if (lease.owner == HudOwner.ASSISTANT) hide()
        if (feature in assistantFeatures) beginAssistant(feature)
        else { utility.select(feature); syncUtility(allowWake = true) }
    }
    fun showDashboard() {
        if (!foreground) return
        if (lease.owner == HudOwner.ASSISTANT) hide()
        utility.showDashboard(); syncUtility(allowWake = true)
    }
    fun tick() {
        if (!foreground || state.mode == HudMode.HIDDEN) return
        if (lease.owner == HudOwner.ASSISTANT) {
            if (expired()) hide()
        } else {
            utility.tick(); syncUtility()
        }
    }

    private fun expired() = assistantDeadline?.let { elapsedMillis() >= it } ?: true

    private fun beginAssistant(feature: FeatureId) {
        require(feature in assistantFeatures)
        utility.hide() // stop playback and suspend the utility display
        visibleSnapshot = null
        val requested = assistantInitial(feature)
        val initial = if (containsMock(HudState(HudMode.ACTIVE, requested)))
            HudContent.Message("Unavailable", DataOrigin.DEVICE) else requested
        val captured = ownership.beginAssistant(feature, initial)
        assistantDeadline = elapsedMillis() + 15_000
        render(state)
        assistantStarted(feature, captured)
    }

    fun publishAssistant(captured: HudOwnerLease, content: HudContent.Active): Boolean {
        if (!foreground || captured !== lease || captured.owner != HudOwner.ASSISTANT) return false
        if (expired()) { hide(); return false }
        val next = HudState(HudMode.ACTIVE, content)
        if (containsMock(next)) return false
        if (!ownership.publish(captured, next)) return false
        render(state)
        return true
    }

    private fun endAssistantToMenu() {
        val captured = lease
        if (ownership.returnToUtility(captured, HudState()) == null) return
        // Revoke before cancel/clear; no queued result can acquire the new utility lease.
        render(state)
        assistantDeadline = null
        assistantCleared()
        utility.hide()
        utility.openMenu()
        syncUtility(allowWake = true)
    }

    fun hide() {
        val wasAssistant = lease.owner == HudOwner.ASSISTANT
        ownership.hide()
        visibleSnapshot = null
        assistantDeadline = null
        render(state)
        if (wasAssistant) assistantCleared()
        utility.hide()
    }

    /** Legacy C adapter is synchronous. C2 must attach the observed auth snapshot to each
     * async emission at creation; never infer its identity from current connection. */
    fun syncUtility(allowWake: Boolean = false, captured: HudOwnerLease = lease) =
        publishUtility(captured, utility.state.value, null, allowWake)

    fun publishUtility(captured: HudOwnerLease, next: HudState,
        observed: AuthenticatedCompanionState?, allowWake: Boolean = false): Boolean {
        if (!foreground || captured !== lease || captured.owner != HudOwner.UTILITY) return false
        if (state.mode == HudMode.HIDDEN && next.mode != HudMode.HIDDEN && !allowWake) return false
        if (next.mode == HudMode.HIDDEN || containsMock(next)) { hide(); return true }
        val safe = companion.safeState(next, observed)
        if (!ownership.publish(captured, safe)) return false
        visibleSnapshot = observed?.takeIf { companion.accepts(it) }
        // Check again at actual renderer publication, not only at collector dequeue.
        val final = companion.safeState(safe, visibleSnapshot)
        if (final != safe) ownership.publish(captured, final)
        render(state)
        return true
    }

    /** Call for every authenticatedState update even when D owns the HUD. */
    fun companionChanged() {
        companion.invalidate()
        if (lease.owner != HudOwner.UTILITY) return
        val observed = visibleSnapshot ?: return
        if (!companion.accepts(observed)) {
            visibleSnapshot = null
            val safe = companion.safeState(state, null)
            ownership.publish(lease, safe)
            render(state)
        }
    }

    private companion object {
        val assistantFeatures = setOf(FeatureId.VOICE, FeatureId.TRANSLATION,
            FeatureId.CONVERSATE, FeatureId.ASSISTANT)
    }
}
