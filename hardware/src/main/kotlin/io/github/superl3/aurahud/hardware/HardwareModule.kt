package io.github.superl3.aurahud.hardware

import android.content.Context
import io.github.superl3.aurahud.contract.*
object HardwareModule {
    fun createMock(): HardwareProvider = FakeHardwareProvider()
    fun create(context: Context, gestures: GestureConfig = GestureConfig(),
        pinch: PinchConfig = PinchConfig()): LiveHardware =
        LiveHardware(context.applicationContext, gestures, pinch)
}
