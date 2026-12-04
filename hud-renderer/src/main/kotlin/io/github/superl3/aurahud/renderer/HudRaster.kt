package io.github.superl3.aurahud.renderer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils

/** Transparent, font-fallback-capable Android text; no background panel or shadow. */
internal object HudRaster {
    const val WIDTH = 1024
    const val HEIGHT = 512
    private const val MARGIN = 36
    fun draw(page: HudPage): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.rgb(170,255,180)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textSize = 67f
        }
        fun block(text: String, y: Int, maxLines: Int, selected: Boolean = false): Int {
            // Preserve ordinary page/footer; guard pathological external payloads.
            val limited=if (text.length<=4096) text else
                text.substring(0,if (Character.isHighSurrogate(text[4094])) 4094 else 4095)+"…"
            val display = if (selected) "›  $limited" else limited
            val layout = StaticLayout.Builder.obtain(display, 0, display.length, paint, WIDTH - 2*MARGIN)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setMaxLines(maxLines)
                .build()
            if (y + layout.height > HEIGHT - 12) return HEIGHT
            canvas.save()
            canvas.translate(MARGIN.toFloat(), y.toFloat())
            layout.draw(canvas)
            canvas.restore()
            return y + layout.height + 8
        }
        // Compact menu and notification rows fit; active body gets larger glyphs.
        val dense = page.rows.size >= 5
        var y = block(page.title, 10, 1)
        for (row in page.rows) {
            paint.textSize = if (dense) 43f else 53f
            paint.typeface = Typeface.create("sans-serif", if (row.selected) Typeface.BOLD else Typeface.NORMAL)
            paint.color = if (row.selected) Color.WHITE else Color.rgb(170,255,180)
            if (y >= HEIGHT - 12) break
            val lineHeight = (paint.fontMetrics.descent - paint.fontMetrics.ascent).toInt().coerceAtLeast(1)
            val remaining = ((HEIGHT - 12 - y) / (lineHeight + 3)).coerceAtLeast(1)
            y = block(row.text, y, row.maxLines.coerceAtMost(remaining), row.selected)
        }
        return bitmap
    }
    /** S5.2-compatible bottom-up, premultiplied RGBA; native does no per-frame copy. */
    fun rgba(page: HudPage): ByteArray {
        val bitmap = draw(page)
        try {
            val ints = IntArray(WIDTH*HEIGHT)
            bitmap.getPixels(ints,0,WIDTH,0,0,WIDTH,HEIGHT)
            val bytes = ByteArray(ints.size*4)
            for (y in 0 until HEIGHT) for (x in 0 until WIDTH) {
                val p = ints[(HEIGHT-1-y)*WIDTH+x]
                val a = p ushr 24
                val i = (y*WIDTH+x)*4
                bytes[i] = (((p ushr 16) and 255)*a/255).toByte()
                bytes[i+1] = (((p ushr 8) and 255)*a/255).toByte()
                bytes[i+2] = ((p and 255)*a/255).toByte()
                bytes[i+3] = a.toByte()
            }
            return bytes
        } finally { bitmap.recycle() }
    }
}
