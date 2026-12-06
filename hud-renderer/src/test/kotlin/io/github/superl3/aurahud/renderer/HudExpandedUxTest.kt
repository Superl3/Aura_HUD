package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class HudExpandedUxTest {
    private val en=HudPresentation(Locale.US,TimeZone.getTimeZone("UTC"))
    private val ko=HudPresentation(Locale.KOREA,TimeZone.getTimeZone("UTC"))
    private fun menu(items:List<FeatureId>)=HudState(HudMode.MENU,HudContent.Menu(items))
    @Test fun canonicalRotationKeepsGridPositionsAndMovesOnlySelection() {
        val all=FeatureId.entries.toList()
        for(i in all.indices) {
            val ordered=all.drop(i)+all.take(i)
            val page=en.page(menu(ordered))!!
            val cells=HudLayoutMetrics.gridCells(page.rows,HudLayoutMetrics.bodyTop(true))
            assertEquals(all,cells.map { it.first.feature })
            assertEquals(ordered.first(),cells.single { it.first.selected }.first.feature)
            assertEquals(ordered,page.rows.map { it.feature })
            assertEquals(all.size,cells.map { it.first.icon }.toSet().size)
            for((_,rect) in cells) {
                assertTrue(rect.left>=HudLayoutMetrics.MARGIN)
                assertTrue(rect.right<=HudLayoutMetrics.WIDTH-HudLayoutMetrics.MARGIN)
                assertTrue(rect.top>=HudLayoutMetrics.bodyTop(true))
                assertTrue(rect.bottom<=HudLayoutMetrics.BOTTOM)
                assertTrue(rect.height>=85)
            }
        }
        val custom=listOf(FeatureId.MEMO,FeatureId.ASSISTANT,FeatureId.NOTIFICATIONS)
        assertEquals(custom,HudLayoutMetrics.gridCells(en.page(menu(custom))!!.rows,
            HudLayoutMetrics.bodyTop(false)).map { it.first.feature })
    }
    @Test fun expandedTwelveItemGridKeepsAllCellsInSafeArea() {
        val rows=(0 until HudLayoutMetrics.MAX_MENU_ITEMS).map { HudRow("item $it",selected=it==0) }
        val cells=HudLayoutMetrics.gridCells(rows,HudLayoutMetrics.bodyTop(true))
        assertEquals(12,cells.size)
        assertEquals(3,cells.map { it.second.left }.distinct().size)
        assertEquals(4,cells.map { it.second.top }.distinct().size)
        assertTrue(cells.all { (_,r) -> r.left>=HudLayoutMetrics.MARGIN &&
            r.right<=HudLayoutMetrics.WIDTH-HudLayoutMetrics.MARGIN &&
            r.bottom<=HudLayoutMetrics.BOTTOM && r.height>=85 })
        assertEquals(1,cells.count { it.first.selected })
    }
    @Test fun independentMediaStateWordsDoNotPretendUnknownIsOff() {
        val status=HudActivityStatus(HudRecordingState.RECORDING,HudTransferState.OFF,
            HudMicState.ACTIVE,HudAiState.SPEAKING,HudNetworkState.OFFLINE)
        assertEquals(listOf("REC ON","TX OFF","MIC ON","AI TALK","NET OFF"),status.chips(Locale.US).map { it.label })
        assertEquals(listOf("녹화 중","전송 꺼짐","마이크 사용","AI 답변 중","연결 끊김"),status.chips(Locale.KOREA).map { it.label })
        assertTrue(HudActivityStatus().chips(Locale.US).all { "?" in it.label })
        assertEquals("TX SEND",status.copy(transfer=HudTransferState.SENDING).chips(Locale.US)[1].label)
        assertEquals("AI LISTEN",status.copy(ai=HudAiState.LISTENING).chips(Locale.US)[3].label)
        assertEquals("AI THINK",status.copy(ai=HudAiState.PROCESSING).chips(Locale.US)[3].label)
    }
    @Test fun compactStatusMarksPreservePrivacyAndUnknownState() {
        val status=HudActivityStatus(HudRecordingState.RECORDING,HudTransferState.SENDING,
            HudMicState.ACTIVE,HudAiState.PROCESSING,HudNetworkState.ONLINE)
        val chips=status.chips(Locale.US)
        assertEquals(listOf(HudIcon.RECORD,HudIcon.TRANSFER,HudIcon.MIC,HudIcon.SPARK,HudIcon.NETWORK),
            chips.map { it.icon })
        assertEquals(listOf(HudChipMark.ACTIVE,HudChipMark.ACTIVE,HudChipMark.ACTIVE,
            HudChipMark.PENDING,HudChipMark.CONNECTED),chips.map { it.mark })
        assertTrue(HudActivityStatus().chips(Locale.US).all { it.mark==HudChipMark.UNKNOWN })
        val idle=HudActivityStatus(HudRecordingState.STOPPED,HudTransferState.OFF,HudMicState.OFF,
            HudAiState.IDLE,HudNetworkState.OFFLINE)
        assertEquals(listOf(HudChipMark.OFF,HudChipMark.OFF,HudChipMark.OFF,HudChipMark.OFF,
            HudChipMark.WARNING),idle.chips(Locale.KOREA).map { it.mark })
        assertEquals(HudChipMark.WARNING,status.copy(microphone=HudMicState.BLOCKED).chips(Locale.US)[2].mark)
    }

    @Test fun feedbackStatusUpdatesInvalidateOnlyVisibleCurrentPageAndPreserveText() {
        val live=LivePresentation(ko)
        val s=HudState().reduce(HudAction.ShowContent(HudContent.Teleprompter("한글\nsecond\n3/3",2,DataOrigin.DEVICE)))
        val feedback=HudGestureFeedback(activity=HudActivityStatus(recording=HudRecordingState.RECORDING))
        assertNull(live.page(s,feedback)); live.resume()
        assertNull(live.page(HudState(),feedback))
        val p=live.page(s,feedback)!!
        assertEquals("한글\nsecond\n3/3",p.rows.single().text)
        val cache=PageCache()
        assertTrue(cache.changed(p)); assertFalse(cache.changed(live.page(s,feedback.copy())))
        assertTrue(cache.changed(live.page(s,feedback.copy(activity=HudActivityStatus(recording=HudRecordingState.STOPPED)))))
        live.interrupt(); assertNull(live.page(s,feedback))
    }
    @Test fun activeMediaDoesNotOverrideHiddenLayerContract() {
        val live=LivePresentation(en)
        live.resume()
        val activity=HudActivityStatus(HudRecordingState.RECORDING,HudTransferState.SENDING,
            HudMicState.ACTIVE,HudAiState.SPEAKING,HudNetworkState.ONLINE)
        val feedback=HudGestureFeedback(activity=activity)
        assertNull(live.page(HudState(),feedback))
        val visible=HudState().reduce(HudAction.ShowDashboard(DashboardData(0,50,2,DataOrigin.DEVICE)))
        val chips=live.page(visible,feedback)!!.statusChips
        assertEquals(listOf("REC ON","TX SEND","MIC ON","AI TALK","NET ON"),chips.map { it.label })
        assertNull(live.page(HudState(),feedback))
        live.interrupt()
        assertNull(live.page(visible,feedback))
    }
    @Test fun featureSpecificLayoutsPreserveContentAndMockOrigin() {
        val dashboard=HudState().reduce(HudAction.ShowDashboard(DashboardData(0,50,2,DataOrigin.DEVICE)))
        assertEquals(HudLayout.GLANCE,en.page(dashboard)!!.layout)
        val notifications=HudContent.Notifications(listOf(
            NotificationData("1","Mail","Hello","Body",0,DataOrigin.MOCK),
            NotificationData("2","Calendar","Meeting",null,0,DataOrigin.DEVICE)))
        val p=en.page(HudState().reduce(HudAction.ShowContent(notifications)))!!
        assertEquals(HudLayout.NOTIFICATIONS,p.layout)
        assertEquals(listOf(0,1),p.rows.map { it.group }.distinct())
        assertTrue(p.rows.first().text.contains("MOCK"))
        assertEquals(HudRowRole.TITLE,p.rows[1].role)
        val voice=HudState().reduce(HudAction.ShowContent(HudContent.Transcript(
            TranscriptData("hello","en-US",false,DataOrigin.DEVICE))))
        assertEquals(HudLayout.CAPTION,en.page(voice)!!.layout)
    }
}
