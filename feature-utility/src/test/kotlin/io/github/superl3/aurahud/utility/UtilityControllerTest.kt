package io.github.superl3.aurahud.utility

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class UtilityControllerTest {
    private class Clock(
        override val origin: DataOrigin = DataOrigin.DEVICE,
        var wall: Long = Instant.parse("2026-12-04T23:41:01Z").toEpochMilli(),
        var elapsed: Long = 0L,
        var battery: Int? = 82
    ) : UtilityEnvironment {
        var reads = 0
        override fun wallMillis() = wall
        override fun elapsedMillis() = elapsed
        override fun batteryPercent(): Int? { reads++; return battery }
        fun advance(ms: Long) { elapsed += ms; wall += ms }
    }

    private fun controller(clock: Clock = Clock(), store: MemoStore = InMemoryMemoStore()) =
        UtilityController(clock, store, Locale.KOREA)
    private fun dashboard(c: UtilityController) = (c.state.value.content as HudContent.Dashboard).data
    private fun items(c: UtilityController) = (c.state.value.content as HudContent.Notifications).items
    private fun message(c: UtilityController) = c.state.value.content as HudContent.Message
    private fun script(c: UtilityController) = c.state.value.content as HudContent.Teleprompter
    private fun notification(id: String, time: Long, title: String = id,
                             origin: DataOrigin = DataOrigin.COMPANION, body: String? = "내용") =
        CompanionMessage.Notification(NotificationData(id, "Test", title, body, time, origin))

    @Test fun hiddenInitiallyAndToggleDoesNotUseMockPayload() {
        val c = controller()
        assertEquals(HudState(), c.state.value)
        c.input(InputKind.NEXT)
        assertEquals(HudState(), c.state.value)
        assertTrue(c.dispatch(HudAction.Toggle(FakeData.dashboard())))
        assertEquals(DataOrigin.DEVICE, dashboard(c).origin)
        assertEquals(82, dashboard(c).batteryPercent)
        assertNull(dashboard(c).notificationCount)
        c.dispatch(HudAction.Toggle(FakeData.dashboard()))
        assertEquals(HudState(), c.state.value)
    }

    @Test fun clockRefreshAndMissingBatteryWithoutInventingValues() {
        val clock = Clock(battery = -1)
        val c = controller(clock)
        c.showDashboard()
        assertNull(dashboard(c).batteryPercent)
        assertNull(dashboard(c).notificationCount)
        assertEquals(1, clock.reads)
        val initial = dashboard(c).timestampEpochMillis
        clock.battery = 50
        clock.advance(29_999)
        assertEquals(initial, c.dashboard().timestampEpochMillis)
        assertEquals(1, clock.reads)
        // Keep the HUD awake across the 30s battery polling interval.
        c.showDashboard()
        clock.advance(1)
        c.tick()
        assertEquals(50, dashboard(c).batteryPercent)
        assertEquals(2, clock.reads)
        c.showDashboard()
        clock.advance(31_000)
        c.showDashboard()
        assertEquals(initial + 60_000, dashboard(c).timestampEpochMillis)
    }

    @Test fun localizedDashboardAndMockLabel() {
        val c = controller(Clock(DataOrigin.MOCK, battery = null))
        c.showDashboard()
        val ko = UtilityText.dashboardLines(dashboard(c), Locale.KOREA, ZoneId.of("Asia/Seoul"))
        val en = UtilityText.dashboardLines(dashboard(c), Locale.US, ZoneId.of("Asia/Seoul"))
        assertEquals("MOCK · 08:41", ko[0])
        assertTrue(ko[1].contains("12월 5일"))
        assertEquals("배터리 — · 알림 —", ko[2])
        assertEquals("Battery — · Alerts —", en[2])
        assertEquals("Memo", UtilityText.label(FeatureId.MEMO, Locale.US))
        assertEquals("메모", UtilityText.label(FeatureId.MEMO, Locale.KOREA))
    }

    @Test fun countOnlyFromConnectedCompanionAndClockBatteryLocal() {
        val c = controller()
        c.showDashboard()
        val count = CompanionMessage.Dashboard(DashboardData(10L, 7, 0, DataOrigin.COMPANION))
        c.accept(count)
        assertNull(dashboard(c).notificationCount)
        c.connectionChanged(ConnectionState.CONNECTED)
        c.accept(count)
        assertEquals(0, dashboard(c).notificationCount)
        assertEquals(82, dashboard(c).batteryPercent)
        c.accept(CompanionMessage.Dashboard(DashboardData(9L, null, 90, DataOrigin.COMPANION)))
        assertEquals(0, dashboard(c).notificationCount)
        c.accept(notification("n", 1L))
        assertNull(dashboard(c).notificationCount)
        c.accept(CompanionMessage.Dashboard(DashboardData(11L, null, 1, DataOrigin.MOCK)))
        assertEquals(DataOrigin.MOCK, dashboard(c).origin)
        c.connectionChanged(ConnectionState.DISCONNECTED)
        assertNull(dashboard(c).notificationCount)
        assertEquals(DataOrigin.DEVICE, dashboard(c).origin)
    }

    @Test fun notificationsSortDeduplicateNavigateDetailAndDismiss() {
        val c = controller()
        c.connectionChanged(ConnectionState.CONNECTED)
        c.accept(notification("older", 10))
        c.accept(notification("new", 20))
        c.accept(notification("tie", 20))
        c.accept(notification("new", 20, "updated"))
        c.accept(notification("new", 19, "stale"))
        c.accept(notification("invalid", 99, origin = DataOrigin.DEVICE))
        assertTrue(c.select(FeatureId.NOTIFICATIONS))
        assertEquals(listOf("new", "tie", "older"), items(c).map { it.id })
        assertEquals("updated", items(c).first().title)
        assertNull(items(c).first().body)
        c.input(InputKind.NEXT)
        assertEquals("tie", items(c).first().id)
        c.input(InputKind.PREVIOUS)
        c.input(InputKind.SELECT)
        assertTrue(message(c).text.contains("내용"))
        c.input(InputKind.BACK)
        assertEquals("new", items(c).first().id)
        c.accept(CompanionMessage.DismissNotification("new"))
        assertEquals(listOf("tie", "older"), items(c).map { it.id })
        c.connectionChanged(ConnectionState.FAILED)
        assertTrue(message(c).text.contains("연결 안 됨"))
        c.connectionChanged(ConnectionState.CONNECTED)
        assertTrue(message(c).text.contains("수신된 알림 없음"))
    }

    @Test fun notificationListBoundAndDetailPagesPreserveSelection() {
        val c = controller()
        c.connectionChanged(ConnectionState.CONNECTED)
        repeat(55) { c.accept(notification("id$it", it.toLong())) }
        c.select(FeatureId.NOTIFICATIONS)
        assertEquals(listOf("id54", "id53", "id52"), items(c).map { it.id })
        repeat(100) { c.input(InputKind.NEXT) }
        assertEquals("id5", items(c).single().id)
        c.accept(notification("long", 100, body = "가나다라마바사 ".repeat(80)))
        c.select(FeatureId.NOTIFICATIONS)
        c.input(InputKind.SELECT)
        val first = message(c).text
        c.input(InputKind.SWIPE_DOWN)
        assertNotEquals(first, message(c).text)
        c.input(InputKind.SWIPE_UP)
        assertEquals(first, message(c).text)
    }

    @Test fun mockOriginPreservedAndPreviewSingleLine() {
        val c = controller()
        c.connectionChanged(ConnectionState.CONNECTED)
        c.accept(notification("demo", 1, "가나다라마바사아자차카타파하\nother", DataOrigin.MOCK))
        c.select(FeatureId.NOTIFICATIONS)
        assertEquals(DataOrigin.MOCK, items(c).single().origin)
        assertTrue(items(c).single().title.startsWith("MOCK"))
        assertFalse(items(c).single().title.contains("\n"))
        c.input(InputKind.SELECT)
        assertEquals(DataOrigin.MOCK, message(c).origin)
        assertTrue(message(c).text.startsWith("MOCK"))
    }

    @Test fun memoSaveLoadEditPagingAndFailure() = runTest {
        val store = InMemoryMemoStore()
        val c = controller(store = store)
        c.select(FeatureId.MEMO)
        assertNull(c.memoForEdit())
        assertTrue(c.loadMemo())
        assertEquals("", c.memoForEdit())
        val text = "첫 번째 줄\n두 번째 줄\n세 번째 줄\n네 번째 줄"
        assertTrue(c.saveMemo(text))
        assertEquals(text, c.memoForEdit())
        assertTrue((c.state.value.content as HudContent.Memo).text.startsWith("MOCK"))
        c.input(InputKind.NEXT)
        assertTrue((c.state.value.content as HudContent.Memo).text.contains("네 번째 줄"))
        val fresh = controller(store = store)
        assertTrue(fresh.loadMemo())
        assertEquals(text, fresh.memoForEdit())
        assertFalse(c.saveMemo("x".repeat(UtilityText.MAX_TEXT_LENGTH + 1)))
        assertEquals(text, c.memoForEdit())
        val failure = object : MemoStore {
            override val origin = DataOrigin.DEVICE
            override suspend fun load(): String = throw IOException()
            override suspend fun save(text: String) { throw IOException() }
        }
        val broken = controller(store = failure)
        assertFalse(broken.loadMemo())
        assertFalse(broken.saveMemo("private"))
        assertNull(broken.memoForEdit())
    }

    @Test fun wrappingKoreanEnglishAndLongToken() {
        val korean = UtilityText.pages("가나다라마바사아자차\n한글", Locale.KOREA, 8, 2)
        assertEquals("가나다라\n마바사아", korean.first())
        assertEquals("자차\n한글", korean.last())
        val latin = UtilityText.pages("one two three", Locale.US, 7, 2)
        assertEquals("one two\nthree", latin.single())
        val long = UtilityText.pages("abcdefghijk", Locale.US, 4, 2)
        assertEquals(listOf("abcd\nefgh", "ijk"), long)
        assertEquals(listOf("a\n", "b"), UtilityText.pages("a\r\n\r\nb", Locale.US, 10, 2))
        val emoji = UtilityText.pages("😀😀😀", Locale.US, 2, 2)
        assertEquals(listOf("😀\n😀", "😀"), emoji)
        assertEquals("", UtilityText.bounded("😀", 1))
    }

    @Test fun trailingWordSeparatorsDoNotConsumeAnotherLine() {
        assertEquals(listOf("one two"), UtilityText.pages("one two ", Locale.US, 7, 1))
        assertEquals(listOf("one two", "three", "four"),
            UtilityText.pages("one two three four", Locale.US, 7, 1))
        assertEquals(listOf("one", "two"), UtilityText.pages("one   two", Locale.US, 3, 1))
        assertEquals(listOf("a  b"), UtilityText.pages("a  b", Locale.US, 4, 1))
    }

    @Test fun teleprompterManualAutoPauseSpeedEndAndIdle() {
        val clock = Clock()
        val c = controller(clock)
        c.setTeleprompter((1..9).joinToString("\n") { "line $it" })
        c.select(FeatureId.TELEPROMPTER)
        assertEquals(0, script(c).position)
        c.input(InputKind.NEXT)
        assertEquals(1, script(c).position)
        c.input(InputKind.PREVIOUS)
        c.input(InputKind.SELECT)
        assertTrue(c.isTeleprompterPlaying)
        clock.advance(1_999)
        c.tick()
        assertEquals(0, script(c).position)
        clock.advance(1)
        c.tick()
        assertEquals(1, script(c).position)
        c.input(InputKind.SELECT)
        clock.advance(3_000)
        c.tick()
        assertEquals(1, script(c).position)
        c.setTeleprompterIntervalMillis(50)
        assertEquals(750L, c.teleprompterIntervalMillis)
        c.input(InputKind.SWIPE_DOWN)
        assertEquals(1250L, c.teleprompterIntervalMillis)
        c.input(InputKind.SELECT)
        clock.advance(1250)
        c.tick()
        assertEquals(2, script(c).position)
        assertFalse(c.isTeleprompterPlaying)
        c.input(InputKind.SELECT)
        assertEquals(0, script(c).position)
        clock.advance(90_000)
        c.tick()
        assertEquals(HudState(), c.state.value)
        assertFalse(c.isTeleprompterPlaying)
    }

    @Test fun menuNavigationDelegationAndMonotonicIdle() {
        val clock = Clock()
        val c = controller(clock)
        c.showDashboard()
        c.input(InputKind.SELECT)
        assertEquals(FeatureId.NOTIFICATIONS, (c.state.value.content as HudContent.Menu).items.first())
        c.input(InputKind.NEXT)
        assertEquals(FeatureId.MEMO, (c.state.value.content as HudContent.Menu).items.first())
        c.input(InputKind.SELECT)
        assertTrue(c.state.value.content is HudContent.Memo)
        c.input(InputKind.BACK)
        c.input(InputKind.NEXT)
        c.input(InputKind.NEXT)
        assertEquals(HudAction.SelectFeature(FeatureId.VOICE), c.input(InputKind.SELECT))
        assertEquals(HudState(), c.state.value)
        c.showDashboard()
        clock.wall -= 10_000_000
        clock.elapsed += 14_999
        c.tick()
        assertEquals(HudMode.DASHBOARD, c.state.value.mode)
        clock.elapsed++
        c.tick()
        assertEquals(HudState(), c.state.value)
    }

    @Test fun actualCoreFakesConnectConsumeInputAndClearOnCancel() = runTest {
        val c = controller()
        val transport = FakeCompanionTransport()
        val input = FakeInputProvider()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            c.collectCompanion(transport)
        }
        val inputs = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.events().collect { c.input(it) }
        }
        assertTrue(transport.connect(CompanionPeer("fake")) is ProviderResult.Success)
        transport.injectNotification()
        runCurrent()
        input.emit(InputKind.TOGGLE)
        input.emit(InputKind.SELECT)
        input.emit(InputKind.SELECT)
        assertEquals(DataOrigin.MOCK, items(c).first().origin)
        transport.disconnect()
        runCurrent()
        assertTrue(message(c).text.contains("연결 안 됨"))
        transport.connect(CompanionPeer("fake"))
        transport.injectNotification()
        runCurrent()
        assertEquals(DataOrigin.MOCK, items(c).first().origin)
        collector.cancelAndJoin()
        assertTrue(message(c).text.contains("연결 안 됨"))
        inputs.cancelAndJoin()
        c.onStop()
        assertEquals(HudState(), c.state.value)
    }

    @Test fun tickerOnlyWhileVisibleAndStopsAtIdle() = runTest {
        val clock = Clock()
        val c = controller(clock)
        val ticker = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { c.runTicker() }
        advanceTimeBy(20_000)
        assertEquals(0, clock.reads)
        c.showDashboard()
        runCurrent()
        clock.advance(15_000)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(HudState(), c.state.value)
        ticker.cancelAndJoin()
    }
}
