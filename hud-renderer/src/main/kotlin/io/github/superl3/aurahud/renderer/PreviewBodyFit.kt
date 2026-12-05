package io.github.superl3.aurahud.renderer

/** Data comes from the actual StaticLayout chosen by HudRaster, not a length
 * estimate. Require full body text and no ellipsized or clipped line. */
internal object PreviewBodyFit {
    data class Line(val ellipsis: Int,val left: Float,val right: Float)
    fun complete(exactText: Boolean,textLength: Int,lastLineEnd: Int,
                 height: Int,availableHeight: Int,lines: List<Line>,availableWidth: Int): Boolean =
        exactText && textLength>0 && lastLineEnd==textLength &&
            height in 1..availableHeight && availableWidth>0 && lines.isNotEmpty() &&
            lines.all { it.ellipsis==0 && it.left.isFinite() && it.right.isFinite() &&
                it.left>=0f && it.right<=availableWidth.toFloat() && it.left<=it.right }
}
