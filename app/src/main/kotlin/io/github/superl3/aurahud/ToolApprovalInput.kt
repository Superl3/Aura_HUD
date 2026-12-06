package io.github.superl3.aurahud

import android.view.KeyEvent

/** One fresh F2 down/up pair, within the lifetime of one displayed preview.
 * Never accepts SELECT/Enter, repeats, events queued before arming, a key
 * held across prompts, or a key that begins while execution is ineligible. */
internal class ToolApprovalInput {
    private var armedAt=Long.MAX_VALUE
    private var expiresAt=Long.MIN_VALUE
    private var downAt:Long?=null
    private var consumed=false
    fun presented(uptimeMillis:Long) {
        check(armedAt==Long.MAX_VALUE && !consumed)
        armedAt=uptimeMillis+600
        expiresAt=uptimeMillis+7000
    }
    fun cancel() { consumed=true; downAt=null }
    fun accept(event:KeyEvent, now:Long, eligible:Boolean):Boolean {
        if(consumed || event.keyCode!=KeyEvent.KEYCODE_F2) return false
        if(!eligible || now !in armedAt..expiresAt || event.isCanceled ||
            event.eventTime !in armedAt..now || event.downTime !in armedAt..event.eventTime) {
            downAt=null
            return false
        }
        return when(event.action) {
            KeyEvent.ACTION_DOWN -> {
                downAt=event.downTime.takeIf { event.repeatCount==0 && event.eventTime==it }
                false
            }
            KeyEvent.ACTION_UP -> {
                val valid=downAt==event.downTime && event.repeatCount==0
                downAt=null
                if(valid) consumed=true
                valid
            }
            else -> { downAt=null; false }
        }
    }
}
