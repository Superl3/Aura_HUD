package io.github.superl3.aurahud.renderer

import kotlin.math.pow
import kotlin.math.roundToInt

/** Android getPixels returns straight sRGB. The compositor needs linear-light
 * premultiplied RGB, stored with the sRGB transfer function for an sRGB texture.
 * Alpha is linear and unchanged. RGBA8-only runtimes decode at native upload.
 */
internal object HudColor {
    private fun decode(x: Double): Double =
        if (x <= .04045) x / 12.92 else ((x + .055) / 1.055).pow(2.4)
    private fun encode(x: Double): Double =
        if (x <= .0031308) x * 12.92 else 1.055 * x.pow(1.0 / 2.4) - .055
    private val table = ByteArray(256 * 256) { index ->
        val alpha = index ushr 8
        val channel = index and 255
        (encode(decode(channel / 255.0) * alpha / 255.0) * 255.0)
            .roundToInt().coerceIn(0, 255).toByte()
    }
    fun encodedPremult(channel: Int, alpha: Int): Byte = table[(alpha shl 8) or channel]
}
