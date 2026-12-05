package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.DataOrigin
import io.github.superl3.aurahud.contract.HudContent
import io.github.superl3.aurahud.contract.HudState
import java.util.concurrent.atomic.AtomicLong

/**
 * One caller-owned, non-reusable approval prompt identity. Construct a NEW
 * instance for every approval ticket, even if its text is identical. Pass
 * the same instance on each render of that ticket; clear it on cancellation.
 * Renderer never grants consent. No text or identity is logged.
 */
class HudApprovalPreview(val text: String) {
    internal val id: Long = next.incrementAndGet().also { check(it > 0) }
    internal fun matches(state: HudState, page: HudPage?): Boolean =
        state.content == HudContent.Message(text, DataOrigin.DEVICE) &&
            page?.layout == HudLayout.READING && page.rows.singleOrNull()?.text == text
    private companion object { val next = AtomicLong() }
}

/**
 * Recent successful focused XR layer submission for this exact fully laid-out
 * prompt. Compare for equality with the receipt used to arm input. Any observed
 * visibility interruption, owner/preview replacement, or >250 ms frame gap
 * invalidates it; a later submission gets a different receipt. This is not
 * proof of optical perception or user consent. Do not cache it as permission.
 */
@ConsistentCopyVisibility
data class HudApprovalReceipt internal constructor(
    internal val previewId: Long, internal val workerToken: Long, internal val visibilitySerial: Long
)
