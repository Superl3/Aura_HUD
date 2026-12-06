package io.github.superl3.aurahud

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.activity.ComponentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Run ONLY against unmodified 9b661c1 product code in a separate checkout.
 * A PASS reproduces the audited broken behavior, not a product success.
 * Robolectric cannot reproduce Android's system_server fatal timeout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R2BaselineCaptureProbe {
    private fun approvedActivity():ComponentActivity {
        val a=Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        shadowOf(a.application).grantPermissions(Manifest.permission.CAMERA,Manifest.permission.POST_NOTIFICATIONS)
        return a
    }

    @Test fun disabledChannelDispatchesFgsThenExitsWithoutPromotion() {
        val a=approvedActivity()
        val manager=a.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("aurahud_media","disabled",
            NotificationManager.IMPORTANCE_NONE))
        assertTrue("Original launcher incorrectly accepts disabled channel",
            ProcessMedia.startRecording(a,false))
        val intent=checkNotNull(shadowOf(a.application).nextStartedService)
        assertEquals(MediaCaptureService.START,intent.action)
        assertTrue(ProcessMedia.busy())
        val service=Robolectric.buildService(MediaCaptureService::class.java).create().get()
        service.onStartCommand(intent,0,1)
        assertNull("No foreground promotion despite dispatched startForegroundService",
            shadowOf(service).lastForegroundNotification)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertEquals("FOREGROUND_CAPTURE_FAILED",ProcessMedia.issue.value)
        assertFalse(ProcessMedia.busy())
    }

    @Test fun stopBeforeDispatchRetainsBusyAndServiceExitsWithoutPromotion() {
        val a=approvedActivity()
        assertTrue(ProcessMedia.startRecording(a,false))
        val intent=checkNotNull(shadowOf(a.application).nextStartedService)
        ProcessMedia.stopCurrent()
        assertTrue("Original early stop retains reservation",ProcessMedia.busy())
        val service=Robolectric.buildService(MediaCaptureService::class.java).create().get()
        service.onStartCommand(intent,0,1)
        assertNull(shadowOf(service).lastForegroundNotification)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }
}
