package io.github.superl3.aurahud.renderer
import android.app.Activity
import android.content.pm.PackageManager
import android.os.SystemClock
import io.github.superl3.aurahud.contract.NativeTrackingSink

/** JNI ABI. No synchronous Main dispatch. Permissions checked before/after locate.
 * Epoch changes even if a rapid pause/resume occurs between two native frames. */
internal class NativeTrackingCallbacks(
    private val activity: Activity,
    private val sinkAt: (Long) -> NativeTrackingSink?,
    private val lifecycleEpoch: () -> Long
) {
    private val ingress=EpochTrackingIngress(sinkAt, ::epoch)
    fun epoch(): Long=lifecycleEpoch().let { if (it >= 0 && sinkAt(it) != null) it else -1L }
    fun permissionMask(): Int {
        if (epoch()<0) return -1
        val head=activity.checkSelfPermission("android.permission.HEAD_TRACKING")==PackageManager.PERMISSION_GRANTED
        val hand=activity.checkSelfPermission("android.permission.HAND_TRACKING")==PackageManager.PERMISSION_GRANTED
        return if (epoch()<0) -1 else ((if (head) 1 else 0) or (if (hand) 2 else 0))
    }
    fun started(expectedEpoch: Long,head: Boolean,hand: Boolean)=ingress.start(expectedEpoch,head,hand)
    fun ended()=ingress.end()
    fun frame(xrTime: Long,expectedEpoch: Long,expectedPermissions: Int,present: Int,
              flags: IntArray,values: FloatArray): Boolean {
        val received=SystemClock.elapsedRealtimeNanos() // Receipt time, not XrTime.
        if (epoch()!=expectedEpoch || permissionMask()!=expectedPermissions || epoch()!=expectedEpoch) return false
        return ingress.frame(expectedEpoch,received,xrTime,present,flags,values)
    }
    fun wantsFullJoints(expectedEpoch: Long): Boolean = ingress.wantsFullJoints(expectedEpoch)
    fun frameExtended(xrTime: Long,expectedEpoch: Long,expectedPermissions: Int,present: Int,
                      flags: IntArray,values: FloatArray,jointFlags: IntArray,jointValues: FloatArray): Boolean {
        val received=SystemClock.elapsedRealtimeNanos()
        if (epoch()!=expectedEpoch || permissionMask()!=expectedPermissions || epoch()!=expectedEpoch) return false
        return ingress.frame(expectedEpoch,received,xrTime,present,flags,values,jointFlags,jointValues)
    }
    fun finish()=ingress.end()
}
