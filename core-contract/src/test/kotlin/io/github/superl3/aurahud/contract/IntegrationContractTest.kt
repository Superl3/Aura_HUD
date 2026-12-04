package io.github.superl3.aurahud.contract

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class IntegrationContractTest {
    private val dashboard = HudState(HudMode.DASHBOARD, HudContent.Dashboard(FakeData.dashboard()))
    private val voice = HudContent.Message("voice", DataOrigin.MOCK)

    @Test fun menuFirstItemIsSelectionAndPageIndexIsNotTextOffset() {
        assertEquals(FeatureId.MEMO, HudContent.Menu(listOf(FeatureId.MEMO, FeatureId.VOICE)).selectedFeature)
        assertNull(HudContent.Menu(emptyList()).selectedFeature)
        val page = HudContent.Teleprompter("short", 42, DataOrigin.MOCK)
        assertEquals("short", page.text)
        assertEquals(42, page.position)
    }

    @Test fun assistantOwnershipRejectsUtilityAndOldAssistantEmissions() {
        val hud = HudFeatureOwnership()
        val c = hud.currentLease
        assertTrue(hud.publish(c, dashboard))
        val d = hud.beginAssistant(FeatureId.VOICE, voice)
        assertFalse(hud.publish(c, dashboard))
        assertFalse(hud.publish(d, dashboard))
        assertEquals(voice, hud.state.value.content)
        val c2 = hud.returnToUtility(d, dashboard)!!
        assertFalse(hud.publish(d, HudState(HudMode.ACTIVE, voice)))
        assertFalse(hud.publish(c, dashboard))
        assertTrue(hud.publish(c2, HudState()))
    }

    @Test fun hideRevokesAssistantAndOldUtilityLeasesBeforeClearing() {
        val hud = HudFeatureOwnership()
        val c = hud.currentLease
        val d = hud.beginAssistant(FeatureId.CONVERSATE, voice)
        val c2 = hud.hide()
        assertEquals(HudState(), hud.state.value)
        assertFalse(hud.publish(d, HudState(HudMode.ACTIVE, voice)))
        assertNull(hud.returnToUtility(d, dashboard))
        assertFalse(hud.publish(c, dashboard))
        assertTrue(hud.publish(c2, dashboard))
    }

    @Test fun newAssistantLeaseInvalidatesPreviousAssistantEvenForSameFeature() {
        val hud = HudFeatureOwnership()
        val first = hud.beginAssistant(FeatureId.VOICE, voice)
        val second = hud.beginAssistant(FeatureId.VOICE, voice)
        assertFalse(hud.publish(first, HudState(HudMode.ACTIVE, voice)))
        assertTrue(hud.publish(second, HudState(HudMode.ACTIVE, voice)))
    }

    @Test fun microphoneLeaseIsExclusiveAndStaleCloseCannotReleaseNewOwner() {
        val mic = MicrophoneArbiter()
        val pcm = mic.tryAcquire(MicrophoneUse.PCM)!!
        assertNull(mic.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER))
        pcm.close()
        val recognizer = mic.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)!!
        pcm.close()
        assertEquals(MicrophoneUse.SPEECH_RECOGNIZER, mic.owner)
        assertNull(mic.tryAcquire(MicrophoneUse.PCM))
        recognizer.close()
        assertNull(mic.owner)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun cancelledOwnerRetainsMicrophoneThroughSuspendedCleanup() = runTest {
        val mic = MicrophoneArbiter()
        val cleanupEntered = CompletableDeferred<Unit>()
        val cleanupDone = CompletableDeferred<Unit>()
        val task = launch {
            val lease = mic.tryAcquire(MicrophoneUse.PCM)!!
            try { kotlinx.coroutines.awaitCancellation() }
            finally {
                withContext(NonCancellable) {
                    cleanupEntered.complete(Unit)
                    cleanupDone.await()
                    lease.close()
                }
            }
        }
        runCurrent()
        task.cancel()
        cleanupEntered.await()
        try { assertNull(mic.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)) }
        finally { cleanupDone.complete(Unit); task.cancelAndJoin() }
        assertNotNull(mic.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER)?.also { it.close() })
    }

    @Test fun validityDistinguishesOrientationFromPositionAndRejectsUntrackedOrNaN() {
        val pose = NativePoseSample(0f,0f,0f,0f,0f,0f,1f,true,true,true,true)
        assertTrue(pose.usablePose)
        val orientationOnly = pose.copy(positionTracked = false)
        assertTrue(orientationOnly.usableOrientation)
        assertFalse(orientationOnly.usablePose)
        assertFalse(pose.copy(orientationValid = false).usablePose)
        assertFalse(pose.copy(qw = Float.NaN).usableOrientation)
        assertFalse(pose.copy(qw = 0f).usableOrientation)
        assertFalse(NativeHandSample(false,pose,pose).usablePinch)
        assertTrue(NativeHandSample(true,pose,pose).usablePinch)
    }

    @Test fun snapshotIsUnknownUntilAuthoritativeEmptyAndOlderRevisionRejected() {
        val store = CompanionSnapshotStore()
        val g = store.beginAuthenticated()
        assertNull(store.state.value.notifications)
        assertTrue(store.replaceNotifications(g, listOf(FakeData.notification())))
        val old = store.state.value
        assertTrue(store.replaceNotifications(g, emptyList()))
        val now = store.state.value
        assertEquals(emptyList<NotificationData>(), now.notifications)
        assertFalse(now.accepts(old))
        assertTrue(now.accepts(now))
    }

    @Test fun disconnectAndPolicyEpochRejectQueuedSnapshotsAndTextEvenAfterReconnect() {
        val store = CompanionSnapshotStore()
        val g = store.beginAuthenticated()
        val text = CompanionDelivery(g, "synthetic")
        assertTrue(store.replaceNotifications(g, listOf(FakeData.notification())))
        assertTrue(store.replaceDashboard(g, FakeData.dashboard()))
        val queued = store.state.value
        assertNull(queued.dashboard!!.notificationCount)
        assertTrue(store.end(g, ConnectionState.CONNECTING))
        assertNull(store.state.value.notifications)
        assertNull(store.state.value.dashboard)
        assertFalse(store.state.value.accepts(text))
        val fresh = store.beginAuthenticated()
        assertNotSame(g, fresh)
        assertFalse(store.replaceNotifications(g, listOf(FakeData.notification())))
        assertFalse(store.end(g))
        assertFalse(store.state.value.accepts(queued))
        assertFalse(store.state.value.accepts(text))
        assertTrue(store.replaceNotifications(fresh, emptyList()))
        assertTrue(store.state.value.accepts(CompanionDelivery(fresh, "new")))
        store.reset()
        assertFalse(store.state.value.accepts(CompanionDelivery(fresh, "new")))
    }

    @Test fun snapshotCopiesMutableInputAndRejectsDuplicateIds() {
        val store = CompanionSnapshotStore()
        val g = store.beginAuthenticated()
        val input = mutableListOf(FakeData.notification())
        assertTrue(store.replaceNotifications(g, input))
        input.clear()
        assertEquals(1, store.state.value.notifications!!.size)
        try {
            store.replaceNotifications(g, listOf(FakeData.notification(), FakeData.notification()))
            fail("duplicate IDs accepted")
        } catch (_: IllegalArgumentException) {}
        assertEquals(1, store.state.value.notifications!!.size)
    }
}
