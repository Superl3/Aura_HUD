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

    @Test fun routeChangeCannotConfirmVolumeWrite() = runTest {
        val f = Fake()
        val before = listOf(MediaOutputDevice(3, 11))
        f.state = f.state.copy(volume = f.state.volume!!.copy(expectedOutputDevices = before, muted = false))
        f.onVolume = { f.state = f.state.copy(volume = f.state.volume!!.copy(
            expectedOutputDevices = listOf(MediaOutputDevice(4, 2)))) }
        val r = f.controller().execute(SystemCommand.SetMediaVolume(12))
        assertEquals(ControlStatus.NOT_CONFIRMED, r.status)
        assertEquals("media_output_route_changed", r.reason)
        assertEquals(12, r.snapshot!!.volume!!.index)
        assertEquals(1, f.writes)
    }

    @Test fun mutedNonzeroVolumeIsNotConfirmedOrAlreadySet() = runTest {
        val f = Fake()
        f.state = f.state.copy(volume = f.state.volume!!.copy(muted = true))
        val c = f.controller()
        assertEquals(ControlStatus.NOT_CONFIRMED, c.execute(SystemCommand.SetMediaVolume(15)).status)
        assertEquals(1, f.writes)
        f.onVolume = { f.state = f.state.copy(volume = f.state.volume!!.copy(muted = false)) }
        assertEquals(ControlStatus.APPLIED_READBACK, c.execute(SystemCommand.SetMediaVolume(12)).status)
    }

    @Test fun systemActionsAreTypedAndOnlyRequested() = runTest {
        val f = Fake()
        val requested = mutableListOf<XrSystemAction>()
        val actions = XrSystemActionExecutor { action, stillAllowed ->
            assertTrue(stillAllowed())
            requested += action
            XrActionOutcome.REQUESTED
        }
        val c = SystemControlController(f, ControlAuthorization { true }, actions)
        assertEquals(ControlStatus.REQUESTED, c.execute(SystemCommand.Recenter).status)
        assertEquals(ControlStatus.REQUESTED, c.execute(SystemCommand.OpenLauncher).status)
        assertEquals(ControlStatus.REQUESTED, c.execute(SystemCommand.OpenQuickSettings).status)
        assertEquals(ControlStatus.NOT_VERIFIED, c.execute(SystemCommand.SetDimming(DimmingLevel.CLEAR)).status)
        assertEquals(ControlStatus.NOT_VERIFIED, c.execute(SystemCommand.ArrangePanels).status)
        assertEquals(listOf(XrSystemAction.RECENTER, XrSystemAction.LAUNCHER,
            XrSystemAction.QUICK_SETTINGS), requested)
        assertEquals(0, f.reads + f.writes + f.launches)
    }

    @Test fun deniedAndRevokedSystemActionsDoNotDispatch() = runTest {
        val f = Fake()
        var allowed = false
        var entered = 0
        var dispatched = 0
        val actions = XrSystemActionExecutor { _, stillAllowed ->
            entered++
            allowed = false
            if (stillAllowed()) {
                dispatched++
                XrActionOutcome.REQUESTED
            } else XrActionOutcome.DENIED
        }
        val c = SystemControlController(f, ControlAuthorization { allowed }, actions)
        assertEquals(ControlStatus.DENIED, c.execute(SystemCommand.Recenter).status)
        assertEquals(0, entered)
        allowed = true
        assertEquals(ControlStatus.DENIED, c.execute(SystemCommand.OpenLauncher).status)
        assertEquals(1, entered)
        assertEquals(0, dispatched)
    }

    @Test fun systemActionFailuresRemainDistinct() = runTest {
        val f = Fake()
        val mappings = mapOf(
            XrActionOutcome.PERMISSION_REQUIRED to ControlStatus.PERMISSION_REQUIRED,
            XrActionOutcome.UNAVAILABLE to ControlStatus.UNAVAILABLE,
            XrActionOutcome.NOT_VERIFIED to ControlStatus.NOT_VERIFIED,
            XrActionOutcome.REJECTED to ControlStatus.NOT_CONFIRMED,
        )
        for ((outcome, status) in mappings) {
            val c = SystemControlController(f, ControlAuthorization { true },
                XrSystemActionExecutor { _, _ -> outcome })
            assertEquals(status, c.execute(SystemCommand.Recenter).status)
        }
    }

}