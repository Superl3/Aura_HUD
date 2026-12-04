package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.FakeHardwareProvider
import io.github.superl3.aurahud.contract.HardwareProvider

/** Session B owns real capability detection and providers. Never infer live support from this factory. */
object HardwareModule {
    fun createMock(): HardwareProvider = FakeHardwareProvider()
}
