package io.github.superl3.aurahud.transport

import android.content.Context
import io.github.superl3.aurahud.contract.CompanionTransport
import io.github.superl3.aurahud.contract.FakeCompanionTransport

object CompanionModule {
    fun createMock(): CompanionTransport = FakeCompanionTransport()
    fun create(context: Context): PuckCompanionTransport = PuckCompanionTransport(context)
}
