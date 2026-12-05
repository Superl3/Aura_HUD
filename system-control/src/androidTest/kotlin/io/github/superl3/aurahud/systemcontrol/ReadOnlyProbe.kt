package io.github.superl3.aurahud.systemcontrol

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.os.Build
import android.os.Bundle
import android.os.Process
import kotlinx.coroutines.runBlocking

/** Separate test-only APK. No mutation by default; explicit trial argument required. */
class ReadOnlyProbe : Instrumentation() {
    private var trial: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        trial = arguments?.getString("trial")
        start()
    }

    override fun onStart() {
        val out = Bundle()
        try {
            val backend = AndroidSystemControl(targetContext)
            val report = runBlocking {
                val controller = SystemControlController(backend, ControlAuthorization { true })
                val read = controller.execute(SystemCommand.ReadState)
                check(read.status == ControlStatus.READ)
                val snapshot = checkNotNull(read.snapshot)
                val volume = checkNotNull(snapshot.volume)
                val brightness = checkNotNull(snapshot.brightness)
                check(volume.index in volume.min..volume.max)
                check(brightness.level in 0..255)
                checkNotNull(snapshot.thermalStatus)
                check(SystemControlController(backend).execute(SystemCommand.ReadState).status == ControlStatus.DENIED)
                val denied = if (!brightness.automatic && !brightness.canWrite) {
                    val desired = if (brightness.level >= 2) brightness.level - 1 else 2
                    controller.execute(SystemCommand.SetBrightness(desired)).status
                        .also { check(it == ControlStatus.PERMISSION_REQUIRED) }.name
                } else "NOT_TESTED"
                val noService = SystemControlController(backend, ControlAuthorization { true },
                    AndroidAccessibilitySystemActions { null })
                check(noService.execute(SystemCommand.OpenQuickSettings).status == ControlStatus.PERMISSION_REQUIRED)
                val labelsAvailable = if (Build.FINGERPRINT == XrActionPolicy.INSPECTED_FINGERPRINT) {
                    listOf(XrSystemAction.LAUNCHER, XrSystemAction.RECENTER).all { action ->
                        val binding = checkNotNull(XrActionPolicy.binding(action, Build.FINGERPRINT))
                        !systemUiLabel(targetContext, checkNotNull(binding.requiredLabelResource)).isNullOrBlank()
                    }
                } else false
                val trialReport = when (trial) {
                    null -> "trial=NONE"
                    "volume" -> volumeTrial(controller, volume)
                    // Instrumentation's public test automation connection is not a production
                    // permission or a substitute for a user-enabled accessibility service.
                    "recenter" -> {
                        check(Build.FINGERPRINT == XrActionPolicy.INSPECTED_FINGERPRINT)
                        check(labelsAvailable)
                        val action = checkNotNull(XrActionPolicy.binding(XrSystemAction.RECENTER, Build.FINGERPRINT))
                        val automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                        "testRecenterRequested=${automation.performGlobalAction(action.id)}"
                    }
                    else -> error("Unknown trial")
                }
                "uid=${Process.myUid()} volume=${volume.index}/${volume.max} fixed=${volume.fixed} muted=${volume.muted} " +
                    "expectedOutputTypes=${volume.expectedOutputDevices?.map { it.type }} " +
                    "brightness=${brightness.level} automatic=${brightness.automatic} " +
                    "canWrite=${brightness.canWrite} thermalStatus=${snapshot.thermalStatus} brightnessGuard=$denied xrLabelsAvailable=$labelsAvailable $trialReport"
            }
            out.putString("stream", "V_PROBE_PASS $report\n")
            finish(Activity.RESULT_OK, out)
        } catch (e: Throwable) {
            out.putString("stream", "V_PROBE_FAIL ${e.javaClass.simpleName}\n")
            finish(Activity.RESULT_CANCELED, out)
        }
    }

    private suspend fun volumeTrial(controller: SystemControlController, before: MediaVolume): String {
        check(!before.fixed && before.muted == false && before.index > before.min)
        check(!before.expectedOutputDevices.isNullOrEmpty())
        var result: ControlResult? = null
        var restored: MediaVolume? = null
        try {
            result = controller.execute(SystemCommand.SetMediaVolume(before.index - 1))
        } finally {
            val current = controller.execute(SystemCommand.ReadState).snapshot?.volume
            if (current != null && current.expectedOutputDevices == before.expectedOutputDevices &&
                (current.index != before.index || current.muted != before.muted))
                controller.execute(SystemCommand.SetMediaVolume(before.index))
            restored = controller.execute(SystemCommand.ReadState).snapshot?.volume
            check(restored?.index == before.index && restored?.muted == before.muted &&
                restored?.expectedOutputDevices == before.expectedOutputDevices)
        }
        return "volumeTrial=${result?.status} observed=${result?.snapshot?.volume?.index} restored=${restored?.index}"
    }
}
