package io.github.superl3.aurahud.utility

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class UtilityC2Test {
    private class Clock : UtilityEnvironment {
        override val origin = DataOrigin.DEVICE
        var elapsed = 0L
        var elapsedReads = 0
        override fun elapsedMillis(): Long { elapsedReads++; return elapsed }
        override fun wallMillis() = 1_800_000_000_000L + elapsed
        var onBatteryRead: (() -> Unit)? = null
        override fun batteryPercent(): Int { onBatteryRead?.invoke(); return 76 }
    }
    private class FakeV2 : AuthenticatedCompanionTransport {
        val snapshots = CompanionSnapshotStore()
        override val authenticatedState = snapshots.state
        override val connection = MutableStateFlow(ConnectionState.DISCONNECTED)
        override val incoming = emptyFlow<CompanionMessage>()
        override suspend fun connect(peer: CompanionPeer): ProviderResult<Unit> {
            snapshots.beginAuthenticated()
            return ProviderResult.Success(Unit, DataOrigin.MOCK)
        }
        override suspend fun disconnect() { snapshots.reset() }
        override suspend fun send(message: CompanionMessage): ProviderResult<Unit> =
            ProviderResult.Unavailable("fake")
    }
    private class Fixture {
        val clock = Clock()
        val owners = HudFeatureOwnership()
        val store = InMemoryMemoStore()
        val c = UtilityController(clock, store, Locale.US, ownership = owners)
        val transport = FakeV2()
        var lease = owners.currentLease
        init {
            assertTrue(c.attachPresentation(lease))
            c.bindCompanion(transport)
        }
        fun returnFromD(d: HudOwnerLease, mode: HudMode = HudMode.MENU) {
            lease = owners.returnToUtility(d)!!
            assertTrue(c.attachPresentation(lease, mode))
        }
        fun dashboard() = (c.state.value.content as HudContent.Dashboard).data
        fun menu() = c.state.value.content as HudContent.Menu
        fun items() = (c.state.value.content as HudContent.Notifications).items
        fun message() = c.state.value.content as HudContent.Message
        fun page() = c.state.value.content as HudContent.Teleprompter
        fun generation() = transport.snapshots.beginAuthenticated()
        fun replace(g: CompanionGeneration, vararg items: NotificationData) {
            assertTrue(transport.snapshots.replaceNotifications(g, items.toList()))
            c.refreshCompanion()
        }
    }

    private fun alert(id: String, time: Long = 1L, body: String = "private $id",
                      origin: DataOrigin = DataOrigin.COMPANION) =
        NotificationData(id, "Test", id, body, time, origin)

    @Test fun oneSelectAndBackTransitionWithFirstItemSelection() {
        val f = Fixture()
        val c = f.c
        c.input(InputKind.TOGGLE)
        c.input(InputKind.SELECT)
        assertEquals(HudMode.MENU, c.state.value.mode)
        assertEquals(FeatureId.NOTIFICATIONS, f.menu().selectedFeature)
        c.input(InputKind.NEXT)
        assertEquals(FeatureId.MEMO, f.menu().selectedFeature)
        c.input(InputKind.SELECT)
        assertTrue(c.state.value.content is HudContent.Memo)
        c.input(InputKind.BACK)
        assertEquals(HudMode.MENU, c.state.value.mode)
        assertEquals(FeatureId.MEMO, f.menu().selectedFeature)
        c.input(InputKind.BACK)
        assertEquals(HudMode.DASHBOARD, c.state.value.mode)
        c.input(InputKind.BACK)
        assertEquals(HudState(), c.state.value)
    }

    @Test fun emptyMenuAndUnavailableFeatureNeverDelegateOrCrash() {
        val f = Fixture()
        val c = f.c
        c.setMenuFeatures(emptyList())
        c.openMenu()
        c.input(InputKind.NEXT)
        c.input(InputKind.PREVIOUS)
        assertNull(c.input(InputKind.SELECT))
        assertNull(f.menu().selectedFeature)
        c.setMenuFeatures(listOf(FeatureId.TRANSLATION, FeatureId.MEMO))
        c.setFeatureCapabilities(mapOf(FeatureId.TRANSLATION to
            FeatureCapability(Availability.UNAVAILABLE, DataOrigin.DEVICE, "MODEL_MISSING")))
        assertEquals(FeatureId.TRANSLATION, f.menu().selectedFeature)
        assertNull(c.input(InputKind.SELECT))
        assertTrue(f.message().text.contains("unavailable"))
        assertEquals(HudOwner.UTILITY, f.owners.currentLease.owner)
        c.input(InputKind.BACK)
        assertEquals(FeatureId.TRANSLATION, f.menu().selectedFeature)
        c.input(InputKind.NEXT)
        assertEquals(FeatureId.MEMO, f.menu().selectedFeature)
    }

    @Test fun assistantHandoffRejectsLateTickerAndOldLeaseThenFreshMenu() = runTest {
        val f = Fixture()
        val c = f.c
        val old = f.lease
        c.setTeleprompter((1..30).joinToString("\n") { "line $it" })
        c.select(FeatureId.TELEPROMPTER)
        c.input(InputKind.SELECT)
        assertTrue(c.isTeleprompterPlaying)
        val late = c.presentation.value
        val ticker = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { c.runTicker() }
        // Direct M ownership switch must also reject a late frame before detach completes.
        val d = f.owners.beginAssistant(FeatureId.VOICE, HudContent.Message("ready", DataOrigin.DEVICE))
        f.clock.elapsed = 2_000
        c.tick()
        assertFalse(c.isCurrentPresentation(old, late))
        assertFalse(c.publishCurrent(old))
        c.detachPresentation(old)
        assertFalse(c.isTeleprompterPlaying)
        val g = f.generation()
        f.replace(g, alert("new"))
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals("ready", (f.owners.state.value.content as HudContent.Message).text)
        assertEquals(HudState(), c.state.value)
        f.returnFromD(d)
        assertEquals(FeatureId.NOTIFICATIONS, f.menu().selectedFeature)
        assertTrue(c.publishCurrent(f.lease))
        assertFalse(c.publishCurrent(old))
        c.detachPresentation(old)
        assertEquals(HudMode.MENU, c.state.value.mode)
        assertFalse(c.isCurrentPresentation(f.lease, late))
        assertFalse(f.owners.publish(d, HudState(HudMode.ACTIVE, HudContent.Message("late", DataOrigin.DEVICE))))
        ticker.cancelAndJoin()
    }

    @Test fun selectingAssistantExactlyOnceAndFreshHiddenReturn() {
        val f = Fixture()
        val c = f.c
        c.setMenuFeatures(listOf(FeatureId.VOICE, FeatureId.MEMO))
        c.openMenu()
        val old = f.lease
        assertEquals(HudAction.SelectFeature(FeatureId.VOICE), c.input(InputKind.SELECT))
        assertNull(c.input(InputKind.SELECT))
        assertEquals(HudState(), c.state.value)
        val d = f.owners.beginAssistant(FeatureId.VOICE, HudContent.Message("ready", DataOrigin.DEVICE))
        assertFalse(c.publishCurrent(old))
        f.returnFromD(d, HudMode.HIDDEN)
        assertTrue(c.publishCurrent(f.lease))
        assertEquals(HudState(), f.owners.state.value)
        c.input(InputKind.TOGGLE)
        assertEquals(HudMode.DASHBOARD, c.state.value.mode)
    }

    @Test fun hiddenSnapshotAndClockUpdatesNeverWakeOrExtendIdle() {
        val f = Fixture()
        val c = f.c
        val g = f.generation()
        f.replace(g, alert("a"))
        assertEquals(HudState(), c.state.value)
        c.showDashboard()
        assertEquals(1, f.dashboard().notificationCount)
        f.clock.elapsed = 14_999
        f.replace(g, alert("a"), alert("b"))
        assertEquals(2, f.dashboard().notificationCount)
        assertTrue(c.publishCurrent(f.lease))
        f.clock.elapsed = 15_000
        // No timer tick required: a delayed data callback is itself deadline checked.
        f.replace(g, alert("b"))
        assertEquals(HudState(), c.state.value)
        f.replace(g, alert("c"))
        assertEquals(HudState(), c.state.value)
        c.showDashboard()
        assertEquals(1, f.dashboard().notificationCount)
    }

    @Test fun nullAndAuthoritativeEmptyAndLocalBattery() {
        val f = Fixture()
        val c = f.c
        c.showDashboard()
        assertNull(f.dashboard().notificationCount)
        val g = f.generation()
        f.transport.snapshots.replaceDashboard(g, DashboardData(0, 1, 99, DataOrigin.COMPANION))
        c.refreshCompanion()
        assertEquals(76, f.dashboard().batteryPercent)
        assertNull(f.dashboard().notificationCount)
        c.select(FeatureId.NOTIFICATIONS)
        assertTrue(f.message().text.contains("unavailable"))
        f.replace(g)
        assertTrue(f.message().text.contains("No alerts"))
        c.showDashboard()
        assertEquals(0, f.dashboard().notificationCount)
        f.replace(g, alert("a", origin = DataOrigin.MOCK))
        assertEquals(DataOrigin.MOCK, f.dashboard().origin)
        c.select(FeatureId.NOTIFICATIONS)
        assertEquals(DataOrigin.MOCK, f.items().single().origin)
        assertTrue(f.items().single().title.startsWith("MOCK"))
    }

    @Test fun generationChangeBeforeCollectorResumesRejectsOldDetails() = runTest {
        val f = Fixture()
        val c = f.c
        val job = backgroundScope.launch(StandardTestDispatcher(testScheduler)) { c.observeCompanion() }
        runCurrent()
        val first = f.generation()
        f.transport.snapshots.replaceNotifications(first, listOf(alert("old")))
        runCurrent()
        c.select(FeatureId.NOTIFICATIONS)
        c.input(InputKind.SELECT)
        val old = c.presentation.value
        assertTrue(c.isCurrentPresentation(f.lease, old))
        assertTrue(c.publishCurrent(f.lease))
        // No runCurrent: collector is still delayed. Old dequeued frame is no longer valid.
        f.transport.snapshots.end(first, ConnectionState.CONNECTING)
        val second = f.generation()
        f.transport.snapshots.replaceNotifications(second, listOf(alert("new")))
        assertFalse(f.transport.snapshots.replaceNotifications(first, listOf(alert("old"))))
        assertFalse(c.isCurrentPresentation(f.lease, old))
        assertTrue(c.publishCurrent(f.lease))
        assertEquals("new", (f.owners.state.value.content as HudContent.Notifications).items.single().id)
        runCurrent()
        assertEquals("new", f.items().single().id)
        assertFalse(c.isCurrentPresentation(f.lease, old))
        job.cancelAndJoin()
        assertTrue(f.message().text.contains("unavailable"))
    }

    @Test fun sameGenerationNewRevisionInvalidatesDeletedOrEditedDetailImmediately() {
        val f = Fixture()
        val c = f.c
        val g = f.generation()
        f.replace(g, alert("a", 2L), alert("b"))
        c.select(FeatureId.NOTIFICATIONS)
        c.input(InputKind.SELECT)
        val detail = c.presentation.value
        assertTrue(f.message().text.contains("private a"))
        // Changed content with same ID must close the previous detail.
        f.transport.snapshots.replaceNotifications(g, listOf(alert("a", 2L, "changed"), alert("b")))
        assertFalse(c.isCurrentPresentation(f.lease, detail))
        assertTrue(c.publishCurrent(f.lease))
        assertEquals("a", f.items().first().id)
        c.input(InputKind.SELECT)
        val beforeRemoval = c.presentation.value
        f.transport.snapshots.replaceNotifications(g, listOf(alert("b")))
        assertFalse(c.isCurrentPresentation(f.lease, beforeRemoval))
        assertTrue(c.publishCurrent(f.lease))
        assertEquals("b", f.items().single().id)
        assertNull(f.items().single().body)
    }

    @Test fun revokeReconnectAndTransportReplacementClearSelectionAndCounts() {
        val f = Fixture()
        val c = f.c
        val g = f.generation()
        f.replace(g, alert("old"))
        c.select(FeatureId.NOTIFICATIONS)
        c.input(InputKind.SELECT)
        val old = c.presentation.value
        f.transport.snapshots.reset() // permission/peer revoke
        assertFalse(c.isCurrentPresentation(f.lease, old))
        assertTrue(c.publishCurrent(f.lease))
        assertTrue(f.message().text.contains("unavailable"))
        val next = f.generation()
        c.refreshCompanion()
        assertTrue(f.message().text.contains("unavailable"))
        f.replace(next)
        assertTrue(f.message().text.contains("No alerts"))
        c.showDashboard()
        assertEquals(0, f.dashboard().notificationCount)
        val another = FakeV2()
        c.bindCompanion(another)
        assertNull(f.dashboard().notificationCount)
        f.transport.snapshots.replaceNotifications(next, listOf(alert("stale")))
        c.refreshCompanion()
        assertNull(f.dashboard().notificationCount)
    }

    @Test fun approvedImportsRequireCurrentGenerationAndPersistOnlyApprovedMemo() = runTest {
        val f = Fixture()
        val c = f.c
        val g = f.generation()
        val memo = CompanionDelivery(g, "approved memo")
        assertFalse(c.importMemo(memo, false))
        assertNull(c.memoForEdit())
        assertTrue(c.importMemo(memo, true))
        val new = f.generation()
        assertFalse(c.importMemo(CompanionDelivery(g, "stale"), true))
        assertFalse(c.importTeleprompter(CompanionDelivery(g, "stale"), true))
        assertTrue(c.importTeleprompter(CompanionDelivery(new, "새 대본"), true))
        c.select(FeatureId.TELEPROMPTER)
        assertTrue(f.page().text.startsWith("새 대본"))
        assertEquals(DataOrigin.COMPANION, f.page().origin)
        val fresh = UtilityController(f.clock, f.store)
        assertTrue(fresh.loadMemo())
        assertEquals("approved memo", fresh.memoForEdit())
    }

    @Test fun playbackExpiryAndLastShortPageAreNotSubstringed() {
        val f = Fixture()
        val c = f.c
        c.setTeleprompter((1..30).joinToString("\n") { "line $it" } + "\n😀")
        c.select(FeatureId.TELEPROMPTER)
        repeat(10) { c.input(InputKind.NEXT) }
        assertEquals(10, f.page().position)
        assertTrue(f.page().text.startsWith("😀\n"))
        c.input(InputKind.SELECT)
        assertTrue(c.isTeleprompterPlaying)
        assertEquals(0, f.page().position)
        f.clock.elapsed = 30_000
        c.tick()
        assertEquals(1, f.page().position)
        c.input(InputKind.SELECT)
        assertFalse(c.isTeleprompterPlaying)
        f.clock.elapsed = 45_000
        c.tick()
        assertEquals(HudState(), c.state.value)
        c.select(FeatureId.TELEPROMPTER)
        c.input(InputKind.SELECT)
        f.clock.elapsed = 135_000
        c.tick()
        assertEquals(HudState(), c.state.value)
        assertFalse(c.isTeleprompterPlaying)
    }

    @Test fun countUsesFullAuthoritativeSnapshotDespiteBoundedPreview() {
        val f = Fixture()
        val g = f.generation()
        f.replace(g, *(0..54).map { alert("id$it", it.toLong()) }.toTypedArray())
        f.c.showDashboard()
        assertEquals(55, f.dashboard().notificationCount)
        f.c.select(FeatureId.NOTIFICATIONS)
        repeat(100) { f.c.input(InputKind.NEXT) }
        assertEquals("id5", f.items().single().id)
    }

    @Test fun legacyDeltaCannotPopulateLiveController() {
        val f = Fixture()
        f.c.connectionChanged(ConnectionState.CONNECTED)
        f.c.accept(CompanionMessage.Notification(alert("legacy")))
        f.c.showDashboard()
        assertNull(f.dashboard().notificationCount)
        f.c.select(FeatureId.NOTIFICATIONS)
        assertTrue(f.message().text.contains("unavailable"))
    }

    @Test fun staleSelectOrBackCannotOpenReplacementDetailOrSkipList() {
        val f = Fixture()
        val c = f.c
        val g = f.generation()
        f.replace(g, alert("old"))
        c.select(FeatureId.NOTIFICATIONS)
        // The old list is still displayed while an auth update is queued.
        val second = f.generation()
        f.transport.snapshots.replaceNotifications(second, listOf(alert("new")))
        c.input(InputKind.SELECT)
        assertEquals("new", f.items().single().id)
        c.input(InputKind.SELECT)
        assertTrue(f.message().text.contains("private new"))
        f.transport.snapshots.replaceNotifications(second, listOf(alert("third")))
        c.input(InputKind.BACK)
        assertEquals("third", f.items().single().id)
        c.input(InputKind.BACK)
        assertEquals(HudMode.MENU, c.state.value.mode)
    }

    @Test fun authChangesDuringDashboardConstructionRebuildBeforePublish() {
        val f = Fixture()
        val g = f.generation()
        f.replace(g, alert("old"), alert("old2"))
        f.clock.onBatteryRead = {
            f.clock.onBatteryRead = null
            val new = f.generation()
            f.transport.snapshots.replaceNotifications(new, emptyList())
        }
        f.c.showDashboard()
        assertEquals(0, f.dashboard().notificationCount)
        assertTrue(f.c.publishCurrent(f.lease))
        assertEquals(0, (f.owners.state.value.content as HudContent.Dashboard).data.notificationCount)
    }

    @Test fun passiveMenuConfigurationDoesNotKeepExpiredHudVisible() {
        val f = Fixture()
        f.c.openMenu()
        f.clock.elapsed = 15_000
        f.c.setMenuFeatures(listOf(FeatureId.MEMO))
        assertEquals(HudState(), f.c.state.value)
        f.c.setFeatureCapabilities(mapOf(FeatureId.MEMO to
            FeatureCapability(Availability.AVAILABLE, DataOrigin.DEVICE)))
        assertEquals(HudState(), f.c.state.value)
    }

    @Test fun importApprovalRechecksGenerationAfterWaitingForMemoWriter() = runTest {
        val clock = Clock()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var saved = ""
        val store = object : MemoStore {
            override val origin = DataOrigin.DEVICE
            override suspend fun load() = saved
            override suspend fun save(text: String) {
                if (text == "local") { entered.complete(Unit); release.await() }
                saved = text
            }
        }
        val owners = HudFeatureOwnership()
        val c = UtilityController(clock, store, Locale.US, ownership = owners)
        c.attachPresentation(owners.currentLease)
        val transport = FakeV2()
        c.bindCompanion(transport)
        val g = transport.snapshots.beginAuthenticated()
        assertFalse(c.setTeleprompter("unapproved remote", DataOrigin.COMPANION))
        val writer = launch { assertTrue(c.saveMemo("local")) }
        entered.await()
        val importer = launch {
            assertFalse(c.importMemo(CompanionDelivery(g, "old private import"), true))
        }
        runCurrent()
        transport.snapshots.beginAuthenticated()
        release.complete(Unit)
        writer.join()
        importer.join()
        assertEquals("local", c.memoForEdit())
        assertEquals("local", saved)
    }
}
