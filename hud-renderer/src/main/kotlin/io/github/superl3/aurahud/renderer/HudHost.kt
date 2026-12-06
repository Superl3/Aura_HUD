package io.github.superl3.aurahud.renderer

import android.graphics.Color
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.*

/** Bootstrap-only MOCK harness. Never creates an XR session or accepts live input.
 * Two-argument constructor retained for the original app composition.
 * Production must use NativeHudHost or ManagedHudRenderer. */
class HudHost(activity: ComponentActivity, onAction: (HudAction) -> Unit) : AutoCloseable {
    private val presentation=HudPresentation(activity.resources.configuration.locales[0])
    private val root=LinearLayout(activity).apply {
        orientation=LinearLayout.VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(24,24,24,24)
    }
    private val details=TextView(activity)
    private val toggle=Button(activity).apply {
        text=activity.getString(R.string.mock_toggle)
        setOnClickListener { onAction(HudAction.Toggle(FakeData.dashboard())) }
    }
    private var closed=false
    init {
        root.addView(TextView(activity).apply { text=activity.getString(R.string.mock_status) })
        root.addView(details)
        root.addView(toggle)
        activity.setContentView(root)
    }
    fun render(state: HudState) {
        if (closed) return
        details.text=presentation.page(state)?.let { p ->
            (listOf(p.title)+p.rows.map { if (it.selected) "› "+it.text else it.text }).joinToString("\n")
        } ?: ""
    }
    override fun close() {
        if (closed) return
        closed=true
        details.text=""
        toggle.setOnClickListener(null)
        (root.parent as? android.view.ViewGroup)?.removeView(root)
    }
}
