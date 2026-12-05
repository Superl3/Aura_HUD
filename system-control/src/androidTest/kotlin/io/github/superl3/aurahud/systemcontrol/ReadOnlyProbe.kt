package io.github.superl3.aurahud.systemcontrol

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.Process
import kotlinx.coroutines.runBlocking

/** Device probe: no Activity, capture, settings permission grant, or actual mutation. */
class ReadOnlyProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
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
                // Test permission rejection only when manual brightness is active and no write grant exists.
                val denied = if (!brightness.automatic && !brightness.canWrite) {
                    val desired = if (brightness.level >= 2) brightness.level - 1 else 2
                    controller.execute(SystemCommand.SetBrightness(desired)).status
                        .also { check(it == ControlStatus.PERMISSION_REQUIRED) }.name
                } else "NOT_TESTED"
                "uid=${Process.myUid()} volume=${volume.index}/${volume.max} fixed=${volume.fixed} " +
                    "brightness=${brightness.level} automatic=${brightness.automatic} " +
                    "canWrite=${brightness.canWrite} thermalStatus=${snapshot.thermalStatus} brightnessGuard=$denied"
            }
            out.putString("stream", "V_PROBE_PASS $report\n")
            finish(Activity.RESULT_OK, out)
        } catch (e: Throwable) {
            out.putString("stream", "V_PROBE_FAIL ${e.javaClass.simpleName}\n")
            finish(Activity.RESULT_CANCELED, out)
        }
    }
}
