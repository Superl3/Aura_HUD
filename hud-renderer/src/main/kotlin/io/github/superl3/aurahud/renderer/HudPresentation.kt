package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class HudPosition(val yMeters: Float) { TOP(.13f), CENTER(0f), BOTTOM(-.13f) }
data class HudPlacement(val position: HudPosition = HudPosition.TOP, val scale: Float = 1f) {
    init { require(scale.isFinite() && scale in .65f..1.25f) }
}
internal enum class HudLayout { GLANCE, GRID, NOTIFICATIONS, READING, CAPTION }
internal enum class HudIcon { BELL, NOTE, SCRIPT, MIC, TRANSLATE, CHAT, SPARK, BATTERY, RECORD, TRANSFER, NETWORK }
internal enum class HudRowRole { BODY, SOURCE, TITLE, METRIC }
internal data class HudRow(val text: String, val selected: Boolean = false, val maxLines: Int = 1,
    val icon: HudIcon? = null, val role: HudRowRole = HudRowRole.BODY,
    val feature: FeatureId? = null, val group: Int = 0)
/** Optional presentation-only status, supplied by M. Does not change HUD mode. */
enum class HudFeedbackTone { NEUTRAL, CANDIDATE, RECOGNIZED, UNAVAILABLE }
data class HudGestureFeedback(val label: String = "", val detail: String = "",
    val tone: HudFeedbackTone = HudFeedbackTone.NEUTRAL,
    val activity: HudActivityStatus? = null)
internal data class HudPage(val title: String, val rows: List<HudRow>,
                            val gestureFeedback: HudGestureFeedback? = null,
                            val menuGrid: Boolean = false,
                            val layout: HudLayout = HudLayout.READING,
                            val statusChips: List<HudStatusChip> = emptyList())

/** Pure display projection. Equality of pages, not time ticks or pose, invalidates pixels. */
internal class HudPresentation(private val locale: Locale, private val zone: TimeZone = TimeZone.getDefault()) {
    private val ko = locale.language == "ko"
    private fun l(en: String, kr: String) = if (ko) kr else en
    private fun mock(origin: DataOrigin) = if (origin == DataOrigin.MOCK) " [MOCK]" else ""
    private fun bounded(text: String): String {
        if (text.length <= 4096) return text
        val end = if (Character.isHighSurrogate(text[4094])) 4094 else 4095
        return text.substring(0, end) + "…"
    }
    fun featureName(id: FeatureId) = when (id) {
        FeatureId.NOTIFICATIONS -> l("Notifications", "알림")
        FeatureId.MEMO -> l("Memo", "메모")
        FeatureId.TELEPROMPTER -> l("Teleprompter", "텔레프롬프터")
        FeatureId.VOICE -> l("Voice", "음성")
        FeatureId.TRANSLATION -> l("Translation", "번역")
        FeatureId.CONVERSATE -> l("Conversate", "대화")
        FeatureId.ASSISTANT -> l("Assistant", "어시스턴트")
        // Future M3 menu additions remain visible without guessing their state.
        else -> id.name.replace('_',' ').lowercase(locale)
    }
    private fun featureIcon(id: FeatureId) = when(id) {
        FeatureId.NOTIFICATIONS -> HudIcon.BELL
        FeatureId.MEMO -> HudIcon.NOTE
        FeatureId.TELEPROMPTER -> HudIcon.SCRIPT
        FeatureId.VOICE -> HudIcon.MIC
        FeatureId.TRANSLATION -> HudIcon.TRANSLATE
        FeatureId.CONVERSATE -> HudIcon.CHAT
        FeatureId.ASSISTANT -> HudIcon.SPARK
        else -> HudIcon.NOTE
    }
    fun withFeedback(page: HudPage, feedback: HudGestureFeedback?): HudPage =
        page.copy(gestureFeedback=feedback,statusChips=feedback?.activity?.chips(locale).orEmpty())

    fun page(state: HudState): HudPage? = when (val c = state.content) {
        HudContent.None -> null
        is HudContent.Dashboard -> {
            val time = SimpleDateFormat("HH:mm", locale).apply { timeZone = zone }
                .format(Date(c.data.timestampEpochMillis))
            val battery = c.data.batteryPercent?.let { "$it%" } ?: "—"
            val notifications = c.data.notificationCount?.toString() ?: "—"
            HudPage(time + mock(c.data.origin), listOf(
                HudRow(l("Battery $battery", "배터리 $battery"),icon=HudIcon.BATTERY,role=HudRowRole.METRIC),
                HudRow(l("Notifications $notifications", "알림 $notifications"),icon=HudIcon.BELL,role=HudRowRole.METRIC)
            ),layout=HudLayout.GLANCE)
        }
        is HudContent.Menu -> {
            HudPage(l("Menu", "메뉴"), c.items.take(HudLayoutMetrics.MAX_MENU_ITEMS).mapIndexed { i, id ->
                HudRow(featureName(id), selected=i==0,icon=featureIcon(id),feature=id)
            }, menuGrid=true,layout=HudLayout.GRID)
        }
        is HudContent.Notifications -> HudPage(l("Notifications", "알림"),
            if (c.items.isEmpty()) listOf(HudRow(l("No notifications", "알림 없음")))
            else c.items.take(2).flatMapIndexed { group,item ->
                listOf(HudRow(bounded(item.appLabel) + mock(item.origin),role=HudRowRole.SOURCE,group=group),
                    HudRow(bounded(item.title),maxLines=2,role=HudRowRole.TITLE,group=group)) +
                    listOfNotNull(item.body?.takeIf { s -> s.isNotBlank() }?.let { s ->
                        HudRow(bounded(s),group=group)
                    })
            },layout=HudLayout.NOTIFICATIONS)
        is HudContent.Memo -> HudPage(l("Memo", "메모") + mock(c.origin), listOf(HudRow(bounded(c.text), maxLines = 5)))
        is HudContent.Teleprompter -> {
            // Utility owns the page and its footer. Preserve the text even for late pages.
            HudPage(l("Teleprompter", "텔레프롬프터") + mock(c.origin),
                listOf(HudRow(c.text, maxLines = 5)))
        }
        is HudContent.Transcript -> HudPage(l("Voice", "음성") + mock(c.data.origin) +
            if (c.data.isFinal) "" else " …", listOf(HudRow(bounded(c.data.text), maxLines = 5)),
            layout=HudLayout.CAPTION)
        is HudContent.Translation -> HudPage(l("Translation", "번역") + mock(c.data.origin),
            listOf(HudRow(bounded(c.data.text), maxLines = 5)),layout=HudLayout.CAPTION)
        is HudContent.Assistant -> HudPage(l("Assistant", "어시스턴트") + mock(c.data.origin),
            listOf(HudRow(bounded(c.data.text), maxLines = 5)))
        is HudContent.Message -> HudPage(l("Message", "메시지") + mock(c.origin),
            listOf(HudRow(bounded(c.text), maxLines = 5)))
    }
}

internal class PageCache {
    private var initialized = false
    private var last: HudPage? = null
    fun changed(page: HudPage?): Boolean {
        if (initialized && last == page) return false
        initialized = true
        last = page
        return true
    }
    fun reset() { initialized = false; last = null }
}
