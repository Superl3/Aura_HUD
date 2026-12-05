package io.github.superl3.aurahud

/** A receipt is evidence of a recent XR submission, not consent by itself.
 * All calls main-confined. Null before arming is ordinary; null or changed
 * after arming invalidates the entire ticket, including any pending F2. */
internal class ToolPresentationGate<R:Any> {
    private var armed:R?=null
    private var cancelled=false
    fun arm(receipt:R):Boolean {
        if(cancelled || armed!=null) return false
        armed=receipt
        return true
    }
    fun valid(receipt:R?):Boolean {
        if(cancelled) return false
        val expected=armed ?: return false
        if(receipt!=expected) { cancel(); return false }
        return true
    }
    fun cancel() { cancelled=true; armed=null }
}
