package io.github.superl3.aurahud.renderer

import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.*

/** Session A replaces this MOCK harness with the actual managed Full Space HUD. */
class HudHost(
    private val activity: ComponentActivity,
    private val onAction: (HudAction) -> Unit
) : AutoCloseable {
    private val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(24, 24, 24, 24)
    }
    private val status = TextView(activity).apply { text = activity.getString(R.string.mock_status) }
    private val details = TextView(activity)
    private val toggle = Button(activity).apply {
        text = activity.getString(R.string.mock_toggle)
        setOnClickListener { onAction(HudAction.Toggle(FakeData.dashboard())) }
    }
    init {
        root.addView(status)
        root.addView(details)
        root.addView(toggle)
        activity.setContentView(root)
    }
    fun render(state: HudState) {
        details.text = when (val content = state.content) {
            is HudContent.Dashboard -> "MOCK · ${content.data.batteryPercent}% · ${content.data.notificationCount}"
            else -> state.mode.name
        }
    }
    override fun close() {
        toggle.setOnClickListener(null)
        (root.parent as? ViewGroup)?.removeView(root)
    }
}
