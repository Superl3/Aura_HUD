package io.github.superl3.aurahud.renderer
import android.app.Activity

internal object NativeBridge {
    init { System.loadLibrary("aurahud_native") }
    external fun begin(): Long
    external fun active(token: Long): Boolean
    external fun owns(token: Long): Boolean
    external fun cancel(token: Long)
    external fun abandon(token: Long)
    // RGB is sRGB-encoded linear-premultiplied; alpha is linear. Null hides.
    external fun publish(token: Long, rgba: ByteArray?): Boolean
    external fun requestPreview(token: Long, previewId: Long): Boolean
    external fun publishPreview(token: Long, rgba: ByteArray?, previewId: Long): Boolean
    external fun presentationReceipt(token: Long, previewId: Long): Long
    external fun place(token: Long, y: Float, scale: Float): Boolean
    external fun run(activity: Activity, token: Long, callbacks: NativeTrackingCallbacks): Int
}
