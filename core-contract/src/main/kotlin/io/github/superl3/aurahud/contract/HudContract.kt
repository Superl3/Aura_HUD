package io.github.superl3.aurahud.contract

/** MOCK is synthetic, DEVICE is locally acquired, COMPANION is received from paired phone. */
enum class DataOrigin { MOCK, DEVICE, COMPANION, REMOTE_SERVICE }
enum class HudMode { HIDDEN, DASHBOARD, MENU, ACTIVE }
enum class FeatureId { NOTIFICATIONS, MEMO, TELEPROMPTER, VOICE, TRANSLATION, CONVERSATE, ASSISTANT }

data class NotificationData(
    val id: String,
    val appLabel: String,
    val title: String,
    val body: String?,
    val postedAtEpochMillis: Long,
    val origin: DataOrigin
)
data class DashboardData(
    val timestampEpochMillis: Long,
    val batteryPercent: Int?,
    val notificationCount: Int?,
    val origin: DataOrigin
) {
    init {
        require(batteryPercent == null || batteryPercent in 0..100)
        require(notificationCount == null || notificationCount >= 0)
    }
}
data class TranscriptData(
    val text: String,
    val languageTag: String,
    val isFinal: Boolean,
    val origin: DataOrigin
)
data class TranslationData(
    val text: String, val sourceLanguageTag: String?, val targetLanguageTag: String,
    val origin: DataOrigin
)
data class AssistantResponse(val text: String, val origin: DataOrigin)

sealed interface HudContent {
    data object None : HudContent
    data class Dashboard(val data: DashboardData) : HudContent
    /** Utility/M owns circular menu ordering. The first item is selected; an empty list has no selection. */
    data class Menu(val items: List<FeatureId> = FeatureId.entries.toList()) : HudContent {
        val selectedFeature: FeatureId? get() = items.firstOrNull()
    }
    sealed interface Active : HudContent
    data class Notifications(val items: List<NotificationData>) : Active
    data class Memo(val text: String, val origin: DataOrigin) : Active
    /** Already paginated display text (including any footer); position is the zero-based page index.
     * Render text verbatim. Position must never be used as a character offset. */
    data class Teleprompter(val text: String, val position: Int, val origin: DataOrigin) : Active
    data class Transcript(val data: TranscriptData) : Active
    data class Translation(val data: TranslationData) : Active
    data class Assistant(val data: AssistantResponse) : Active
    data class Message(val text: String, val origin: DataOrigin) : Active
}

data class HudState(
    val mode: HudMode = HudMode.HIDDEN,
    val content: HudContent = HudContent.None
) {
    init {
        require(when (mode) {
            HudMode.HIDDEN -> content == HudContent.None
            HudMode.DASHBOARD -> content is HudContent.Dashboard
            HudMode.MENU -> content is HudContent.Menu
            HudMode.ACTIVE -> content is HudContent.Active
        })
    }
}

/** Semantic requests, not renderer-owned navigation. M dispatches once; the reducer is bootstrap-only. */
sealed interface HudAction {
    data object Hide : HudAction
    data class ShowDashboard(val data: DashboardData) : HudAction
    data object OpenMenu : HudAction
    data class ShowContent(val content: HudContent.Active) : HudAction
    data class Toggle(val dashboard: DashboardData) : HudAction
    /** Feature requests are handled by app composition, not the pure reducer. */
    data class SelectFeature(val feature: FeatureId) : HudAction
}

fun HudState.reduce(action: HudAction): HudState = when (action) {
    HudAction.Hide -> HudState()
    is HudAction.ShowDashboard -> HudState(HudMode.DASHBOARD, HudContent.Dashboard(action.data))
    HudAction.OpenMenu -> HudState(HudMode.MENU, HudContent.Menu())
    is HudAction.ShowContent -> HudState(HudMode.ACTIVE, action.content)
    is HudAction.Toggle -> if (mode == HudMode.HIDDEN)
        HudState(HudMode.DASHBOARD, HudContent.Dashboard(action.dashboard)) else HudState()
    is HudAction.SelectFeature -> this
}

enum class InputSource { PUCK_TOUCHPAD, HAND_TRACKING, HEAD_GESTURE, KEYBOARD, VOICE, MOCK }
enum class InputKind { TOGGLE, SELECT, BACK, NEXT, PREVIOUS, LONG_PRESS, SWIPE_UP, SWIPE_DOWN }
/** Local elapsed-realtime nanoseconds for live events. Never compare with XR time or a remote clock. */
data class InputEvent(val source: InputSource, val kind: InputKind, val monotonicNanos: Long)
