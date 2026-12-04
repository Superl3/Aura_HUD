package io.github.superl3.aurahud.contract

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ContractTest {
    @Test fun hiddenByDefaultAndToggleReturnsToHidden() {
        val initial = HudState()
        assertEquals(HudMode.HIDDEN, initial.mode)
        assertEquals(HudContent.None, initial.content)
        val shown = initial.reduce(HudAction.Toggle(FakeData.dashboard()))
        assertEquals(HudMode.DASHBOARD, shown.mode)
        assertEquals(initial, shown.reduce(HudAction.Toggle(FakeData.dashboard())))
    }
    @Test fun menuAndActiveHideWithoutRetainingContent() {
        val menu = HudState().reduce(HudAction.OpenMenu)
        assertEquals(HudMode.MENU, menu.mode)
        val active = menu.reduce(HudAction.ShowContent(HudContent.Memo("demo", DataOrigin.MOCK)))
        assertEquals(HudMode.ACTIVE, active.mode)
        assertEquals(HudState(), active.reduce(HudAction.Hide))
    }
    @Test(expected = IllegalArgumentException::class)
    fun mismatchedModeRejected() { HudState(HudMode.HIDDEN, HudContent.Dashboard(FakeData.dashboard())) }
    @Test fun fakeSensorAndSpeechProvenance() = runTest {
        val hw = FakeHardwareProvider()
        assertEquals(DataOrigin.MOCK, hw.capabilities.value.origin)
        assertEquals(DataOrigin.MOCK, hw.headPose.poses().first().origin)
        assertEquals(320, hw.audio.frames().first().pcm.size)
        assertEquals(DataOrigin.MOCK, hw.camera.frames().first().origin)
        assertEquals(DataOrigin.MOCK, FakeSpeechProvider().transcribe(hw.audio, "ko-KR").first().origin)
    }
    @Test fun fakeServiceResultsAreMarked() = runTest {
        val tr = FakeTranslationProvider().translate("test", "en", "ko")
        assertTrue(tr is ProviderResult.Success && tr.origin == DataOrigin.MOCK)
        val ai = FakeAssistantProvider().respond("test", "en")
        assertTrue(ai is ProviderResult.Success && ai.origin == DataOrigin.MOCK)
    }
    @Test fun transportFailsClosedWhenDisconnected() = runTest {
        val transport = FakeCompanionTransport()
        val message = CompanionMessage.Notification(FakeData.notification())
        assertTrue(transport.send(message) is ProviderResult.Unavailable)
        assertTrue(transport.connect(CompanionPeer("fake-peer")) is ProviderResult.Success)
        assertEquals(ConnectionState.CONNECTED, transport.connection.value)
        assertEquals(ProviderResult.Success(Unit, DataOrigin.MOCK), transport.send(message))
        transport.disconnect()
        assertEquals(ConnectionState.DISCONNECTED, transport.connection.value)
        assertTrue(transport.send(message) is ProviderResult.Unavailable)
    }
}
