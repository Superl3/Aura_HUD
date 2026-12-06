package io.github.superl3.aurahud.renderer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils

/** Transparent glyphs/line art only. Status/selection use words and shape, not
 * color alone. No background rectangles, animation or per-frame pose drawing.
 */
internal object HudRaster {
    const val WIDTH = HudLayoutMetrics.WIDTH
    const val HEIGHT = HudLayoutMetrics.HEIGHT
    private const val MARGIN = HudLayoutMetrics.MARGIN
    private val normal=Color.rgb(170,255,180)
    private val pending=Color.rgb(255,224,136)
    private val warning=Color.rgb(255,180,140)
    private val white=Color.WHITE

    fun draw(page: HudPage, onBodyFit: ((Boolean) -> Unit)? = null): Bitmap {
        val bitmap=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)
        val paint=TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        fun block(text:String,rect:HudRect,size:Float,minSize:Float,lines:Int,color:Int=normal,
                  bold:Boolean=false,center:Boolean=false,verifyBody:Boolean=false): Int {
            if(rect.width<=0 || rect.height<=0 || lines<=0 || text.isEmpty()) {
                if (verifyBody) onBodyFit?.invoke(false)
                return 0
            }
            val limited=if(text.length<=4096) text else
                text.substring(0,if(Character.isHighSurrogate(text[4094])) 4094 else 4095)+"…"
            paint.color=color
            paint.typeface=Typeface.create("sans-serif",if(bold) Typeface.BOLD else Typeface.NORMAL)
            var chosen:StaticLayout?=null
            var chosenSize=size
            // At most three font tiers per changed page; do not repeatedly
            // lay out a long streaming AI response for every 2 px decrement.
            val sizes=listOf(size,(size+minSize)/2f,minSize).distinct()
            for(current in sizes) {
                paint.textSize=current
                val lineHeight=paint.fontMetrics.let { it.descent-it.ascent }.coerceAtLeast(1f)
                val max=(rect.height/lineHeight).toInt().coerceAtLeast(1).coerceAtMost(lines)
                val layout=StaticLayout.Builder.obtain(limited,0,limited.length,paint,rect.width)
                    .setAlignment(if(center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false).setEllipsize(TextUtils.TruncateAt.END).setMaxLines(max).build()
                if(layout.height<=rect.height) {
                    chosen=layout
                    chosenSize=current
                    if(layout.getEllipsisCount(layout.lineCount-1)==0) break
                }
            }
            val layout=chosen ?: run {
                if (verifyBody) onBodyFit?.invoke(false)
                return 0
            }
            if (verifyBody) {
                onBodyFit?.invoke(PreviewBodyFit.complete(
                    exactText=limited==text,
                    textLength=text.length,
                    lastLineEnd=layout.getLineEnd(layout.lineCount-1),
                    height=layout.height, availableHeight=rect.height,
                    lines=List(layout.lineCount) { i ->
                        PreviewBodyFit.Line(layout.getEllipsisCount(i),layout.getLineLeft(i),layout.getLineRight(i))
                    },
                    availableWidth=rect.width
                ))
            }
            paint.textSize=chosenSize
            canvas.save()
            canvas.clipRect(rect.left,rect.top,rect.right,rect.bottom)
            canvas.translate(rect.left.toFloat(),rect.top.toFloat())
            layout.draw(canvas)
            canvas.restore()
            return layout.height
        }
        fun centered(text:String,rect:HudRect,size:Float,minSize:Float,color:Int=normal,bold:Boolean=false) {
            // Single-line blocks have a fixed vertical slot. Baseline padding is
            // conservative for Korean/English fallback fonts.
            block(text,rect,size,minSize,1,color,bold,center=true)
        }
        fun line(x1:Float,y1:Float,x2:Float,y2:Float,color:Int=normal) =
            canvas.drawLine(x1,y1,x2,y2,Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color=color; strokeWidth=2.5f; strokeCap=Paint.Cap.ROUND
            })

