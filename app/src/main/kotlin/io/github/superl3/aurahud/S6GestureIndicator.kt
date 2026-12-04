package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.hardware.*
import io.github.superl3.aurahud.renderer.HudFeedbackTone
import io.github.superl3.aurahud.renderer.HudGestureFeedback

/** S6 read-only presentation. Detector phases come from B, action receipts from M.
 * No poses or coordinates stored, no input emission or idle/ownership mutation. */
internal class S6GestureIndicator {
    private data class Receipt(val generation: TrackingGeneration, val event: InputEvent,
        val routed: InputKind?, val recordedAt: Long)
    private var recent: Receipt? = null

    fun reset() { recent = null }

    fun handReady(event: InputEvent, snapshot: TrackingSnapshot): Boolean =
        snapshot.handAvailability == Availability.AVAILABLE &&
            when (event.kind) {
                InputKind.SELECT -> HandSide.RIGHT in snapshot.pinchHands
                InputKind.NEXT -> HandSide.LEFT in snapshot.pinchHands
                else -> false
            }

    private fun available(event: InputEvent, snapshot: TrackingSnapshot): Boolean =
        when(event.source) {
            InputSource.HEAD_GESTURE -> snapshot.headCalibrated && snapshot.headOrientationUsable
            InputSource.HAND_TRACKING -> handReady(event,snapshot)
            else -> false
        }

    fun record(event: InputEvent, routed: InputKind?, snapshot: TrackingSnapshot, now: Long) {
        val generation=snapshot.generation ?: return
        if (now-event.monotonicNanos !in 0..300_000_000L || !available(event,snapshot)) return
        recent=Receipt(generation,event,routed,now)
    }

    fun current(snapshot: TrackingSnapshot, now: Long, korean: Boolean): HudGestureFeedback {
        fun l(en:String,ko:String)=if(korean) ko else en
        fun status(label:String,detail:String,tone:HudFeedbackTone)=HudGestureFeedback(label,detail,tone)
        fun waiting(label:String,detail:String)=status(label,detail,HudFeedbackTone.CANDIDATE)
        val head=snapshot.headGesturePhase
        val left=snapshot.leftPinchPhase
        val right=snapshot.rightPinchPhase
        if(snapshot.generation==null) {
            recent=null
            return status(l("Tracking","추적 대기"),l("Waiting for session","세션 연결 중"),HudFeedbackTone.UNAVAILABLE)
        }
        val hold=l("Hold briefly","유지 중")
        // The current detector phase takes priority over an earlier action receipt.
        when {
            head==HeadGesturePhase.NOD_RETURN -> return waiting(l("Nod down","고개 숙임"),l("Return forward","정면 복귀"))
            head==HeadGesturePhase.NOD_DOWN -> return waiting(l("Nod down","고개 숙임"),hold)
            head==HeadGesturePhase.LOOK_UP -> return waiting(l("Look up","고개 들기"),hold)
            left==PinchPhase.CLOSING && right==PinchPhase.CLOSING -> return waiting(l("Both pinches","양손 핀치"),hold)
            right==PinchPhase.CLOSING -> return waiting(l("Right pinch","오른손 핀치"),hold)
            left==PinchPhase.CLOSING -> return waiting(l("Left pinch","왼손 핀치"),hold)
        }
        recent?.let { r ->
            if (r.generation === snapshot.generation &&
                now-r.recordedAt in 0..1_300_000_000L && available(r.event,snapshot)) {
                val name = when(r.event.source) {
                    InputSource.HEAD_GESTURE -> if(r.event.kind==InputKind.BACK) l("Nod down","고개 숙임") else l("Look up","고개 들기")
                    else -> if(r.event.kind==InputKind.NEXT) l("Left pinch","왼손 핀치") else l("Right pinch","오른손 핀치")
                }
                val detail=when(r.routed) {
                    InputKind.TOGGLE -> l("Toggle recognized","표시 인식")
                    InputKind.SELECT -> l("Select recognized","선택 인식")
                    InputKind.NEXT -> l("Next recognized","이동 인식")
                    InputKind.BACK -> l("Back recognized","뒤로 인식")
                    null -> l("Not routed","입력 제한")
                    else -> l("Recognized","인식 완료")
                }
                return status(name,detail,if(r.routed==null) HudFeedbackTone.UNAVAILABLE else HudFeedbackTone.RECOGNIZED)
            }
            recent=null
        }
        if(head==HeadGesturePhase.CALIBRATING) return waiting(l("Calibrating","자세 보정"),l("Look forward","정면을 보세요"))
        if(head==HeadGesturePhase.UNAVAILABLE && left==PinchPhase.UNAVAILABLE && right==PinchPhase.UNAVAILABLE)
            return status(l("Tracking lost","추적 없음"),l("Reacquiring","다시 인식 중"),HudFeedbackTone.UNAVAILABLE)
        val h=if(head==HeadGesturePhase.READY) l("Head ready","머리 준비") else if(head==HeadGesturePhase.REARM) l("Face forward","정면 복귀") else l("Head --","머리 --")
        val hands=when {
            left==PinchPhase.READY && right==PinchPhase.READY -> l("L/R ready","양손 준비")
            right==PinchPhase.READY -> l("R ready","오른손 준비")
            left==PinchPhase.READY -> l("L ready","왼손 준비")
            left==PinchPhase.OPEN_HAND || right==PinchPhase.OPEN_HAND -> l("Open fingers","손가락 펴기")
            else -> l("Hands --","손 --")
        }
        return status(l("Gesture ready","제스처 대기"),"$h / $hands",HudFeedbackTone.NEUTRAL)
    }
}
