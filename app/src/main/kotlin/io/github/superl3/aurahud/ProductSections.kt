package io.github.superl3.aurahud

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A single Home Space owner; switching pages never starts a provider or capture. */
internal class ProductSections(
    private val activity: Activity,
    private val host: LinearLayout,
    private val scroll: ScrollView,
    private val backLabel: String
) {
    private val menu = column()
    private val panels = mutableListOf<LinearLayout>()
    private var row: LinearLayout? = null
    private var count = 0
    private var firstTile: Button? = null
    init { host.addView(menu) }

    fun section(label: String, icon: Int, advanced: Boolean = false): LinearLayout {
        val panel = column().apply { visibility = View.GONE }
        host.addView(panel)
        panels += panel
        val back = Button(activity).apply {
            text = backLabel
            isAllCaps = false
            setOnClickListener { showMenu() }
        }
        panel.addView(back)
        panel.addView(TextView(activity).apply {
            text = label
            textSize = 23f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(8))
        })
        val content = column()
        panel.addView(content)
        val tile = Button(activity).apply {
            text = label
            isAllCaps = false
            minHeight = dp(if (advanced) 48 else 92)
            setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0)
            compoundDrawablePadding = dp(6)
            setOnClickListener {
                menu.visibility = View.GONE
                panels.forEach { it.visibility = if (it === panel) View.VISIBLE else View.GONE }
                back.requestFocus()
                scroll.post { scroll.scrollTo(0, 0) }
            }
        }
        if (advanced) {
            row = null
            menu.addView(tile)
        } else {
            if (row == null || count % 2 == 0) {
                row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                menu.addView(row)
            }
            row!!.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
            count++
        }
        if (firstTile == null) firstTile = tile
        return content
    }

    fun showMenu() {
        panels.forEach { it.visibility = View.GONE }
        menu.visibility = View.VISIBLE
        firstTile?.requestFocus()
        scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
}
