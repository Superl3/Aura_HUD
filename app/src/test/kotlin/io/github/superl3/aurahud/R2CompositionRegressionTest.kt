package io.github.superl3.aurahud

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.hardware.MediaPhase
import io.github.superl3.aurahud.hardware.MediaState
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSystemClock

/** R2-001: real launcher/reservation plus real Service.onStartCommand.
 * No camera/mic open in rejected paths. Fault injection at the platform
 * promotion call only; no fake ledger or separate lifecycle state machine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R2CompositionRegressionTest {
    @get:Rule val tmp=TemporaryFolder()
    private lateinit var activityController:ActivityController<ComponentActivity>
    private lateinit var serviceController:ServiceController<DeniedPromotionService>
    private lateinit var activity:ComponentActivity
    private lateinit var service:DeniedPromotionService
    private lateinit var manager:NotificationManager
    private val app get()=activity.application
    private val component get()=ComponentName(activity,MediaCaptureService::class.java)
    @Before fun setup() {
        activityController=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity=activityController.get()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS)
        manager=activity.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        serviceController=Robolectric.buildService(DeniedPromotionService::class.java).create()
        service=serviceController.get()
        shadowOf(app).setComponentNameAndServiceForBindService(component,service.onBind(null))
        ProcessMedia.stopCurrent()
    }
    @After fun cleanup() {
        ProcessMedia.stopCurrent()
        serviceController.destroy()
        activityController.pause().stop().destroy()
    }
    private fun reserve():ProcessMedia.Run = checkNotNull(ProcessMedia.startExternal(activity,false)).first
    // Robolectric also records the bind intent in its started-service list.
    // Ignore only that exact actionless binding, not an actual start command.
    private fun nextCaptureStart():Intent? {
        while(true) {
            val intent=shadowOf(app).nextStartedService ?: return null
            if(intent.action==null && intent.component==component) continue
            return intent
        }
    }
    private fun deliverBinding(run:ProcessMedia.Run):Intent {
        run.connection!!.onServiceConnected(component,service.onBind(null))
        assertTrue(run.dispatched)
        val intent=checkNotNull(nextCaptureStart())
        assertEquals(MediaCaptureService.START,intent.action)
        assertEquals(run.token,intent.getStringExtra(MediaCaptureService.TOKEN))
        return intent
    }
    private fun command(action:String,token:String)=Intent(activity,MediaCaptureService::class.java)
        .setAction(action).putExtra(MediaCaptureService.TOKEN,token)
    private fun assertNoCapture(run:ProcessMedia.Run) {
        assertFalse(ProcessMedia.busy())
        assertNull(run.session)
        assertTrue(run.ready.isCompleted)
        assertNull(ProcessMedia.pending(run.token))
        assertFalse(ProcessMedia.externalApproved(run))
    }
    @Test fun disabledChannelRejectsBeforeServiceDispatch() {
        manager.createNotificationChannel(NotificationChannel(MediaCaptureService.CHANNEL,"disabled",
            NotificationManager.IMPORTANCE_NONE))
        assertFalse(ProcessMedia.startRecording(activity,false))
        assertEquals("FOREGROUND_CAPTURE_FAILED",ProcessMedia.issue.value)
        assertFalse(ProcessMedia.busy())
        assertNull(nextCaptureStart())
        assertEquals(0,service.promotions)
    }
    @Test fun idleStartupRecoveryCallsRealEngineAndDoesNotPublishRecoveredFile() {
        val dir=ProcessMedia.recordingDirectory(activity).apply { mkdirs() }
        val stale=java.io.File(dir,".aurahud-stale.mp4.partial").apply {
            writeBytes(byteArrayOf(0,0,0,16,109,100,97,116,1))
            assertTrue(setLastModified(System.currentTimeMillis()-25L*60*60*1000))
        }
        val young=java.io.File(dir,".aurahud-young.mp4.partial").apply { writeBytes(byteArrayOf(1)) }
        val finished=java.io.File(dir,"keep.mp4").apply { writeBytes(byteArrayOf(2)) }
        kotlinx.coroutines.runBlocking { ProcessMedia.recoverIdle(activity) }
        assertFalse(stale.exists())
        val retained=java.io.File(dir,"aurahud-stale.mp4.retained")
        assertTrue(retained.isFile)
        assertArrayEquals(byteArrayOf(0,0,0,16,109,100,97,116,1),retained.readBytes())
        assertTrue(young.exists())
        assertTrue(finished.exists())
        assertEquals("RECOVERED=0 REMOVED=0 RETAINED=1 TIMEOUT=false LIMITED=false FAILED=false",ProcessMedia.recoveryStatus.value)
        assertNull(ProcessMedia.lastFile.value)
        assertFalse(ProcessMedia.busy())
        assertNull(nextCaptureStart())
    }
    @Test fun capturePolicyDistinguishesPermissionAndNotificationFailure() {
        val req=io.github.superl3.aurahud.hardware.MediaCaptureRequest(recordingFile=java.io.File(activity.filesDir,"test.mp4"))
        MediaCaptureService.ensureCaptureChannel(activity)
        assertNull(ProcessMedia.capturePolicyEnd(activity,req))
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        assertEquals(io.github.superl3.aurahud.hardware.MediaEnd.PERMISSION_REQUIRED,ProcessMedia.capturePolicyEnd(activity,req))
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        manager.deleteNotificationChannel(MediaCaptureService.CHANNEL)
        manager.createNotificationChannel(NotificationChannel(MediaCaptureService.CHANNEL,"disabled",NotificationManager.IMPORTANCE_NONE))
        assertEquals(io.github.superl3.aurahud.hardware.MediaEnd.POLICY_STOP,ProcessMedia.capturePolicyEnd(activity,req))
    }
    @Test fun runtimePolicyNeverRecreatesMissingNotificationChannel() {
        val req=io.github.superl3.aurahud.hardware.MediaCaptureRequest(recordingFile=java.io.File(activity.filesDir,"test.mp4"))
        MediaCaptureService.ensureCaptureChannel(activity)
        assertNull(ProcessMedia.capturePolicyEnd(activity,req))
        manager.deleteNotificationChannel(MediaCaptureService.CHANNEL)
        repeat(4) {
            assertEquals(io.github.superl3.aurahud.hardware.MediaEnd.POLICY_STOP,ProcessMedia.capturePolicyEnd(activity,req))
            assertNull(manager.getNotificationChannel(MediaCaptureService.CHANNEL))
        }
    }
    @Test fun exactPreviewLossCannotRearmOrUsePendingKey() {
        val gate=ToolPresentationGate<String>()
        val input=ToolApprovalInput()
        assertFalse(gate.valid("before-submission"))
        assertTrue(gate.arm("preview1"))
        val t=SystemClock.uptimeMillis()
        input.presented(t)
        assertTrue(gate.valid("preview1"))
        assertFalse(gate.valid(null))
        assertFalse(gate.arm("preview2"))
        assertFalse(gate.valid("preview1"))
        val k=KeyEvent(t+700,t+700,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,0)
        assertFalse(input.accept(k,t+700,gate.valid("preview1")))
        assertFalse(input.accept(KeyEvent(t+700,t+701,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,0),t+701,gate.valid("preview1")))
        val fresh=ToolPresentationGate<String>()
        assertTrue(fresh.arm("preview2"))
        assertTrue(fresh.valid("preview2"))
        assertFalse(fresh.valid("preview3"))
        assertFalse(fresh.valid("preview2"))
    }
    @Test fun earlyStopReleasesReservationAndLateBindingCannotDispatch() {
        val run=reserve()
        val connection=run.connection!!
        ProcessMedia.stopCurrent()
        connection.onServiceConnected(component,service.onBind(null))
        assertNoCapture(run)
        assertNull(nextCaptureStart())
        assertEquals(0,service.promotions)
    }
    @Test fun stopAfterDispatchBeforeCommandLeavesNoPromotionObligation() {
        val run=reserve()
        val intent=deliverBinding(run)
        ProcessMedia.stopCurrent()
        assertEquals(Service.START_NOT_STICKY,service.onStartCommand(intent,0,1))
        assertNoCapture(run)
        assertEquals(0,service.promotions)
    }
    @Test fun expiredStartCannotActivate() {
        val run=reserve()
        val intent=deliverBinding(run)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(9))
        assertEquals(Service.START_NOT_STICKY,service.onStartCommand(intent,0,1))
        assertNoCapture(run)
        assertEquals(0,service.promotions)
    }
    @Test fun permissionLossBetweenDispatchAndPromotionRejects() {
        val run=reserve()
        val intent=deliverBinding(run)
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        service.onStartCommand(intent,0,1)
        assertNoCapture(run)
        assertEquals(0,service.promotions)
        assertEquals("FOREGROUND_CAPTURE_FAILED",ProcessMedia.issue.value)
    }
    @Test fun activityPausedBeforeCommandRejects() {
        val run=reserve()
        val intent=deliverBinding(run)
        activityController.pause()
        service.onStartCommand(intent,0,1)
        assertNoCapture(run)
        assertEquals(0,service.promotions)
        activityController.resume()
    }
    @Test fun promotionExceptionAndDuplicateAndStaleStopLeaveNoGrant() {
        val run=reserve()
        val intent=deliverBinding(run)
        service.beforeDenied={
            // Nested delivery exercises the real duplicate/STOP guards while
            // the service owns a run, but before any resource is activated.
            service.onStartCommand(intent,0,2)
            service.onStartCommand(command(MediaCaptureService.STOP,"stale"),0,3)
            assertTrue(ProcessMedia.busy())
            assertFalse(ProcessMedia.externalApproved(run))
            assertNull(run.session)
        }
        assertEquals(Service.START_NOT_STICKY,service.onStartCommand(intent,0,1))
        assertEquals(1,service.promotions)
        assertEquals("FOREGROUND_CAPTURE_FAILED",ProcessMedia.issue.value)
        assertNoCapture(run)
    }
    @Test fun staleStartAndStopCannotRevokeReplacementReservation() {
        val first=reserve()
        val old=deliverBinding(first)
        ProcessMedia.stopCurrent()
        val second=reserve()
        service.onStartCommand(old,0,1)
        service.onStartCommand(command(MediaCaptureService.STOP,first.token),0,2)
        assertTrue(ProcessMedia.busy())
        assertNull(second.session)
        assertFalse(second.ready.isCompleted)
        assertEquals(0,service.promotions)
        ProcessMedia.stopCurrent()
        assertNoCapture(second)
    }
    @Test fun recordingModeAndExactCompletedFileDriveStatus() {
        val file=tmp.newFile("Aura-current.mp4").apply { writeBytes(byteArrayOf(1)) }
        val previous=tmp.newFile("Aura-previous.mp4").apply { writeBytes(byteArrayOf(2)) }
        val local=recordingRequest(file,true,false)
        val aiReady=recordingRequest(file,true,true)
        assertTrue(local.recordAudio)
        assertFalse(local.aiImages)
        assertFalse(local.aiPcm)
        assertTrue(aiReady.aiImages && aiReady.aiPcm)
        val completed=MediaState(1,phase=MediaPhase.FINISHED,completedFile=file)
        val stale=completed.copy(completedFile=previous)
        assertEquals(file,completedRecording(local,completed))
        assertNull(completedRecording(local,stale))
        assertNull(completedRecording(io.github.superl3.aurahud.hardware.MediaCaptureRequest(aiPcm=true),completed))
        assertEquals(RecordingUi.OFF,recordingUi(completed,false,false))
        assertEquals(RecordingUi.FAILED,recordingUi(stale.copy(completedFile=completedRecording(local,stale)),false,true))
        assertEquals(RecordingUi.SAVED,recordingUi(completed,false,true))
        assertEquals(RecordingUi.SALVAGED,recordingUi(completed.copy(phase=MediaPhase.FAILED),false,true))
    }
    private fun key(action:Int, code:Int, down:Long, time:Long, repeats:Int=0)=
        KeyEvent(down,time,action,code,repeats)
    @Test fun approveRequiresFreshDistinctOneUseKeyAndQuietCurrentOwner() {
        val gate=ToolApprovalInput()
        val t=SystemClock.uptimeMillis()+1000
        gate.presented(t)
        assertFalse(gate.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_ENTER,t+800,t+800),t+800,true))
        assertFalse(gate.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_ENTER,t+800,t+810),t+810,true))
        assertFalse(gate.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+50,t+50),t+50,true))
        assertFalse(gate.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+50,t+800),t+800,true))
        assertFalse(gate.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+800,t+800),t+800,false))
        assertFalse(gate.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+800,t+810),t+810,true))
        assertFalse(gate.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+900,t+900),t+900,true))
        assertTrue(gate.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+900,t+910),t+910,true))
        assertFalse(gate.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+900,t+910),t+920,true))
    }
    @Test fun repeatedReplacedExpiredOrCancelledKeyCannotApprove() {
        val t=SystemClock.uptimeMillis()+1000
        val old=ToolApprovalInput().apply { presented(t) }
        old.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+800,t+800),t+800,true)
        old.cancel()
        val replacement=ToolApprovalInput().apply { presented(t+810) }
        assertFalse(old.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+800,t+900),t+900,true))
        assertFalse(replacement.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+800,t+1600),t+1600,true))
        replacement.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+1800,t+1800),t+1800,true)
        replacement.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+1800,t+1900,1),t+1900,true)
        assertFalse(replacement.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+1800,t+2000),t+2000,true))
        assertFalse(replacement.accept(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F2,t+8000,t+8000),t+8000,true))
        assertFalse(replacement.accept(key(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F2,t+8000,t+8010),t+8010,true))
    }
}

class DeniedPromotionService:MediaCaptureService() {
    var promotions=0
    var beforeDenied:()->Unit={}
    override fun promoteCapture(notification:Notification,types:Int) {
        promotions++
        beforeDenied()
        throw SecurityException("Injected promotion denial")
    }
}
