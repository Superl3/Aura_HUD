package io.github.superl3.aurahud.systemcontrol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** No shell strings, arbitrary intents, package names, or model-supplied grants. */
sealed interface SystemCommand {
    data object ReadState : SystemCommand
    data class SetMediaVolume(val index: Int) : SystemCommand
    data class SetBrightness(val level: Int) : SystemCommand
    data class Launch(val app: ApprovedApp) : SystemCommand
    data class SetDimming(val level: DimmingLevel) : SystemCommand
    data object Recenter : SystemCommand
    data object ArrangePanels : SystemCommand
    data object OpenLauncher : SystemCommand
    data object OpenQuickSettings : SystemCommand
}
enum class ApprovedApp(val packageName: String) {
    YOUTUBE_XR("com.google.android.apps.youtube.xr"),
    MAPS_2D("com.google.android.apps.maps"),
}
enum class DimmingLevel { CLEAR, LEVEL_1, LEVEL_2, LEVEL_3, DARKEST }
/** Predicted media route from public AudioManager API, not actual playback routing. */
data class MediaOutputDevice(val id: Int, val type: Int)
data class MediaVolume(
    val index: Int, val min: Int, val max: Int, val fixed: Boolean,
    val muted: Boolean? = null,
    val expectedOutputDevices: List<MediaOutputDevice>? = null,
)
data class ScreenBrightness(val level: Int, val automatic: Boolean, val canWrite: Boolean)
data class SystemSnapshot(
    val volume: MediaVolume?,
    val brightness: ScreenBrightness?,
    /** Android PowerManager status, not a temperature in degrees. */
    val thermalStatus: Int?,
)
enum class ControlStatus {
    READ, APPLIED_READBACK, ALREADY_SET, REQUESTED, NOT_CONFIRMED,
    DENIED, INVALID, PERMISSION_REQUIRED, UNAVAILABLE, NOT_VERIFIED, ERROR,
}
data class ControlResult(
    val status: ControlStatus,
    val reason: String,
    val snapshot: SystemSnapshot? = null,
)
/** Provided only by trusted app composition. Default denies every operation. */
fun interface ControlAuthorization {
    fun allows(command: SystemCommand): Boolean
}
interface SystemControlBackend {
    suspend fun snapshot(): SystemSnapshot
    suspend fun setMediaVolume(index: Int)
    suspend fun setBrightness(level: Int): Boolean
    suspend fun launch(app: ApprovedApp): Boolean
}

