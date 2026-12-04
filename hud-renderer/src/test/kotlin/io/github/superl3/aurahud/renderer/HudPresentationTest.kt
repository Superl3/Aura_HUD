package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class HudPresentationTest {
    private val en = HudPresentation(Locale.US,TimeZone.getTimeZone("UTC"))
    private val ko = HudPresentation(Locale.KOREA,TimeZone.getTimeZone("UTC"))
    @Test fun hiddenIsNoPageAndRepeatedTransitionsInvalidate() {
        val cache=PageCache()
        val visible=HudState().reduce(HudAction.ShowDashboard(DashboardData(0,null,null,DataOrigin.MOCK)))
        assertNull(en.page(HudState()))
        repeat(100) {
            assertTrue(cache.changed(en.page(visible)))
            assertFalse(cache.changed(en.page(visible)))
            assertTrue(cache.changed(en.page(HudState())))
            assertFalse(cache.changed(en.page(HudState())))
        }
        cache.reset()
        assertTrue(cache.changed(null))
    }
    @Test fun dashboardUnknownAndLocalized() {
        val s=HudState().reduce(HudAction.ShowDashboard(DashboardData(0,null,3,DataOrigin.MOCK)))
        assertEquals("00:00 [MOCK]",en.page(s)!!.title)
        assertEquals("Battery —",en.page(s)!!.rows[0].text)
        assertEquals("알림 3",ko.page(s)!!.rows[1].text)
    }
    @Test fun menuSelectionAndEmptyMenu() {
        val s=HudState().reduce(HudAction.OpenMenu)
        assertEquals(7,en.page(s)!!.rows.size)
        assertEquals("메모",ko.page(s,1)!!.rows.single { it.selected }.text)
        assertTrue(en.page(HudState(HudMode.MENU,HudContent.Menu(emptyList())))!!.rows.isEmpty())
    }
    @Test fun allActiveContentAndMockOrigins() {
        val mock=DataOrigin.MOCK
        val active=listOf(
            HudContent.Notifications(listOf(NotificationData("1","App","제목","body",0,mock))),
            HudContent.Memo("한글",mock), HudContent.Teleprompter("가나다",1,mock),
            HudContent.Transcript(TranscriptData("hi","en-US",false,mock)),
            HudContent.Translation(TranslationData("안녕","en-US","ko-KR",mock)),
            HudContent.Assistant(AssistantResponse("hi",mock)),
            HudContent.Message("hi",mock))
        for (content in active) {
            val p=ko.page(HudState().reduce(HudAction.ShowContent(content)))!!
            assertTrue(p.title.contains("MOCK") || p.rows.any { it.text.contains("MOCK") })
            assertTrue(p.rows.isNotEmpty())
        }
        val tele=en.page(HudState().reduce(HudAction.ShowContent(HudContent.Teleprompter("a😀b",2,mock))))!!
        assertEquals("a😀b",tele.rows.single().text)
    }
    @Test fun paginatedTeleprompterPreservesTextAndFooterOnEveryPage() {
        // C sends one complete page plus footer; even a late short page stays intact.
        listOf(0 to "첫 페이지\n1/3", 1 to "😀 second page\n2/3", 42 to "끝").forEach { (index, text) ->
            val state = HudState().reduce(HudAction.ShowContent(
                HudContent.Teleprompter(text, index, DataOrigin.DEVICE)))
            assertEquals(text, ko.page(state)!!.rows.single().text)
            assertEquals(text, en.page(state)!!.rows.single().text)
        }
    }
    @Test fun visualEqualityDoesNotRequireNewTextureForSameMinute() {
        val a=HudState().reduce(HudAction.ShowDashboard(DashboardData(0,50,2,DataOrigin.DEVICE)))
        val b=a.reduce(HudAction.ShowDashboard(DashboardData(59_999,50,2,DataOrigin.DEVICE)))
        assertEquals(en.page(a),en.page(b))
    }
    @Test fun timeoutDoesNotExtendWithStreamingUpdates() {
        val d=VisibilityDeadline(HudTimeouts(10,20,30))
        d.update(HudMode.DASHBOARD,100)
        d.update(HudMode.DASHBOARD,109)
        assertFalse(d.expired(109))
        assertTrue(d.expired(110))
        d.update(HudMode.DASHBOARD,110,true)
        assertEquals(120L,d.deadline)
        d.update(HudMode.HIDDEN,115)
        assertNull(d.deadline)
        d.update(HudMode.ACTIVE,200)
        assertTrue(d.expired(230))
    }
    @Test fun sessionLeaseExcludesOtherBackendAndStaleClose() {
        val a=XrSessionOwnership.acquire(XrBackend.NATIVE)!!
        try {
            assertNull(XrSessionOwnership.acquire(XrBackend.MANAGED))
            a.close()
            val b=XrSessionOwnership.acquire(XrBackend.MANAGED)!!
            try {
                a.close()
                assertTrue(b.isCurrent())
                assertNull(XrSessionOwnership.acquire(XrBackend.NATIVE))
            } finally { b.close() }
        } finally { a.close() }
    }
    @Test fun placementValidatesScale() {
        assertEquals(0f,HudPlacement(HudPosition.CENTER,.65f).position.yMeters)
        assertThrows(IllegalArgumentException::class.java) { HudPlacement(scale=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { HudPlacement(scale=2f) }
    }
}
