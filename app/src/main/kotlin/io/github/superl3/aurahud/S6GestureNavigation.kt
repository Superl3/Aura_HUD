package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*

/** Debug trial mapping only. C/M retain all state transition ownership. */
internal object S6GestureNavigation {
    fun route(event: InputEvent, mode: HudMode, owner: HudOwner, generationActive: Boolean,
              headReady: Boolean, handReady: Boolean, nowNanos: Long): InputEvent? {
        if (!generationActive || nowNanos - event.monotonicNanos !in 0..300_000_000L) return null
        when (event.source) {
            InputSource.HEAD_GESTURE -> if (!headReady) return null
            InputSource.HAND_TRACKING -> if (!handReady) return null
            else -> return null
        }
        // A head calibration must never be a prerequisite for a valid hand wake.
        // SELECT on a hidden HUD is intentionally ignored by C, so translate this
        // particular right-hand gesture at the M input boundary, exactly once.
        val kind = if (mode == HudMode.HIDDEN && event.source == InputSource.HAND_TRACKING &&
            event.kind == InputKind.SELECT) InputKind.TOGGLE else event.kind
        if (mode == HudMode.HIDDEN && kind != InputKind.TOGGLE) return null
        // Gestures can leave assistant modes but cannot trigger mic or external work.
        if (owner == HudOwner.ASSISTANT && kind != InputKind.BACK && kind != InputKind.TOGGLE) return null
        return event.copy(kind = kind)
    }
}
