package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.renderer.XrBackend
import io.github.superl3.aurahud.renderer.XrSessionOwnership
import io.github.superl3.aurahud.utility.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** Actual C controller + M coordinator + M0 contracts; renderer is an in-memory recorder.
 * These tests do not exercise Android Activity lifecycle, OpenXR, media devices or TLS. */
class LiveCompositionTest {
    private class Clock : UtilityEnvironment {
        var time = 0L
        override val origin = DataOrigin.DEVICE
        override fun wallMillis() = 1_800_000_000_000L + time
        override fun elapsedMillis() = time
        override fun batteryPercent() = 62
    }
    private class Store : MemoStore {
        override val origin = DataOrigin.DEVICE
        override suspend fun load() = "sample memo"
        override suspend fun save(text: String) = Unit
    }
    private class Fixture {
        val clock = Clock()
        val ownership = HudFeatureOwnership()
        val utility = UtilityController(clock, Store(), Locale.US, ownership = ownership)
        val store = CompanionSnapshotStore()
        val transport = object : AuthenticatedCompanionTransport {
            override val authenticatedState = store.state
            override val connection = kotlinx.coroutines.flow.MutableStateFlow(ConnectionState.DISCONNECTED)
            override val incoming = kotlinx.coroutines.flow.emptyFlow<CompanionMessage>()
            override suspend fun connect(peer: CompanionPeer): ProviderResult<Unit> = ProviderResult.Unavailable("test")
            override suspend fun disconnect() { store.reset() }
            override suspend fun send(message: CompanionMessage): ProviderResult<Unit> = ProviderResult.Unavailable("test")
        }
        val boundary = CompanionBoundary { store.state.value }
        val rendered = mutableListOf<HudState>()
        val started = mutableListOf<HudOwnerLease>()
        var cleared = 0
        var selections = 0
        val m = LiveComposition(utility, clock::elapsedMillis, { rendered.add(it) }, boundary,
            { _, lease -> started.add(lease) }, { cleared++ }, { selections++ }, ownership = ownership)
        fun start() { m.resume(); utility.bindCompanion(transport) }
        fun input(kind: InputKind, source: InputSource = InputSource.KEYBOARD) =
            m.input(InputEvent(source, kind, clock.time * 1_000_000))
        fun advance(ms: Long) { clock.time += ms; m.tick() }
        fun notify(id: String = "test") = NotificationData(id, "Test", "Synthetic test text",
            null, 1, DataOrigin.COMPANION)
        fun notificationState(n: NotificationData) = HudState(HudMode.ACTIVE, HudContent.Notifications(listOf(n)))
    }

    @Test fun realtimeDeadlineCannotBeExtendedByFeedbackOrLateInput() {
        val f=Fixture(); f.start()
        f.m.openRealtime(FeatureId.ASSISTANT)
        val lease=f.m.lease
        assertEquals(HudOwner.ASSISTANT,lease.owner)
        f.advance(119_000)
        assertEquals(lease,f.m.lease)
        f.input(InputKind.SELECT)
        f.m.redrawForFeedback()
        f.advance(1_001)
        assertEquals(HudMode.HIDDEN,f.m.state.mode)
        assertFalse(f.m.publishAssistant(lease,HudContent.Message("late",DataOrigin.DEVICE)))
    }

    @Test fun wristQuickMenuCannotStealRealtimeOwnership() {
        val f=Fixture(); f.start()
        f.m.openRealtime(FeatureId.ASSISTANT)
        val lease=f.m.lease
        f.m.showQuickMenu()
        assertEquals(lease,f.m.lease)
        f.input(InputKind.BACK)
        f.m.showQuickMenu()
        assertEquals(HudMode.MENU,f.m.state.mode)
        assertEquals(HudOwner.UTILITY,f.m.lease.owner)
    }

