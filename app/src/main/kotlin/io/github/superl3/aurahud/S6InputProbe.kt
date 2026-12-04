package io.github.superl3.aurahud

import android.util.Log
import android.view.InputDevice
import io.github.superl3.aurahud.contract.HudMode
import io.github.superl3.aurahud.hardware.LiveHardware

/** Explicit S6 build only. No coordinates, poses, text, credentials or raw keys. */
internal class S6InputProbe {
    private var previous: String? = null
    private val seen = mutableMapOf<List<Int>, Long>()
    fun snapshot(hw: LiveHardware, mode: HudMode) {
        val s = hw.tracking.value
        val summary = "mode=%s gen=%s head=%s orientation=%s hand=%s hands=%d".format(
            mode, s.generation != null, s.headAvailability, s.headOrientationUsable,
            s.handAvailability, s.pinchHands.size)
        if (summary != previous) {
            Log.i("AuraHudS6", "TRACKING " + summary)
            previous = summary
        }
        for (row in hw.diagnostics()) {
            val key = listOf(row.deviceId,row.source,row.action,row.pointerCount,row.toolType,row.buttonState)
            val before = seen[key] ?: 0L
            if (row.count <= before) continue
            seen[key] = row.count
            val name = when (InputDevice.getDevice(row.deviceId)?.name) {
                "IQS9150" -> "IQS9150"
                "frames-virtual-keyboard" -> "frames-virtual-keyboard"
                "XREAL XREAL AURA" -> "XREAL_AURA"
                else -> "OTHER"
            }
            Log.i("AuraHudS6", "MOTION device=%s id=%d source=0x%x action=%d pointers=%d tool=%d buttons=%d delta=%d".format(
                name,row.deviceId,row.source,row.action,row.pointerCount,row.toolType,row.buttonState,row.count-before))
        }
    }
}
