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
        // Keep the original vertical content budget. Split only the existing title
        // header horizontally when M supplies gesture feedback. No extra layer,
        // background panel or loss of menu/teleprompter rows.
        val feedback = page.gestureFeedback
        var y = if (feedback == null) block(page.title, 10, 1) else {
            val titleLayout = StaticLayout.Builder.obtain(page.title, 0, page.title.length,
                paint, WIDTH - 2*MARGIN).setIncludePad(false)
                .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(1).build()
            val headerHeight = titleLayout.height
            fun headerLine(text: String, left: Float, top: Float, width: Float,
                           height: Float, maxSize: Float, color: Int) {
                paint.color = color
                paint.textSize = maxSize
                val measure = paint.measureText(text)
                val fm = paint.fontMetrics
                val fit = minOf(1f, width / measure.coerceAtLeast(1f),
                    height / (fm.descent-fm.ascent).coerceAtLeast(1f))
                paint.textSize *= fit
                val metrics = paint.fontMetrics
                val x = left + (width-paint.measureText(text))/2f
                val baseline = top + (height-(metrics.descent-metrics.ascent))/2f - metrics.ascent
                canvas.drawText(text, x, baseline, paint)
            }
            val top=10f
            val leftWidth=438f
            val rightLeft=MARGIN+leftWidth+24f
            val rightWidth=WIDTH-MARGIN-rightLeft
            val color=when(feedback.tone) {
                HudFeedbackTone.NEUTRAL -> Color.rgb(170,255,180)
                HudFeedbackTone.CANDIDATE -> Color.rgb(255,220,100)
                HudFeedbackTone.RECOGNIZED -> Color.WHITE
                HudFeedbackTone.UNAVAILABLE -> Color.rgb(255,180,140)
            }
            headerLine(page.title,MARGIN.toFloat(),top,leftWidth,headerHeight.toFloat(),53f,Color.rgb(170,255,180))
            headerLine(feedback.label,rightLeft,top,rightWidth,headerHeight*.54f,38f,color)
            headerLine(feedback.detail,rightLeft,top+headerHeight*.54f,rightWidth,headerHeight*.46f,32f,color)
            10+headerHeight+8
        }
        if (page.menuGrid) {
            // Two-column grid preserves utility order and selected item ownership.
            val cellWidth = (WIDTH - 2 * MARGIN - 20) / 2
            val cellHeight = (HEIGHT - 16 - y) / 4
            if (cellHeight > 0) page.rows.take(7).forEachIndexed { index, row ->
                val left = MARGIN + (index % 2) * (cellWidth + 20)
                val top = y + (index / 2) * cellHeight
                paint.textSize = 42f
                paint.typeface = Typeface.create("sans-serif", if (row.selected) Typeface.BOLD else Typeface.NORMAL)
                paint.color = if (row.selected) Color.WHITE else Color.rgb(170,255,180)
                val label = if (row.selected) "›  " + row.text else row.text
                val layout = StaticLayout.Builder.obtain(label, 0, label.length, paint, cellWidth - 16)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false)
                    .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(1).build()
                if (layout.height <= cellHeight - 8) {
                    canvas.save()
                    canvas.translate(left + 8f, top + (cellHeight-layout.height)/2f)
                    layout.draw(canvas)
                    canvas.restore()
                    if (row.selected) canvas.drawLine(left+16f, top+cellHeight-5f,
                        left+cellWidth-16f, top+cellHeight-5f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color=Color.WHITE; strokeWidth=3f
                        })
                }
            }
            return bitmap
        }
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