    @Test fun initialHiddenAndSingleSelectBackDispatch() {
        val f = Fixture()
        f.start()
        assertEquals(HudState(), f.m.state)
        f.input(InputKind.SELECT)
        assertEquals(HudMode.HIDDEN, f.m.state.mode)
        f.input(InputKind.TOGGLE)
        assertEquals(HudMode.DASHBOARD, f.m.state.mode)
        f.input(InputKind.SELECT)
        assertEquals(HudMode.MENU, f.m.state.mode)
        f.input(InputKind.NEXT)
        assertEquals(FeatureId.MEMO, (f.m.state.content as HudContent.Menu).selectedFeature)
        f.input(InputKind.SELECT)
        assertTrue(f.m.state.content is HudContent.Memo)
        f.input(InputKind.BACK)
        assertEquals(HudMode.MENU, f.m.state.mode)
        f.input(InputKind.BACK)
        assertEquals(HudMode.DASHBOARD, f.m.state.mode)
    }

    @Test fun s6RightPinchWakesWithoutHeadCalibrationThenEntersMenu() {
        val f = Fixture(); f.start()
        fun pinch() {
            val event = InputEvent(InputSource.HAND_TRACKING, InputKind.SELECT, 1_000_000_000)
            val routed = S6GestureNavigation.route(event, f.m.state.mode, f.m.lease.owner,
                true, false, true, 1_001_000_000)
            assertNotNull(routed)
            f.m.input(routed!!)
        }
        pinch()
        assertEquals(HudMode.DASHBOARD, f.m.state.mode)
        pinch()
        assertEquals(HudMode.MENU, f.m.state.mode)
        f.advance(15_001)
        assertEquals(HudMode.HIDDEN, f.m.state.mode)
        pinch()
        assertEquals(HudMode.DASHBOARD, f.m.state.mode)
    }
    @Test fun s6RejectsStaleLostOrUncalibratedHeadAndAssistantSelect() {
        val hand = InputEvent(InputSource.HAND_TRACKING, InputKind.SELECT, 1_000_000_000)
        val head = hand.copy(source=InputSource.HEAD_GESTURE,kind=InputKind.TOGGLE)
        val left = hand.copy(kind=InputKind.NEXT)
        fun route(e: InputEvent, mode: HudMode = HudMode.HIDDEN, owner: HudOwner = HudOwner.UTILITY,
                  active: Boolean = true, headReady: Boolean = false, handReady: Boolean = true,
                  now: Long = 1_001_000_000) =
            S6GestureNavigation.route(e,mode,owner,active,headReady,handReady,now)
        assertNull(route(hand,active=false))
        assertNull(route(hand,handReady=false))
        assertNull(route(hand,now=1_301_000_000))
        assertNull(route(left))
        assertNull(route(head))
        assertEquals(InputKind.TOGGLE, route(head,headReady=true)?.kind)
        assertNull(route(hand,HudMode.ACTIVE,HudOwner.ASSISTANT))
        assertEquals(InputKind.BACK, route(head.copy(kind=InputKind.BACK),
            HudMode.ACTIVE,HudOwner.ASSISTANT,headReady=true)?.kind)
    }

    @Test fun feedbackRefreshDoesNotWakeOrExtendIdleAndRechecksPrivateData() {
        val f=Fixture(); f.start()
        val count=f.rendered.size
        f.m.redrawForFeedback()
        assertEquals(count,f.rendered.size)
        f.m.showDashboard()
        f.clock.time=14_999
        repeat(5) { f.m.redrawForFeedback() }
        f.advance(1)
        assertEquals(HudMode.HIDDEN,f.m.state.mode)
        val g=f.store.beginAuthenticated()
        f.store.replaceNotifications(g,listOf(f.notify()))
        f.m.openFeature(FeatureId.NOTIFICATIONS)
        assertTrue(f.m.state.content is HudContent.Notifications)
        f.store.end(g)
        f.m.redrawForFeedback()
        assertFalse(f.m.state.content is HudContent.Notifications)
    }

