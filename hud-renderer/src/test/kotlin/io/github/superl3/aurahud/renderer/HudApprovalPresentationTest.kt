package io.github.superl3.aurahud.renderer

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class HudApprovalPresentationTest {
    private val projection=HudPresentation(Locale.US)
    private fun message(text:String,origin:DataOrigin=DataOrigin.DEVICE)=
        HudState(HudMode.ACTIVE,HudContent.Message(text,origin))

    @Test fun exactPromptOnlyAndDistinctTicketIdentity() {
        val preview=HudApprovalPreview("F2: approve / Enter: cancel\nSend memo?\nhello")
        val sameText=HudApprovalPreview(preview.text)
        assertNotEquals(preview.id,sameText.id)
        val state=message(preview.text)
        assertTrue(preview.matches(state,projection.page(state)))
        assertTrue(preview.matches(state,projection.withFeedback(projection.page(state)!!,
            HudGestureFeedback(activity=HudActivityStatus(recording=HudRecordingState.RECORDING)))))
        assertFalse(preview.matches(state,null))
        assertFalse(preview.matches(HudState(),null))
        val different=message(preview.text+"!")
        assertFalse(preview.matches(different,projection.page(different)))
        val mock=message(preview.text,DataOrigin.MOCK)
        assertFalse(preview.matches(mock,projection.page(mock)))
        val long=HudApprovalPreview("x".repeat(4097))
        val longState=message(long.text)
        assertFalse(long.matches(longState,projection.page(longState)))
    }
    @Test fun receiptsAreContinuityAndOwnerBound() {
        val p=HudApprovalPreview("approve")
        val old=HudApprovalReceipt(p.id,1,1)
        assertEquals(old,HudApprovalReceipt(p.id,1,1))
        assertNotEquals(old,HudApprovalReceipt(p.id,1,2))
        assertNotEquals(old,HudApprovalReceipt(p.id,2,1))
        assertNotEquals(old,HudApprovalReceipt(HudApprovalPreview("approve").id,1,1))
    }
    @Test fun incompleteOrEllipsizedPreviewNeverGetsBodyFit() {
        val ok=PreviewBodyFit.Line(0,0f,80f)
        fun fit(exact:Boolean=true,end:Int=12,height:Int=40,
                lines:List<PreviewBodyFit.Line> = listOf(ok,ok)) =
            PreviewBodyFit.complete(exact,12,end,height,40,lines,100)
        assertTrue(fit())
        assertFalse(fit(exact=false))
        assertFalse(fit(end=11))
        assertFalse(fit(height=41))
        assertFalse(fit(lines=listOf(ok,ok.copy(ellipsis=1))))
        assertFalse(fit(lines=listOf(ok,ok.copy(right=101f))))
        assertFalse(fit(lines=listOf(ok.copy(left=-1f))))
        assertFalse(fit(lines=emptyList()))
    }
}
