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
data class HudTimeouts(val dashboardMs: Long = 12_000, val menuMs: Long = 20_000,
                       val activeMs: Long = 60_000) {
    init { require(dashboardMs > 0 && menuMs > 0 && activeMs > 0) }
    fun forMode(mode: HudMode): Long? = when (mode) {
        HudMode.HIDDEN -> null
        HudMode.DASHBOARD -> dashboardMs
        HudMode.MENU -> menuMs
        HudMode.ACTIVE -> activeMs
    }
}

/** Timeout starts on mode entry or intentional interaction, never on streaming content. */
internal class VisibilityDeadline(private val timeouts: HudTimeouts) {
    private var mode = HudMode.HIDDEN
    var deadline: Long? = null
        private set
    fun update(next: HudMode, now: Long, interaction: Boolean = false) {
        if (next != mode || interaction) {
            mode = next
            deadline = timeouts.forMode(next)?.let { now + it }
        }
    }
    fun expired(now: Long) = deadline?.let { now >= it } ?: false
}

internal data class HudRow(val text: String, val selected: Boolean = false, val maxLines: Int = 1)
internal data class HudPage(val title: String, val rows: List<HudRow>)

/** Pure display projection. Equality of pages, not time ticks or pose, invalidates pixels. */
internal class HudPresentation(private val locale: Locale, private val zone: TimeZone = TimeZone.getDefault()) {
    private val ko = locale.language == "ko"
    private fun l(en: String, kr: String) = if (ko) kr else en
    private fun mock(origin: DataOrigin) = if (origin == DataOrigin.MOCK) " [MOCK]" else ""
    private fun bounded(text: String) = text.take(4096)
    fun featureName(id: FeatureId) = when (id) {
        FeatureId.NOTIFICATIONS -> l("Notifications", "알림")
        FeatureId.MEMO -> l("Memo", "메모")
        FeatureId.TELEPROMPTER -> l("Teleprompter", "텔레프롬프터")
        FeatureId.VOICE -> l("Voice", "음성")
        FeatureId.TRANSLATION -> l("Translation", "번역")
        FeatureId.CONVERSATE -> l("Conversate", "대화")
        FeatureId.ASSISTANT -> l("Assistant", "어시스턴트")
    }
    fun page(state: HudState, selected: Int = 0): HudPage? = when (val c = state.content) {
        HudContent.None -> null
        is HudContent.Dashboard -> {
            val time = SimpleDateFormat("HH:mm", locale).apply { timeZone = zone }
                .format(Date(c.data.timestampEpochMillis))
            val battery = c.data.batteryPercent?.let { "$it%" } ?: "—"
            val notifications = c.data.notificationCount?.toString() ?: "—"
            HudPage(time + mock(c.data.origin), listOf(
                HudRow(l("Battery $battery", "배터리 $battery")),
                HudRow(l("Notifications $notifications", "알림 $notifications"))
            ))
        }
        is HudContent.Menu -> {
            val index = selected.coerceIn(0, (c.items.size - 1).coerceAtLeast(0))
            val start = (index - 3).coerceIn(0, (c.items.size - 7).coerceAtLeast(0))
            HudPage(l("Menu", "메뉴"), c.items.drop(start).take(7).mapIndexed { i, id ->
                HudRow(featureName(id), selected = start + i == index)
            })
        }
        is HudContent.Notifications -> HudPage(l("Notifications", "알림"),
            if (c.items.isEmpty()) listOf(HudRow(l("No notifications", "알림 없음")))
            else c.items.take(2).flatMap {
                listOf(HudRow(bounded(it.appLabel) + mock(it.origin)),
                    HudRow(bounded(it.title), maxLines = 2)) +
                    listOfNotNull(it.body?.takeIf { s -> s.isNotBlank() }?.let { s -> HudRow(bounded(s)) })
            })
        is HudContent.Memo -> HudPage(l("Memo", "메모") + mock(c.origin), listOf(HudRow(bounded(c.text), maxLines = 5)))
        is HudContent.Teleprompter -> {
            // Proposed position unit: UTF-16 offset, clamped at a code-point boundary.
            var offset = c.position.coerceIn(0,c.text.length)
            if (offset in 1 until c.text.length && Character.isLowSurrogate(c.text[offset]) &&
                Character.isHighSurrogate(c.text[offset-1])) offset--
            HudPage(l("Teleprompter", "텔레프롬프터") + mock(c.origin),
                listOf(HudRow(bounded(c.text.substring(offset)), maxLines = 5)))
        }
        is HudContent.Transcript -> HudPage(l("Voice", "음성") + mock(c.data.origin) +
            if (c.data.isFinal) "" else " …", listOf(HudRow(bounded(c.data.text), maxLines = 5)))
        is HudContent.Translation -> HudPage(l("Translation", "번역") + mock(c.data.origin),
            listOf(HudRow(bounded(c.data.text), maxLines = 5)))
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
