package io.github.superl3.aurahud.hardware

import android.view.InputDevice
import android.view.MotionEvent
import io.github.superl3.aurahud.contract.InputKind
import kotlin.math.abs

/** Explicitly selected device ID and event source for this attachment only. No persistent IDs. */
data class PadMapping(val deviceId: Int, val source: Int, val slopPixels: Float = 16f,
    val swipePixels: Float = 80f, val longPressMs: Long = 600, val scrollThreshold: Float = 1f) {
    init {
        require(slopPixels>0 && swipePixels>slopPixels && longPressMs in 200..1500 && scrollThreshold>0)
    }
}
data class PadDiagnostic(val source: Int, val action: Int, val pointerCount: Int,
    val deviceId: Int, val toolType: Int, val buttonState: Int, val count: Long)

/** Memory-only bounded metadata; no coordinates, descriptors, or raw keystrokes retained. */
internal class TouchpadInput {
    private var mapping: PadMapping? = null
    private var gesture: PadGesture? = null
    private var scroll = 0f
    private var lastScrollMs: Long? = null
    private var lastMotion: Pair<Long,Int>? = null
    private var descriptor: String? = null
    private val stats = linkedMapOf<List<Int>,Long>()
    fun configure(value: PadMapping?) {
        mapping=value
        descriptor=value?.let { InputDevice.getDevice(it.deviceId)?.descriptor }
        gesture=value?.let { PadGesture(it.slopPixels,it.swipePixels,it.longPressMs) }
        scroll=0f; lastScrollMs=null; lastMotion=null
    }
    fun mappedDevicePresent(): Boolean = mapping?.let {
        descriptor != null && InputDevice.getDevice(it.deviceId)?.descriptor == descriptor
    } ?: false
    fun hasMapping() = mapping != null
    fun disconnect() { configure(null) }
    fun reset() { gesture?.reset(); scroll=0f; lastScrollMs=null; lastMotion=null; stats.clear() }
    fun diagnostics(): List<PadDiagnostic> = stats.map { (k,v) ->
        PadDiagnostic(k[0],k[1],k[2],k[3],k[4],k[5],v)
    }
    fun event(e: MotionEvent): InputKind? {
        val k=listOf(e.source,e.actionMasked,e.pointerCount,e.deviceId,
            if(e.pointerCount>0) e.getToolType(0) else 0,e.buttonState)
        if(k in stats || stats.size<128) stats[k]=(stats[k]?:0L)+1
        val m=mapping ?: return null
        if(e.deviceId!=m.deviceId || e.source!=m.source || !mappedDevicePresent()) return null
        val stamp=e.eventTime to e.actionMasked
        if(lastMotion?.let { stamp.first<it.first || stamp==it }==true) return null
        lastMotion=stamp
        if(e.actionMasked==MotionEvent.ACTION_CANCEL) { gesture?.reset(); scroll=0f; lastScrollMs=null; return null }
        if(e.pointerCount!=1) { gesture?.reset(); scroll=0f; return null }
        if(!e.x.isFinite() || !e.y.isFinite()) { gesture?.reset(); return null }
        return when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { gesture?.down(e.x,e.y,e.eventTime); null }
            MotionEvent.ACTION_MOVE -> { gesture?.move(e.x,e.y); null }
            MotionEvent.ACTION_UP -> gesture?.up(e.x,e.y,e.eventTime)
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                gesture?.reset(); scroll=0f; null
            }
            MotionEvent.ACTION_SCROLL -> {
                val delta=e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if(!delta.isFinite()) return null
                if(lastScrollMs?.let { e.eventTime-it>250 || e.eventTime<it } != false || scroll*delta<0f) scroll=0f
                lastScrollMs=e.eventTime
                scroll+=delta
                if(abs(scroll)>=m.scrollThreshold) {
                    val kind=if(scroll>0) InputKind.SWIPE_UP else InputKind.SWIPE_DOWN
                    scroll=0f; kind
                } else null
            }
            else -> null // Hover and button-only events are diagnostic, never SELECT by themselves.
        }
    }
}
