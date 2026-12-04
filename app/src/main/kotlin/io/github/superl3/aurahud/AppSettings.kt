package io.github.superl3.aurahud

import android.content.Context
import android.content.res.Configuration
import io.github.superl3.aurahud.renderer.HudPlacement
import io.github.superl3.aurahud.renderer.HudPosition
import java.util.Locale

/** Non-sensitive preferences only. API keys and question text never enter SharedPreferences. */
internal class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("hud_preferences", Context.MODE_PRIVATE)
    var language: String
        get() = prefs.getString("language", null) ?: if (Locale.getDefault().language == "ko") "ko-KR" else "en-US"
        set(value) { if (value in languages) prefs.edit().putString("language", value).apply() }
    var recognitionLanguage: String
        get() = prefs.getString("recognition", "ko-KR") ?: "ko-KR"
        set(value) { if (value in languages) prefs.edit().putString("recognition", value).apply() }
    var translationLanguage: String
        get() = prefs.getString("translation", "en-US") ?: "en-US"
        set(value) { if (value in languages) prefs.edit().putString("translation", value).apply() }
    var placement: HudPlacement
        get() = HudPlacement(HudPosition.entries.firstOrNull { it.name == prefs.getString("position", "TOP") }
            ?: HudPosition.TOP, prefs.getFloat("scale", 1f).takeIf { it.isFinite() }?.coerceIn(.65f, 1.25f) ?: 1f)
        set(value) { prefs.edit().putString("position", value.position.name).putFloat("scale", value.scale).apply() }
    companion object {
        val languages = listOf("ko-KR", "en-US")
        fun localized(context: Context): Context {
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocale(Locale.forLanguageTag(AppSettings(context).language))
            return context.createConfigurationContext(configuration)
        }
    }
}