    @Test fun dashboardUsesActualControllerAndUnknownPhoneCount() {
        val f = Fixture()
        f.start(); f.m.showDashboard()
        val data = (f.m.state.content as HudContent.Dashboard).data
        assertEquals(62, data.batteryPercent)
        assertNull(data.notificationCount)
        assertEquals(DataOrigin.DEVICE, data.origin)
    }
    @Test fun selectionDelegatesToAssistantOnce() {
        val f = Fixture()
        f.start(); f.input(InputKind.TOGGLE); f.input(InputKind.SELECT)
        repeat(3) { f.input(InputKind.NEXT) }
        f.input(InputKind.SELECT)
        assertEquals(HudOwner.ASSISTANT, f.m.lease.owner)
        assertEquals(FeatureId.VOICE, f.m.lease.feature)
        assertEquals(1, f.started.size)
        f.input(InputKind.SELECT)
        assertEquals(1, f.selections)
        assertEquals(1, f.started.size)
    }
    @Test fun assistantRejectsLateUtilityAndOldAssistantAfterReturn() {
        val f = Fixture()
        f.start(); f.m.showDashboard()
        val c = f.m.lease
        f.m.openFeature(FeatureId.VOICE)
        val d = f.m.lease
        assertFalse(f.m.syncUtility(captured = c))
        assertTrue(f.m.publishAssistant(d, HudContent.Transcript(TranscriptData("test", "en-US", false, DataOrigin.DEVICE))))
        f.input(InputKind.BACK)
        assertEquals(HudMode.MENU, f.m.state.mode)
        assertNotSame(c, f.m.lease)
        assertEquals(1, f.cleared)
        assertFalse(f.m.publishAssistant(d, HudContent.Message("late", DataOrigin.DEVICE)))
        assertFalse(f.m.syncUtility(captured = c))
        f.m.openFeature(FeatureId.ASSISTANT)
        assertFalse(f.m.publishAssistant(d, HudContent.Message("old", DataOrigin.DEVICE)))
    }
    @Test fun streamingCannotExtendDeadlineOrWakeHidden() {
        val f = Fixture()
        f.start(); f.m.openFeature(FeatureId.VOICE)
        val d = f.m.lease
        repeat(14) {
            f.advance(1000)
            assertTrue(f.m.publishAssistant(d, HudContent.Message("stream", DataOrigin.DEVICE)))
        }
        f.advance(1000)
        assertEquals(HudMode.HIDDEN, f.m.state.mode)
        assertFalse(f.m.publishAssistant(d, HudContent.Message("late", DataOrigin.DEVICE)))
    }
    @Test fun intentionalInputExtendsAssistantDeadlineButNotDoubleDispatch() {
        val f = Fixture()
        f.start(); f.m.openFeature(FeatureId.ASSISTANT)
        f.advance(14_000); f.input(InputKind.SELECT)
        f.advance(14_999)
        assertEquals(HudOwner.ASSISTANT, f.m.lease.owner)
        assertEquals(1, f.selections)
        f.advance(1)
        assertEquals(HudMode.HIDDEN, f.m.state.mode)
    }
    @Test fun utilityIdleAndPlaybackCapAndFeatureSwitch() {
        val f = Fixture()
        f.start(); f.m.showDashboard()
        f.advance(14_999); assertEquals(HudMode.DASHBOARD, f.m.state.mode)
        f.advance(1); assertEquals(HudMode.HIDDEN, f.m.state.mode)
        assertTrue(f.utility.setTeleprompter("line\n".repeat(400)))
        f.m.openFeature(FeatureId.TELEPROMPTER); f.input(InputKind.SELECT)
        assertTrue(f.utility.isTeleprompterPlaying)
        f.advance(89_999); assertEquals(HudMode.ACTIVE, f.m.state.mode)
        f.advance(1); assertEquals(HudMode.HIDDEN, f.m.state.mode)
        f.m.openFeature(FeatureId.TELEPROMPTER); f.input(InputKind.SELECT)
        f.m.openFeature(FeatureId.VOICE)
        assertFalse(f.utility.isTeleprompterPlaying)
        f.input(InputKind.BACK); assertEquals(HudMode.MENU, f.m.state.mode)
    }
    @Test fun repeatedTransitionsRevokeAllPriorLeases() {
        val f = Fixture(); f.start()
        repeat(20) {
            f.m.openFeature(FeatureId.MEMO)
            val c = f.m.lease
            f.m.openFeature(FeatureId.ASSISTANT); val d = f.m.lease
            f.input(InputKind.TOGGLE)
            assertEquals(HudState(), f.m.state)
            assertFalse(f.m.publishAssistant(d, HudContent.Message("old", DataOrigin.DEVICE)))
            assertFalse(f.m.syncUtility(captured = c))
        }
        assertEquals(20, f.cleared)
    }
    @Test fun pauseFailureAndTrackingLossHideWithoutRestart() {
        val f = Fixture(); f.start(); f.m.openFeature(FeatureId.VOICE)
        val d = f.m.lease
        f.m.pause()
        assertFalse(f.m.publishAssistant(d, HudContent.Message("late", DataOrigin.DEVICE)))
        f.input(InputKind.TOGGLE)
        assertEquals(HudState(), f.m.state)
        f.m.resume()
        assertEquals(HudState(), f.m.state)
        f.m.showDashboard(); f.m.failure()
        assertEquals(HudState(), f.m.state)
    }
    @Test fun mockOriginsAndMockInputCannotReachLiveRenderer() {
        val f = Fixture(); f.start()
        f.input(InputKind.TOGGLE, InputSource.MOCK)
        assertEquals(HudMode.HIDDEN, f.m.state.mode)
        f.m.showDashboard()
        val g = f.store.beginAuthenticated()
        f.store.replaceNotifications(g, listOf(FakeData.notification()))
        f.m.companionChanged()
        assertEquals(HudState(), f.m.state)
        f.m.openFeature(FeatureId.VOICE)
        assertFalse(f.m.publishAssistant(f.m.lease, HudContent.Transcript(TranscriptData("synthetic", "en-US", true, DataOrigin.MOCK))))
        assertTrue(f.rendered.none(::containsMock))
    }
    @Test fun disconnectAndRevisionInvalidateVisiblePrivatePayload() {
        val f = Fixture(); f.start()
        val g = f.store.beginAuthenticated(); val n = f.notify()
        f.store.replaceNotifications(g, listOf(n))
        f.m.openFeature(FeatureId.NOTIFICATIONS)
        assertTrue(f.m.state.content is HudContent.Notifications)
        val observed = f.utility.currentForRender(f.m.lease)!!
        f.store.replaceNotifications(g, emptyList())
        assertFalse(f.utility.isCurrentPresentation(f.m.lease, observed))
        f.m.companionChanged()
        assertFalse((f.m.state.content as? HudContent.Notifications)?.items?.any { it.id == n.id } ?: false)
        f.store.end(g); f.m.companionChanged()
        assertFalse(f.m.state.content is HudContent.Notifications)
    }
    @Test fun staleQueuedGenerationCannotBeRenderedAfterReconnect() {
        val f = Fixture(); f.start()
        val old = f.store.beginAuthenticated(); val n = f.notify()
        f.store.replaceNotifications(old, listOf(n))
        f.m.openFeature(FeatureId.NOTIFICATIONS)
        val stale = f.utility.currentForRender(f.m.lease)!!
        f.rendered.clear()
        f.store.end(old)
        val next = f.store.beginAuthenticated()
        f.store.replaceNotifications(next, emptyList())
        assertFalse(f.utility.isCurrentPresentation(f.m.lease, stale))
        f.m.syncUtility(captured = f.m.lease)
        assertTrue(f.rendered.none { (it.content as? HudContent.Notifications)?.items?.any { item -> item.id == n.id } == true })
    }
    @Test fun authoritativeEmptyAndUnavailableCountsDiffer() {
        val f = Fixture(); f.start(); f.m.showDashboard()
        val g = f.store.beginAuthenticated()
        f.m.companionChanged()
        assertNull((f.m.state.content as HudContent.Dashboard).data.notificationCount)
        f.store.replaceNotifications(g, emptyList())
        f.m.companionChanged()
        assertEquals(0, (f.m.state.content as HudContent.Dashboard).data.notificationCount)
        f.store.reset(); f.m.companionChanged()
        assertNull((f.m.state.content as HudContent.Dashboard).data.notificationCount)
    }
    @Test fun pendingImportInvalidatedDuringAssistantAndBeforeApproval() {
        val f = Fixture(); f.start(); f.m.openFeature(FeatureId.VOICE)
        val g = f.store.beginAuthenticated()
        val item = CompanionDelivery(g, CompanionBoundary.ImportText(FeatureId.MEMO, "sample"))
        assertTrue(f.boundary.offer(item)); assertSame(item, f.boundary.preview())
        f.store.reset(); f.m.companionChanged()
        assertNull(f.boundary.preview())
        assertNull(f.boundary.approve(item))
        assertEquals(HudOwner.ASSISTANT, f.m.lease.owner)
    }
    @Test fun oldImportCannotEraseNewPreviewAndApprovalIsOneShot() {
        val f = Fixture()
        val g = f.store.beginAuthenticated()
        val a = CompanionDelivery(g, CompanionBoundary.ImportText(FeatureId.MEMO, "old"))
        f.boundary.offer(a)
        f.store.reset()
        val next = f.store.beginAuthenticated()
        val b = CompanionDelivery(next, CompanionBoundary.ImportText(FeatureId.TELEPROMPTER, "new"))
        assertTrue(f.boundary.offer(b))
        assertFalse(f.boundary.offer(a))
        assertNull(f.boundary.approve(a))
        assertSame(b, f.boundary.preview())
        assertEquals("new", f.boundary.approve(b)?.text)
        assertNull(f.boundary.approve(b))
    }
    @Test fun processMicrophoneSurvivesCompositionReplacementAndCleanup() {
        val first = ProductionBindings()
        val second = ProductionBindings()
        assertSame(first.microphone, second.microphone)
        val pcm = first.microphone.tryAcquire(MicrophoneUse.PCM) ?: error("test isolation")
        try {
            val f = Fixture(); f.start(); f.m.openFeature(FeatureId.VOICE); f.m.pause()
            assertNull(second.microphone.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER))
        } finally { pcm.close() }
        val recognizer = second.microphone.tryAcquire(MicrophoneUse.SPEECH_RECOGNIZER) ?: error("cleanup")
        try { assertNull(first.microphone.tryAcquire(MicrophoneUse.PCM)) } finally { recognizer.close() }
    }
    @Test fun nativeLeaseBlocksManagedUntilRealOwnerReleases() {
        val native = XrSessionOwnership.acquire(XrBackend.NATIVE) ?: error("test isolation")
        try {
            assertNull(XrSessionOwnership.acquire(XrBackend.MANAGED))
            assertNull(XrSessionOwnership.acquire(XrBackend.NATIVE))
            assertTrue(native.isCurrent())
        } finally { native.close() }
        val managed = XrSessionOwnership.acquire(XrBackend.MANAGED) ?: error("lease")
        try {
            native.close() // delayed old callback cannot close managed
            assertTrue(managed.isCurrent())
            assertNull(XrSessionOwnership.acquire(XrBackend.NATIVE))
        } finally { managed.close() }
    }
    @Test fun controlsConsentIsOneShotAndOldCallerCannotConsumeReplacement() {
        val first = ControlsExchange.begin("", false, null)
        val second = ControlsExchange.begin("", false, null)
        val approved = ControlsExchange.Result(ControlsExchange.Action.QUESTION,
            question = "synthetic", model = "test-model", key = "test-placeholder")
        try {
            assertFalse(ControlsExchange.complete(first.token, approved))
            assertNull(ControlsExchange.consume(first.token))
            assertTrue(ControlsExchange.complete(second.token, approved))
            assertFalse(ControlsExchange.complete(second.token, approved))
            assertSame(approved, ControlsExchange.consume(second.token))
            assertNull(ControlsExchange.consume(second.token))
        } finally { ControlsExchange.cancel(second.token) }
    }
    @Test fun unimplementedLivePortsRemainUnavailableNotMock() {
        val ports = ProductionBindings()
        assertNull(ports.hardware); assertNull(ports.nativeTracking); assertNull(ports.companion)
        assertEquals(ConnectionState.DISCONNECTED, ports.authenticatedState().connection)
        for (feature in listOf(FeatureId.NOTIFICATIONS, FeatureId.VOICE, FeatureId.TRANSLATION, FeatureId.CONVERSATE)) {
            val value = ports.capability(feature)
            assertEquals(Availability.UNAVAILABLE, value.availability)
            assertNotEquals(DataOrigin.MOCK, value.origin)
        }
    }
}
