package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import java.util.Collections
import java.util.WeakHashMap

/** Main-dispatcher, composition-scoped consumption helper for M3.
 * Nothing here opens a feature, starts capture, touches idle or owns HUD state.
 * Natural mode never uses the legacy kind -> left/right mapping.
 */
class NaturalHudRouting {
    private var generation: TrackingGeneration? = null
    private var consumedAt: Long = Long.MIN_VALUE
    private val retired=Collections.newSetFromMap(WeakHashMap<TrackingGeneration,Boolean>())

    private fun consume(snapshot: TrackingSnapshot, expected: TrackingGeneration,
                        time: Long, now: Long): Boolean {
        if(snapshot.generation!==expected || time<0 || now-time !in 0..MAX_SAMPLE_GAP) return false
        if(expected in retired) return false
        if(generation!==expected) {
            generation?.let { retired.add(it) }
            generation=expected
        }
        if(time<=consumedAt) return false
        consumedAt=time
        return true
    }

    /** Only user-interface navigation is permitted. A sensitive feature may be
     * exposed by M only via an explicitly navigation-only selection predicate.
     * In particular, the natural pinch is not a hidden-HUD wake or AI submit.
     */
    fun hand(event: InputEvent, snapshot: TrackingSnapshot, expected: TrackingGeneration,
             nowNanos: Long, state: HudState, owner: HudOwner,
             selectionIsNavigationOnly: (FeatureId)->Boolean = {
                 it in setOf(FeatureId.NOTIFICATIONS,FeatureId.MEMO,FeatureId.TELEPROMPTER)
             }): InputEvent? {
        if(snapshot.handAvailability!=Availability.AVAILABLE || snapshot.headPose==null ||
            !snapshot.headOrientationUsable ||
            snapshot.naturalGesture?.matches(event,nowNanos,snapshot.pinchHands)!=true ||
            !consume(snapshot,expected,event.monotonicNanos,nowNanos)) return null
        if(state.mode==HudMode.HIDDEN || owner!=HudOwner.UTILITY) return null
        if(event.kind !in setOf(InputKind.SELECT,InputKind.NEXT,InputKind.PREVIOUS)) return null
        if(event.kind==InputKind.SELECT && state.content is HudContent.Menu) {
            val selected=(state.content as HudContent.Menu).selectedFeature ?: return null
            if(!selectionIsNavigationOnly(selected)) return null
        }
        return event
    }

    /** Returns exactly one dashboard/quick-menu request, never a media action.
     * A wrist receipt cannot wake the HUD by itself; M handles the returned
     * navigation request with current foreground/ownership/consent policy.
     */
    fun wrist(snapshot: TrackingSnapshot, expected: TrackingGeneration, nowNanos: Long): WristHudTarget? {
        val wrist=snapshot.wristGesture ?: return null
        val r=wrist.fresh(nowNanos) ?: return null
        if(wrist.phase!=WristGesturePhase.LATCHED || wrist.side!=r.side ||
            snapshot.handAvailability!=Availability.AVAILABLE || r.side !in snapshot.pinchHands ||
            snapshot.headPose==null || !snapshot.headOrientationUsable ||
            !consume(snapshot,expected,r.monotonicNanos,nowNanos)) return null
        return r.target
    }
}