        val hasStatus=page.statusChips.isNotEmpty()
        if(hasStatus) {
            val chips=page.statusChips.take(5)
            val slot=80f
            val start=(WIDTH-slot*chips.size)/2f
            val top=HudLayoutMetrics.TOP.toFloat()
            chips.forEachIndexed { i,chip ->
                val x=start+i*slot
                val color=when(chip.mark) {
                    HudChipMark.OFF -> Color.argb(160,170,255,180)
                    HudChipMark.CONNECTED -> normal
                    HudChipMark.ACTIVE -> if(chip.icon==HudIcon.RECORD) Color.rgb(255,92,92) else white
                    HudChipMark.PENDING -> pending
                    HudChipMark.UNKNOWN -> normal
                    HudChipMark.WARNING -> warning
                }
                icon(canvas,chip.icon,x+9f,top+4f,32f,color)
                val markPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=color; style=Paint.Style.FILL }
                val mx=x+51f
                val my=top+21f
                when(chip.mark) {
                    HudChipMark.ACTIVE -> canvas.drawCircle(mx,my,4.5f,markPaint)
                    HudChipMark.OFF -> line(mx-5f,my+5f,mx+5f,my-5f,color)
                    HudChipMark.PENDING -> {
                        canvas.drawCircle(mx-5f,my,2f,markPaint)
                        canvas.drawCircle(mx+2f,my,2f,markPaint)
                        canvas.drawCircle(mx+9f,my,2f,markPaint)
                    }
                    HudChipMark.CONNECTED -> {
                        line(mx-6f,my,mx-1f,my+5f,color)
                        line(mx-1f,my+5f,mx+8f,my-5f,color)
                    }
                    HudChipMark.UNKNOWN, HudChipMark.WARNING ->
                        centered(if(chip.mark==HudChipMark.UNKNOWN) "?" else "!",
                            HudRect((mx-12).toInt(),top.toInt(),(mx+13).toInt(),(top+40).toInt()),30f,24f,color,true)
                }
            }
        }
        val titleY=HudLayoutMetrics.titleTop(hasStatus)
        val titleEnd=titleY+HudLayoutMetrics.TITLE_HEIGHT
        val f=page.gestureFeedback?.takeIf { it.label.isNotBlank() || it.detail.isNotBlank() }
        if(f==null) {
            centered(page.title,HudRect(MARGIN,titleY,WIDTH-MARGIN,titleEnd),
                if(page.layout==HudLayout.GLANCE) 67f else 56f,40f,normal,true)
        } else {
            centered(page.title,HudRect(MARGIN,titleY,470,titleEnd),53f,32f,normal,true)
            val c=when(f.tone) {
                HudFeedbackTone.NEUTRAL -> normal
                HudFeedbackTone.CANDIDATE -> pending
                HudFeedbackTone.RECOGNIZED -> white
                HudFeedbackTone.UNAVAILABLE -> warning
            }
            centered(f.label,HudRect(485,titleY,WIDTH-MARGIN,titleY+40),33f,24f,c,true)
            centered(f.detail,HudRect(485,titleY+40,WIDTH-MARGIN,titleEnd),27f,21f,c)
        }
        val top=HudLayoutMetrics.bodyTop(hasStatus)
        val end=HudLayoutMetrics.BOTTOM
        when(page.layout) {
            HudLayout.GLANCE -> {
                // Time + one compact metrics line leaves most of the texture empty.
                val width=360
                val left=(WIDTH-2*width)/2
                page.rows.take(2).forEachIndexed { i,row ->
                    val x=left+i*width
                    row.icon?.let { icon(canvas,it,x+6f,top+7f,34f,normal) }
                    block(row.text,HudRect(x+50,top+4,x+width-8,top+59),36f,27f,1)
                }
            }
            HudLayout.GRID -> {
                for((row,cell) in HudLayoutMetrics.gridCells(page.rows,top)) {
                    val color=if(row.selected) white else normal
                    row.icon?.let { icon(canvas,it,cell.left+12f,cell.top+(cell.height-42)/2f,42f,color) }
                    val label=if(row.selected) "›  "+row.text else row.text
                    val labelTop=cell.top+((cell.height-48)/2).coerceAtLeast(0)
                    block(label,HudRect(cell.left+66,labelTop,cell.right-10,cell.bottom-8),
                        39f,27f,1,color,row.selected)
                    if(row.selected) line(cell.left+10f,cell.bottom-5f,cell.right-10f,cell.bottom-5f,white)
                }
            }
            HudLayout.NOTIFICATIONS -> {
                val groups=page.rows.groupBy { it.group }.values.take(2)
                val height=(end-top)/groups.size.coerceAtLeast(1)
                groups.forEachIndexed { i,rows ->
                    val y=top+i*height
                    val b=y+height-6
                    var at=y
                    for(row in rows) {
                        val slot=when(row.role) {
                            HudRowRole.SOURCE -> 44
                            HudRowRole.TITLE -> 76
                            else -> (b-at).coerceAtLeast(0)
                        }
                        val limit=minOf(b,at+slot)
                        val size=when(row.role) {
                            HudRowRole.SOURCE -> 32f
                            HudRowRole.TITLE -> 42f
                            else -> 35f
                        }
                        at+=block(row.text,HudRect(MARGIN+12,at,WIDTH-MARGIN-12,limit),
                            size,27f,row.maxLines,if(row.role==HudRowRole.TITLE) white else normal,
                            row.role==HudRowRole.TITLE)+3
                    }
                    if(i<groups.lastIndex) line(MARGIN+12f,b.toFloat(),WIDTH-MARGIN-12f,b.toFloat())
                }
            }
            HudLayout.READING,HudLayout.CAPTION -> {
                var y=top
                for(row in page.rows) {
                    val center=page.layout==HudLayout.CAPTION
                    y+=block(row.text,HudRect(MARGIN+10,y,WIDTH-MARGIN-10,end),
                        if(center) 58f else 50f,30f,row.maxLines,normal,center=center,
                        verifyBody=onBodyFit!=null && page.layout==HudLayout.READING && page.rows.size==1)+8
                    if(y>=end) break
                }
            }
        }
        return bitmap
    }

    // Device-font independent, simple line icons; no emoji or colored bitmap assets.
    private fun icon(c:Canvas,kind:HudIcon,x:Float,y:Float,size:Float,color:Int) {
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color=color; style=Paint.Style.STROKE; strokeWidth=1.6f
            strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND
        }
        c.save(); c.translate(x,y); c.scale(size/24f,size/24f)
        fun l(a:Float,b:Float,d:Float,e:Float)=c.drawLine(a,b,d,e,p)
        fun rect(a:Float,b:Float,d:Float,e:Float)=c.drawRoundRect(a,b,d,e,2f,2f,p)
        fun path(vararg v:Float) { val q=Path(); q.moveTo(v[0],v[1])
            for(i in 2 until v.size step 2) q.lineTo(v[i],v[i+1]); c.drawPath(q,p) }
        when(kind) {
            HudIcon.BELL -> {
                path(5f,17f,7f,14f,7f,9f,9f,5f,15f,5f,17f,9f,17f,14f,19f,17f,5f,17f)
                l(10f,20f,14f,20f); l(12f,3f,12f,5f)
            }
            HudIcon.NOTE -> { rect(4f,3f,20f,21f); l(8f,8f,16f,8f); l(8f,12f,16f,12f); l(8f,16f,13f,16f) }
            HudIcon.SCRIPT -> { rect(3f,4f,21f,18f); l(6f,8f,18f,8f); l(6f,12f,18f,12f); l(9f,21f,15f,21f); l(12f,18f,12f,21f) }
            HudIcon.MIC -> {
                rect(9f,3f,15f,14f); path(5f,11f,5f,14f,8f,18f,16f,18f,19f,14f,19f,11f)
                l(12f,18f,12f,22f); l(8f,22f,16f,22f)
            }
            HudIcon.TRANSLATE -> {
                path(2f,17f,7f,5f,12f,17f); l(4f,13f,10f,13f)
                l(15f,5f,22f,5f); l(18f,3f,18f,5f); path(16f,8f,19f,13f,22f,9f); l(15f,17f,22f,13f)
            }
            HudIcon.CHAT -> path(3f,4f,21f,4f,21f,16f,12f,16f,6f,21f,6f,16f,3f,16f,3f,4f)
            HudIcon.SPARK -> { path(12f,2f,15f,9f,22f,12f,15f,15f,12f,22f,9f,15f,2f,12f,9f,9f,12f,2f) }
            HudIcon.BATTERY -> { rect(2f,6f,20f,18f); l(22f,10f,22f,14f); l(6f,12f,16f,12f) }
            HudIcon.RECORD -> { c.drawCircle(12f,12f,9f,p); c.drawCircle(12f,12f,4.5f,p) }
            HudIcon.TRANSFER -> { l(12f,16f,12f,3f); path(6f,9f,12f,3f,18f,9f); path(4f,14f,4f,21f,20f,21f,20f,14f) }
            HudIcon.NETWORK -> { path(2f,8f,7f,5f,12f,4f,17f,5f,22f,8f); path(5f,12f,9f,10f,15f,10f,19f,12f); path(9f,16f,12f,14f,15f,16f); c.drawCircle(12f,20f,1f,p) }
        }
        c.restore()
    }

    /** Bottom-up sRGB-encoded linear-premultiplied RGB, with linear alpha. */
    fun rgba(page:HudPage,requireCompleteBody:Boolean=false):ByteArray? {
        var bodyFits=false
        val bitmap=draw(page,if (requireCompleteBody) ({ fits -> bodyFits=fits }) else null)
        try {
            // Fail closed: never publish a partial approval prompt as eligible.
            if (requireCompleteBody && !bodyFits) return null
            val ints=IntArray(WIDTH*HEIGHT)
            bitmap.getPixels(ints,0,WIDTH,0,0,WIDTH,HEIGHT)
            val bytes=ByteArray(ints.size*4)
            for(y in 0 until HEIGHT) for(x in 0 until WIDTH) {
                val p=ints[(HEIGHT-1-y)*WIDTH+x]
                val a=p ushr 24
                val i=(y*WIDTH+x)*4
                bytes[i]=HudColor.encodedPremult((p ushr 16) and 255,a)
                bytes[i+1]=HudColor.encodedPremult((p ushr 8) and 255,a)
                bytes[i+2]=HudColor.encodedPremult(p and 255,a)
                bytes[i+3]=a.toByte()
            }
            return bytes
        } finally { bitmap.recycle() }
    }
}
