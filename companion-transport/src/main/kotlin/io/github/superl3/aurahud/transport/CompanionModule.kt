package io.github.superl3.aurahud.transport

import io.github.superl3.aurahud.contract.CompanionTransport
import io.github.superl3.aurahud.contract.FakeCompanionTransport

/** Session E owns authenticated communication and phone pairing. */
object CompanionModule {
    fun createMock(): CompanionTransport = FakeCompanionTransport()
}