/** One instance per composition; serializes commands, never retries writes. */
class SystemControlController(
    private val backend: SystemControlBackend,
    private val authorization: ControlAuthorization = ControlAuthorization { false },
    private val xrActions: XrSystemActionExecutor? = null,
) {
    private val lock = Mutex()
    suspend fun execute(command: SystemCommand): ControlResult = lock.withLock {
        try {
            if (!authorization.allows(command)) return@withLock result(ControlStatus.DENIED, "authorization_required")
            when (command) {
                SystemCommand.ReadState -> result(ControlStatus.READ, "state_read", backend.snapshot())
                is SystemCommand.SetMediaVolume -> setVolume(command)
                is SystemCommand.SetBrightness -> setBrightness(command)
                is SystemCommand.Launch -> {
                    if (!authorization.allows(command)) result(ControlStatus.DENIED, "authorization_revoked")
                    else if (backend.launch(command.app)) result(ControlStatus.REQUESTED, "activity_start_requested")
                    else result(ControlStatus.UNAVAILABLE, "approved_app_unavailable")
                }
                SystemCommand.Recenter -> executeXr(command, XrSystemAction.RECENTER)
                SystemCommand.OpenLauncher -> executeXr(command, XrSystemAction.LAUNCHER)
                SystemCommand.OpenQuickSettings -> executeXr(command, XrSystemAction.QUICK_SETTINGS)
                is SystemCommand.SetDimming, SystemCommand.ArrangePanels ->
                    result(ControlStatus.NOT_VERIFIED, "xr_system_path_not_verified")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            result(ControlStatus.PERMISSION_REQUIRED, "platform_permission_denied")
        } catch (_: RuntimeException) {
            result(ControlStatus.ERROR, "platform_error")
        }
    }

    private suspend fun executeXr(command: SystemCommand, action: XrSystemAction): ControlResult {
        val executor = xrActions ?: return result(ControlStatus.NOT_VERIFIED, "xr_system_path_not_configured")
        return when (executor.execute(action) { authorization.allows(command) }) {
            XrActionOutcome.REQUESTED -> result(ControlStatus.REQUESTED, "system_action_requested")
            XrActionOutcome.PERMISSION_REQUIRED -> result(ControlStatus.PERMISSION_REQUIRED, "accessibility_service_required")
            XrActionOutcome.UNAVAILABLE -> result(ControlStatus.UNAVAILABLE, "system_action_not_advertised")
            XrActionOutcome.NOT_VERIFIED -> result(ControlStatus.NOT_VERIFIED, "xr_firmware_not_verified")
            XrActionOutcome.DENIED -> result(ControlStatus.DENIED, "authorization_revoked")
            XrActionOutcome.REJECTED -> result(ControlStatus.NOT_CONFIRMED, "system_action_rejected")
        }
    }

    private suspend fun setVolume(command: SystemCommand.SetMediaVolume): ControlResult {
        val initial = backend.snapshot()
        val volume = initial.volume ?: return result(ControlStatus.UNAVAILABLE, "volume_unavailable", initial)
        if (command.index !in volume.min..volume.max) return result(ControlStatus.INVALID, "volume_out_of_range", initial)
        if (command.index == volume.index && (command.index == 0 || volume.muted != true)) return result(ControlStatus.ALREADY_SET, "volume_already_set", initial)
        if (volume.fixed) return result(ControlStatus.UNAVAILABLE, "volume_fixed", initial)
        if (!authorization.allows(command)) return result(ControlStatus.DENIED, "authorization_revoked")
        backend.setMediaVolume(command.index)
        return confirm(invalidated = { observed ->
            if (volume.expectedOutputDevices != null &&
                observed.volume?.expectedOutputDevices != volume.expectedOutputDevices)
                "media_output_route_changed" else null
        }) { observed ->
            observed.volume?.let { it.index == command.index &&
                (command.index == 0 || it.muted != true) } == true
        }
    }

    private suspend fun setBrightness(command: SystemCommand.SetBrightness): ControlResult {
        if (command.level !in 1..255) return result(ControlStatus.INVALID, "brightness_out_of_range")
        val initial = backend.snapshot()
        val brightness = initial.brightness ?: return result(ControlStatus.UNAVAILABLE, "brightness_unavailable", initial)
        if (brightness.automatic) return result(ControlStatus.UNAVAILABLE, "automatic_brightness_enabled", initial)
        if (!brightness.canWrite) return result(ControlStatus.PERMISSION_REQUIRED, "write_settings_required", initial)
        if (command.level == brightness.level) return result(ControlStatus.ALREADY_SET, "brightness_already_set", initial)
        if (!authorization.allows(command)) return result(ControlStatus.DENIED, "authorization_revoked")
        if (!backend.setBrightness(command.level)) return result(ControlStatus.ERROR, "settings_write_rejected")
        return confirm { it.brightness?.let { b -> !b.automatic && b.level == command.level } == true }
    }

    private suspend fun confirm(
        invalidated: (SystemSnapshot) -> String? = { null },
        matches: (SystemSnapshot) -> Boolean,
    ): ControlResult {
        // ADB returned successful writes while Puck media volume did not change.
        // Readbacks establish settings state, not optical or acoustic measurements.
        var observed = backend.snapshot()
        repeat(3) {
            invalidated(observed)?.let { return result(ControlStatus.NOT_CONFIRMED, it, observed) }
            if (matches(observed)) return result(ControlStatus.APPLIED_READBACK, "readback_matches", observed)
            delay(150)
            observed = backend.snapshot()
        }
        invalidated(observed)?.let { return result(ControlStatus.NOT_CONFIRMED, it, observed) }
        return if (matches(observed)) result(ControlStatus.APPLIED_READBACK, "readback_matches", observed)
        else result(ControlStatus.NOT_CONFIRMED, "readback_mismatch", observed)
    }

    private fun result(status: ControlStatus, reason: String, snapshot: SystemSnapshot? = null) =
        ControlResult(status, reason, snapshot)
}
