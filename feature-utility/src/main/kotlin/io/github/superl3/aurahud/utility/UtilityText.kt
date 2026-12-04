package io.github.superl3.aurahud.utility

import io.github.superl3.aurahud.contract.DashboardData
import io.github.superl3.aurahud.contract.DataOrigin
import io.github.superl3.aurahud.contract.FeatureId
import java.text.BreakIterator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Character-cell approximation, not a pixel/font measurement. A owns actual drawing. */
object UtilityText {
    const val MAX_TEXT_LENGTH = 16_000
    const val DEFAULT_COLUMNS = 26
    const val DEFAULT_LINES = 3

    fun pages(
        text: String,
        locale: Locale,
        columns: Int = DEFAULT_COLUMNS,
        lines: Int = DEFAULT_LINES
    ): List<String> {
        require(columns >= 2 && lines >= 1)
        require(text.length <= MAX_TEXT_LENGTH)
        val wrapped = mutableListOf<String>()
        for (paragraph in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            if (paragraph.isEmpty()) {
                wrapped += ""
                continue
            }
            val breaks = BreakIterator.getLineInstance(locale).apply { setText(paragraph) }
            var start = breaks.first()
            var line = StringBuilder()
            var lineWidth = 0
            fun flush() {
                wrapped += line.toString().trimEnd()
                line = StringBuilder()
                lineWidth = 0
            }
            var end = breaks.next()
            while (end != BreakIterator.DONE) {
                val token = paragraph.substring(start, end)
                // Line-break tokens include their trailing separator. That separator
                // does not need to fit at the end of a rendered line.
                val tokenWidth = width(token.trimEnd())
                if (lineWidth > 0 && lineWidth + tokenWidth > columns) flush()
                // Fall back to grapheme boundaries for an overlong token.
                val chars = BreakIterator.getCharacterInstance(locale).apply { setText(token) }
                var left = chars.first()
                var right = chars.next()
                while (right != BreakIterator.DONE) {
                    val unit = token.substring(left, right)
                    val cells = width(unit)
                    if (unit.isBlank()) {
                        // Keep in-line spacing, but do not create a new line solely
                        // for a separator after an exactly full line.
                        if (line.isNotEmpty() && lineWidth + cells <= columns) {
                            line.append(unit)
                            lineWidth += cells
                        }
                    } else {
                        if (lineWidth > 0 && lineWidth + cells > columns) flush()
                        line.append(unit)
                        lineWidth += cells
                    }
                    left = right
                    right = chars.next()
                }
                start = end
                end = breaks.next()
            }
            if (line.isNotEmpty()) flush()
            else if (paragraph.isBlank()) wrapped += ""
        }
        return wrapped.ifEmpty { listOf("") }.chunked(lines).map { it.joinToString("\n") }
    }

    private fun width(text: String): Int {
        var cells = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            cells += when {
                type == Character.NON_SPACING_MARK.toInt() ||
                    type == Character.COMBINING_SPACING_MARK.toInt() ||
                    type == Character.ENCLOSING_MARK.toInt() ||
                    type == Character.FORMAT.toInt() -> 0
                cp in 0xFF01..0xFF60 || cp in 0x1F000..0x1FAFF -> 2
                else -> when (Character.UnicodeScript.of(cp)) {
                    Character.UnicodeScript.HANGUL, Character.UnicodeScript.HAN,
                    Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> 2
                    else -> 1
                }
            }
        }
        return cells
    }

    internal fun preview(text: String, columns: Int, locale: Locale): String {
        val single = text.replace(Regex("[\\s\\p{Z}]+"), " ").trim()
        if (width(single) <= columns) return single
        val chars = BreakIterator.getCharacterInstance(locale).apply { setText(single) }
        var end = chars.first()
        var used = 0
        var next = chars.next()
        while (next != BreakIterator.DONE) {
            val cells = width(single.substring(end, next))
            if (used + cells > columns - 1) break
            used += cells
            end = next
            next = chars.next()
        }
        return single.substring(0, end).trimEnd() + "…"
    }

    /** Truncate without a dangling UTF-16 high surrogate. */
    internal fun bounded(value: String, max: Int): String {
        if (value.length <= max) return value
        val end = if (Character.isHighSurrogate(value[max - 1])) max - 1 else max
        return value.substring(0, end)
    }

    fun label(feature: FeatureId, locale: Locale): String {
        val ko = locale.language == "ko"
        return when (feature) {
            FeatureId.NOTIFICATIONS -> if (ko) "알림" else "Notifications"
            FeatureId.MEMO -> if (ko) "메모" else "Memo"
            FeatureId.TELEPROMPTER -> if (ko) "텔레프롬프터" else "Teleprompter"
            FeatureId.VOICE -> if (ko) "음성" else "Voice"
            FeatureId.TRANSLATION -> if (ko) "번역" else "Translation"
            FeatureId.CONVERSATE -> if (ko) "대화 자막" else "Conversate"
            FeatureId.ASSISTANT -> if (ko) "어시스턴트" else "Assistant"
        }
    }

    fun dashboardLines(data: DashboardData, locale: Locale, zone: ZoneId): List<String> {
        val time = Instant.ofEpochMilli(data.timestampEpochMillis).atZone(zone)
        val ko = locale.language == "ko"
        val date = DateTimeFormatter.ofPattern(if (ko) "M월 d일 EEE" else "EEE, MMM d", locale)
        val battery = data.batteryPercent?.let { "$it%" } ?: "—"
        val count = data.notificationCount?.toString() ?: "—"
        return listOf(
            (if (data.origin == DataOrigin.MOCK) "MOCK · " else "") +
                DateTimeFormatter.ofPattern("HH:mm", locale).format(time),
            date.format(time),
            if (ko) "배터리 $battery · 알림 $count" else "Battery $battery · Alerts $count"
        )
    }

    internal fun localized(locale: Locale, ko: String, en: String) =
        if (locale.language == "ko") ko else en

    internal fun markMock(text: String, origin: DataOrigin) =
        if (origin == DataOrigin.MOCK) "MOCK · $text" else text
}
