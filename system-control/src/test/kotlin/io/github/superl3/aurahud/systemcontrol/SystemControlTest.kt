package io.github.superl3.aurahud.systemcontrol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SystemControlTest {
    private class Fake : SystemControlBackend {
        var state = SystemSnapshot(MediaVolume(15, 0, 15, false), ScreenBrightness(255, false, true), 2)
        var writes = 0
        var launches = 0
        var reads = 0
        var apply = true
        var fail: RuntimeException? = null
        var onRead: () -> Unit = {}
        var onVolume: (() -> Unit)? = null
        val writeOrder = mutableListOf<Int>()
        override suspend fun snapshot(): SystemSnapshot { reads++; onRead(); return state }
        override suspend fun setMediaVolume(index: Int) {
            fail?.let { throw it }
            writes++
            writeOrder += index
            onVolume?.invoke()
            if (apply) state = state.copy(volume = state.volume!!.copy(index = index))
        }
        override suspend fun setBrightness(level: Int): Boolean {
            writes++
            if (apply) state = state.copy(brightness = state.brightness!!.copy(level = level))
            return apply
        }
        override suspend fun launch(app: ApprovedApp): Boolean { launches++; return apply }
        fun controller() = SystemControlController(this, ControlAuthorization { true })
    }

    @Test fun defaultDenyDoesNotTouchBackend() = runTest {
        val f = Fake()
        val c = SystemControlController(f)
        assertEquals(ControlStatus.DENIED, c.execute(SystemCommand.ReadState).status)
        assertEquals(ControlStatus.DENIED, c.execute(SystemCommand.SetMediaVolume(12)).status)
        assertEquals(0, f.reads + f.writes + f.launches)
    }

    @Test fun stateReadKeepsThermalStatusDistinctFromTemperature() = runTest {
        val f = Fake()
        val r = f.controller().execute(SystemCommand.ReadState)
        assertEquals(ControlStatus.READ, r.status)
        assertEquals(2, r.snapshot!!.thermalStatus)
    }

    @Test fun volumeRequiresReadbackAndDoesNotRetryMutation() = runTest {
        val f = Fake().apply { apply = false }
        val r = f.controller().execute(SystemCommand.SetMediaVolume(13))
        assertEquals(ControlStatus.NOT_CONFIRMED, r.status)
        assertEquals(15, r.snapshot!!.volume!!.index)
        assertEquals(1, f.writes)
        assertEquals(5, f.reads)
    }

    @Test fun volumeWriteConfirmsObservedIndex() = runTest {
        val f = Fake()
        val r = f.controller().execute(SystemCommand.SetMediaVolume(13))
        assertEquals(ControlStatus.APPLIED_READBACK, r.status)
        assertEquals(13, r.snapshot!!.volume!!.index)
        assertEquals(1, f.writes)
    }

    @Test fun invalidFixedAndAlreadySetNeverWrite() = runTest {
        val f = Fake()
        val c = f.controller()
        assertEquals(ControlStatus.INVALID, c.execute(SystemCommand.SetMediaVolume(-1)).status)
        assertEquals(ControlStatus.INVALID, c.execute(SystemCommand.SetMediaVolume(16)).status)
        assertEquals(ControlStatus.ALREADY_SET, c.execute(SystemCommand.SetMediaVolume(15)).status)
        f.state = f.state.copy(volume = f.state.volume!!.copy(fixed = true))
        assertEquals(ControlStatus.UNAVAILABLE, c.execute(SystemCommand.SetMediaVolume(10)).status)
        assertEquals(0, f.writes)
    }

    @Test fun brightnessRequiresPermissionAndManualMode() = runTest {
        val f = Fake()
        val c = f.controller()
        f.state = f.state.copy(brightness = ScreenBrightness(255, false, false))
        assertEquals(ControlStatus.PERMISSION_REQUIRED, c.execute(SystemCommand.SetBrightness(200)).status)
        f.state = f.state.copy(brightness = ScreenBrightness(255, true, true))
        assertEquals(ControlStatus.UNAVAILABLE, c.execute(SystemCommand.SetBrightness(200)).status)
        assertEquals(ControlStatus.INVALID, c.execute(SystemCommand.SetBrightness(0)).status)
        assertEquals(ControlStatus.INVALID, c.execute(SystemCommand.SetBrightness(256)).status)
        assertEquals(0, f.writes)
    }

    @Test fun brightnessWriteAndRestore() = runTest {
        val f = Fake()
        val c = f.controller()
        assertEquals(ControlStatus.APPLIED_READBACK, c.execute(SystemCommand.SetBrightness(245)).status)
        assertEquals(245, f.state.brightness!!.level)
        assertEquals(ControlStatus.APPLIED_READBACK, c.execute(SystemCommand.SetBrightness(255)).status)
        assertEquals(255, f.state.brightness!!.level)
    }

    @Test fun revokedAuthorizationAfterReadDoesNotWrite() = runTest {
        val f = Fake()
        var allowed = true
        f.onRead = { allowed = false }
        val c = SystemControlController(f, ControlAuthorization { allowed })
        assertEquals(ControlStatus.DENIED, c.execute(SystemCommand.SetMediaVolume(12)).status)
        assertEquals(0, f.writes)
    }

    @Test fun missingStateAndDeniedPlatformFailClosed() = runTest {
        val f = Fake()
        val c = f.controller()
        f.state = f.state.copy(volume = null)
        assertEquals(ControlStatus.UNAVAILABLE, c.execute(SystemCommand.SetMediaVolume(12)).status)
        f.state = f.state.copy(volume = MediaVolume(15, 0, 15, false))
        f.fail = SecurityException("private error")
        val r = c.execute(SystemCommand.SetMediaVolume(12))
        assertEquals(ControlStatus.PERMISSION_REQUIRED, r.status)
        assertEquals("platform_permission_denied", r.reason)
    }

    @Test fun cancellationPropagates() = runTest {
        val f = Fake()
        f.fail = CancellationException("cancel")
        try {
            f.controller().execute(SystemCommand.SetMediaVolume(12))
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
    }

    @Test fun launchIsRequestNotForegroundConfirmation() = runTest {
        val f = Fake()
        val c = f.controller()
        assertEquals(ControlStatus.REQUESTED, c.execute(SystemCommand.Launch(ApprovedApp.YOUTUBE_XR)).status)
        f.apply = false
        assertEquals(ControlStatus.UNAVAILABLE, c.execute(SystemCommand.Launch(ApprovedApp.MAPS_2D)).status)
        assertEquals(2, f.launches)
    }

    @Test fun xrActionsHaveNoSpeculativeExecutionPath() = runTest {
        val f = Fake()
        val c = f.controller()
        val commands = listOf(SystemCommand.SetDimming(DimmingLevel.CLEAR), SystemCommand.Recenter,
            SystemCommand.ArrangePanels, SystemCommand.OpenLauncher)
        for (command in commands) assertEquals(ControlStatus.NOT_VERIFIED, c.execute(command).status)
        assertEquals(0, f.reads + f.writes + f.launches)
    }

    @Test fun concurrentRequestsAreSerialized() = runTest {
        val f = Fake().apply { apply = false }
        val c = f.controller()
        val first = async { c.execute(SystemCommand.SetMediaVolume(11)) }
        val second = async { c.execute(SystemCommand.SetMediaVolume(12)) }
        assertEquals(ControlStatus.NOT_CONFIRMED, first.await().status)
        assertEquals(ControlStatus.NOT_CONFIRMED, second.await().status)
        assertEquals(listOf(11, 12), f.writeOrder)
        assertEquals(2, f.writes)
    }
}
