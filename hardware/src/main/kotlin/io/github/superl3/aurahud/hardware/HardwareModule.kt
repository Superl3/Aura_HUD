package io.github.superl3.aurahud.hardware

import android.content.Context
import io.github.superl3.aurahud.contract.*
object HardwareModule {
    fun createMock(): HardwareProvider = FakeHardwareProvider()
    /** M must inject the same process-scoped provider used by D, including Activity replacement. */
    fun create(context: Context, microphone: MicrophoneLeaseProvider,
        gestures: GestureConfig = GestureConfig(), pinch: PinchConfig = PinchConfig()): LiveHardware =
        LiveHardware(context.applicationContext, gestures, pinch, microphone)
}
