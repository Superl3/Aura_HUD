package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.FeatureId

/** Pure pixel bounds, kept within the original 1024x512 premultiplied texture.
 * Glance uses only a narrow top region; grid consumes the full safe area.
 * No native placement/scale/layer mutation or animation.
 */
internal data class HudRect(val left:Int,val top:Int,val right:Int,val bottom:Int) {
    val width get()=right-left
    val height get()=bottom-top
}
internal object HudLayoutMetrics {
    const val WIDTH=1024
    const val HEIGHT=512
    const val MARGIN=40
    const val TOP=12
    const val BOTTOM=HEIGHT-20
    const val STATUS_HEIGHT=45
    const val TITLE_HEIGHT=76
    fun titleTop(hasStatus:Boolean)=TOP+if(hasStatus) STATUS_HEIGHT else 0
    fun bodyTop(hasStatus:Boolean)=titleTop(hasStatus)+TITLE_HEIGHT+8
    fun gridCells(rows:List<HudRow>, top:Int): List<Pair<HudRow,HudRect>> {
        require(top in TOP..BOTTOM-4)
        val input=rows.take(7)
        // Utility rotates its canonical list to designate the selected first item.
        // For that specific order, keep positions fixed so only focus moves.
        // Custom lists retain Utility's supplied order; no independent selection.
        val canonical=FeatureId.entries.toList()
        val ids=input.map { it.feature }
        val canonicalRotation=ids.size==canonical.size && canonical.indices.any { start ->
            ids==canonical.drop(start)+canonical.take(start)
        }
        val cells=if(canonicalRotation) canonical.map { id -> input.single { it.feature==id } } else input
        val cellWidth=(WIDTH-2*MARGIN-20)/2
        val cellHeight=(BOTTOM-top)/4
        return cells.mapIndexed { index,row ->
            val x=MARGIN+index%2*(cellWidth+20)
            val y=top+index/2*cellHeight
            row to HudRect(x,y,x+cellWidth,y+cellHeight)
        }
    }
}
