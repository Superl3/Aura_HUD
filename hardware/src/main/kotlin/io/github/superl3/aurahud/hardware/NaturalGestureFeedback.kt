package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import java.util.Locale

enum class NaturalFeedbackTone { NEUTRAL, CANDIDATE, RECOGNIZED, UNAVAILABLE }
data class NaturalFeedback(val label:String,val detail:String,val tone:NaturalFeedbackTone)

/** Read-only phase projection for the M3 presentation boundary. M records
 * routing outcome, not just detector success. No pose history, no second
 * classifier, no HUD wake or idle extension. Main dispatcher confined.
 */
class NaturalGestureFeedbackPresenter {
    private data class Receipt(val generation:TrackingGeneration,val side:HandSide,
        val action:String,val accepted:Boolean,val time:Long,val wrist:Boolean)
    private var recent:Receipt?=null
    fun reset() { recent=null }

    fun recordHand(event:InputEvent,snapshot:TrackingSnapshot,accepted:Boolean,now:Long) {
        val generation=snapshot.generation ?: return
        val natural=snapshot.naturalGesture ?: return
        if(!natural.matches(event,now,snapshot.pinchHands)) return
        val r=natural.receipt ?: return
        recent=Receipt(generation,r.side,r.kind.name,accepted,now,false)
    }
    fun recordWrist(snapshot:TrackingSnapshot,accepted:Boolean,now:Long) {
        val generation=snapshot.generation ?: return
        val w=snapshot.wristGesture ?: return
        val r=w.fresh(now) ?: return
        if(w.phase!=WristGesturePhase.LATCHED || r.side !in snapshot.pinchHands) return
        recent=Receipt(generation,r.side,r.target.name,accepted,now,true)
    }

    fun current(snapshot:TrackingSnapshot,now:Long,locale:Locale):NaturalFeedback {
        val ko=locale.language=="ko"
        fun l(en:String,kr:String)=if(ko) kr else en
        fun msg(en:String,kr:String,de:String,dk:String,tone:NaturalFeedbackTone=NaturalFeedbackTone.NEUTRAL)=
            NaturalFeedback(l(en,kr),l(de,dk),tone)
        fun hand(side:HandSide)=if(side==HandSide.LEFT) l("Left hand","왼손") else l("Right hand","오른손")
        fun wrist(side:HandSide)=if(side==HandSide.LEFT) l("Left wrist","왼쪽 손목") else l("Right wrist","오른쪽 손목")
        val candidate=NaturalFeedbackTone.CANDIDATE
        val blocked=NaturalFeedbackTone.UNAVAILABLE
        val generation=snapshot.generation
        if(generation==null) {
            recent=null
            return msg("Tracking","추적 대기","Waiting for XR session","XR 세션 대기",blocked)
        }
        if(snapshot.headAvailability==Availability.PERMISSION_REQUIRED ||
            snapshot.handAvailability==Availability.PERMISSION_REQUIRED) {
            recent=null
            return msg("Input limited","조작 제한","Tracking permission needed","추적 권한 필요",blocked)
        }
        val head=snapshot.headGesturePhase
        when(head) {
            HeadGesturePhase.LOOK_UP -> return msg("Look up","고개 들기","Hold briefly","잠시 유지",candidate)
            HeadGesturePhase.NOD_DOWN -> return msg("Nod down","고개 숙임","Hold briefly","잠시 유지",candidate)
            HeadGesturePhase.NOD_RETURN -> return msg("Nod down","고개 숙임","Return forward","정면 복귀",candidate)
            else -> Unit
        }
        val n=snapshot.naturalGesture
        val w=snapshot.wristGesture
        if(w?.phase==WristGesturePhase.AMBIGUOUS ||
            n?.left==NaturalGesturePhase.CANCELLED || n?.right==NaturalGesturePhase.CANCELLED) {
            recent=null
            return msg("Input cancelled","입력 취소","Release both hands","양손 조작 해제",blocked)
        }
        if(w?.phase==WristGesturePhase.HOLD && w.side!=null)
            return NaturalFeedback(wrist(w.side),l("Hold to open","유지하면 열림"),candidate)
        if(n?.owner!=null) {
            val phase=if(n.owner==HandSide.LEFT) n.left else n.right
            if(phase==NaturalGesturePhase.DRAG)
                return NaturalFeedback(hand(n.owner),l("Move / release","이동 후 놓기"),candidate)
            if(phase==NaturalGesturePhase.PINCH)
                return NaturalFeedback(hand(n.owner),l("Pinch / release","핀치 후 놓기"),candidate)
        }
        recent?.let { r ->
            val handPhase=if(r.side==HandSide.LEFT) n?.left else n?.right
            val geometryCurrent=if(r.wrist) w?.phase==WristGesturePhase.LATCHED && w.side==r.side
                else handPhase!=null && handPhase!=NaturalGesturePhase.UNAVAILABLE
            if(r.generation===generation && now-r.time in 0..1_300_000_000L &&
                r.side in snapshot.pinchHands && snapshot.headPose!=null && geometryCurrent) {
                val detail=if(!r.accepted) l("Input restricted","입력 제한") else when(r.action) {
                    "SELECT" -> l("Selected","선택 인식")
                    "NEXT" -> l("Next","다음 인식")
                    "PREVIOUS" -> l("Previous","이전 인식")
                    "DASHBOARD" -> l("Dashboard","대시보드 인식")
                    "QUICK_MENU" -> l("Quick menu","퀵 메뉴 인식")
                    else -> l("Recognized","인식 완료")
                }
                return NaturalFeedback(if(r.wrist) wrist(r.side) else hand(r.side),detail,
                    if(r.accepted) NaturalFeedbackTone.RECOGNIZED else blocked)
            }
            recent=null
        }
        if(w?.phase==WristGesturePhase.REARM || w?.phase==WristGesturePhase.LATCHED)
            return msg("Wrist gesture","손목 호출","Move away to rearm","자세 해제 후 재시도")
        if(head==HeadGesturePhase.CALIBRATING)
            return msg("Calibration","자세 보정","Look forward","정면을 보세요",candidate)
        if(!snapshot.headOrientationUsable || snapshot.headPose==null)
            return msg("Tracking lost","추적 손실","Head pose required","머리 위치·방향 필요",blocked)
        if(n==null)
            return msg("Natural gestures off","자연 제스처 꺼짐","Use configured controls","기존 조작 사용",blocked)
        val phases=listOf(n.left,n.right)
        if(phases.all { it==NaturalGesturePhase.UNAVAILABLE })
            return if(snapshot.pinchHands.isEmpty())
                msg("Hands lost","손 추적 손실","Reacquiring","다시 인식 중",blocked)
            else msg("Input limited","조작 제한","Full hand joints required","전체 손 관절 필요",blocked)
        if(phases.any { it==NaturalGesturePhase.OPEN_DWELL })
            return msg("Open fingers","손가락 펴기","Hold briefly","잠시 유지",candidate)
        if(phases.any { it==NaturalGesturePhase.READY })
            return msg("Gesture ready","제스처 준비","Pinch or move","핀치 또는 이동")
        return msg("Align hand","손 자세 맞춤","Tilt palm toward view","손바닥을 비스듬히")
    }
}
