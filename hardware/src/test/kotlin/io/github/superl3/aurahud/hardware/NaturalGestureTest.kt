package io.github.superl3.aurahud.hardware

import io.github.superl3.aurahud.contract.*
import org.junit.Assert.*
import org.junit.Test

class NaturalGestureTest {
    private fun ns(ms:Long)=ms*1_000_000
    private fun g(distance:Float,x:Float=0f,y:Float=0f,strict:Boolean=true,relaxed:Boolean=true)=
        GestureGeometry(strict,relaxed,distance,Vec3(x,y,0f))
    private fun rig()=NaturalGestureDetector(PinchConfig(enabled=true,naturalInteraction=true,dwellMs=120))
    private fun arm(d:NaturalGestureDetector,side:HandSide,start:Long=0) {
        for(ms in start..start+300 step 100) {
            d.sample(ns(ms),if(side==HandSide.LEFT) g(.06f) else null,if(side==HandSide.RIGHT) g(.06f) else null)
        }
    }
    private fun send(d:NaturalGestureDetector,side:HandSide,ms:Long,g:GestureGeometry?)=
        d.sample(ns(ms),if(side==HandSide.LEFT) g else null,if(side==HandSide.RIGHT) g else null)
    @Test fun bothHandsSelectAndMoveWithIdenticalMappingAndOneRelease() {
        for(side in HandSide.entries) for((dx,kind) in listOf(0f to InputKind.SELECT,.08f to InputKind.NEXT,-.08f to InputKind.PREVIOUS)) {
            val d=rig(); arm(d,side)
            assertNull(send(d,side,310,g(.01f)))
            assertEquals(side,d.snapshot().owner)
            assertNull(send(d,side,440,g(.01f,dx)))
            val result=send(d,side,460,g(.06f,dx))!!
            assertEquals(NaturalGestureReceipt(side,kind,ns(460)),result)
            assertTrue(d.snapshot().matches(InputEvent(InputSource.HAND_TRACKING,kind,ns(460)),ns(480),setOf(side)))
            assertFalse(d.snapshot().matches(InputEvent(InputSource.HAND_TRACKING,kind,ns(460)),ns(480),setOf(if(side==HandSide.LEFT) HandSide.RIGHT else HandSide.LEFT)))
            assertNull(send(d,side,480,g(.06f,dx)))
            assertNull(send(d,side,500,g(.01f)))
            assertNull(send(d,side,640,g(.01f)))
            assertNull(send(d,side,660,g(.06f)))
        }
    }
    @Test fun naturalGripWithoutAlignmentAndQuickPinchNeverEmit() {
        val d=rig()
        for(ms in 0L..900L step 50) assertNull(d.sample(ns(ms),g(if(ms%100==0L) .01f else .06f,strict=false,relaxed=false),null))
        arm(d,HandSide.LEFT,1000)
        assertNull(send(d,HandSide.LEFT,1310,g(.01f)))
        assertNull(send(d,HandSide.LEFT,1370,g(.06f)))
    }
    @Test fun simultaneousAndSecondOwnerCancelUntilFreshOpenDwell() {
        for(simultaneous in listOf(true,false)) {
            val d=rig()
            for(ms in 0L..300 step 100) d.sample(ns(ms),g(.06f),g(.06f))
            d.sample(ns(310),g(.01f),g(if(simultaneous) .01f else .06f))
            if(!simultaneous) { assertEquals(HandSide.LEFT,d.snapshot().owner); d.sample(ns(330),g(.01f),g(.01f)) }
            assertNull(d.snapshot().owner)
            assertNull(d.sample(ns(460),g(.01f),g(.01f)))
            assertNull(d.sample(ns(480),g(.06f),g(.06f)))
            assertNull(d.sample(ns(490),g(.01f),g(.06f)))
            assertNull(d.sample(ns(650),g(.01f),g(.06f)))
            assertNull(d.sample(ns(670),g(.06f),g(.06f)))
            arm(d,HandSide.RIGHT,700)
            send(d,HandSide.RIGHT,1010,g(.01f))
            send(d,HandSide.RIGHT,1140,g(.01f))
            assertEquals(HandSide.RIGHT,send(d,HandSide.RIGHT,1160,g(.06f))!!.side)
        }
    }
    @Test fun lossGapHeadChangeAmbiguousMovementAndReceiptExpiry() {
        for(reason in 0..4) {
            val d=rig(); arm(d,HandSide.LEFT)
            send(d,HandSide.LEFT,310,g(.01f))
            when(reason) {
                0 -> send(d,HandSide.LEFT,330,null)
                1 -> send(d,HandSide.LEFT,700,g(.01f))
                2 -> send(d,HandSide.LEFT,330,g(.01f,strict=false,relaxed=false))
                3 -> send(d,HandSide.LEFT,440,g(.01f,.08f,.06f))
                4 -> send(d,HandSide.LEFT,440,g(.01f,.045f))
            }
            assertNull(send(d,HandSide.LEFT,720,g(.06f,if(reason==3) .08f else .045f)))
        }
        val d=rig(); arm(d,HandSide.RIGHT)
        send(d,HandSide.RIGHT,310,g(.01f)); send(d,HandSide.RIGHT,440,g(.01f))
        assertNotNull(send(d,HandSide.RIGHT,460,g(.06f)))
        d.expireReceipt(ns(761)); assertNull(d.snapshot().receipt)
    }
    @Test fun closedDwellCannotBeInferredFromReleaseOrStaleSample() {
        val d=rig(); arm(d,HandSide.LEFT)
        send(d,HandSide.LEFT,310,g(.01f))
        assertNull(send(d,HandSide.LEFT,310,g(.01f)))
        assertNull(send(d,HandSide.LEFT,500,g(.06f)))
    }


    @Test fun headTranslationOrRotationDuringPinchCancelsEvenWhenHandLooksLikeDrag() {
        for(g in listOf(g(.01f,.08f).copy(headOrigin=Vec3(.05f,0f,0f)),
            g(.01f,.08f).copy(headForward=Vec3(.3f,0f,-.954f)))) {
            val d=rig(); arm(d,HandSide.LEFT)
            send(d,HandSide.LEFT,310,g(.01f))
            assertNull(send(d,HandSide.LEFT,440,g))
            assertNull(send(d,HandSide.LEFT,460,g.copy(pinchMeters=.06f)))
        }
    }
    @Test fun unarmedCompetingIntentionalPinchCancelsOwner() {
        val d=rig(); arm(d,HandSide.LEFT)
        send(d,HandSide.LEFT,310,g(.01f))
        assertNull(d.sample(ns(440),g(.01f),g(.01f)))
        assertNull(d.sample(ns(460),g(.06f),g(.01f)))
    }

    private fun pos(x:Float,y:Float,z:Float)=NativePoseSample(x,y,z,0f,0f,0f,1f,true,true,true,true)
    @Test fun wristLookUsesRealHorizontalWristDorsalGeometryForBothSides() {
        val head=HeadPose(0f,0f,0f,0f,0f,0f,1f,1L,DataOrigin.DEVICE)
        for(side in HandSide.entries) {
            val sign=if(side==HandSide.LEFT) 1f else -1f
            val x=.07f*sign
            val joints=mapOf("PALM" to pos(x,0f,-.4f),"WRIST" to pos(0f,0f,-.4f),
                "INDEX_METACARPAL" to pos(x,.03f,-.4f),"LITTLE_METACARPAL" to pos(x,-.03f,-.4f),
                "MIDDLE_TIP" to pos(x+.09f*sign,0f,-.4f),"RING_TIP" to pos(x+.08f*sign,-.01f,-.4f),
                "LITTLE_TIP" to pos(x+.07f*sign,-.025f,-.4f))
            val sample=NativeHandSample(true,pos(x,.03f,-.4f),pos(x,-.03f,-.4f))
            val result=NaturalHandGeometry.measure(head,side,sample,joints)!!
            assertTrue(result.wrist!!.strict)
            assertFalse(result.relaxedIntent)
            assertNull(NaturalHandGeometry.measure(head,side,sample,joints-"WRIST"))
            assertFalse(NaturalHandGeometry.measure(head,side,sample,
                joints+("WRIST" to pos(x,-.07f,-.4f)))?.wrist?.strict==true)
        }
    }

    @Test fun actualJointGeometryMirrorsHandsRejectsMissingUntrackedAndAwayPalm() {
        val head=HeadPose(0f,0f,0f,0f,0f,0f,1f,1L,DataOrigin.DEVICE)
        for(side in HandSide.entries) {
            val sign=if(side==HandSide.LEFT) 1f else -1f
            val joints=mapOf("PALM" to pos(0f,0f,-.4f), "WRIST" to pos(0f,-.07f,-.4f),
                "INDEX_METACARPAL" to pos(sign*.018f,.01f,-.376f), "LITTLE_METACARPAL" to pos(-sign*.018f,.01f,-.424f),
                "MIDDLE_TIP" to pos(0f,.09f,-.4f),"RING_TIP" to pos(-sign*.01f,.08f,-.4f),
                "LITTLE_TIP" to pos(-sign*.025f,.07f,-.4f))
            val sample=NativeHandSample(true,pos(-.03f,.05f,-.4f),pos(.03f,.05f,-.4f))
            assertTrue(NaturalHandGeometry.measure(head,side,sample,joints)!!.strictIntent)
            val frontal=joints+("INDEX_METACARPAL" to pos(sign*.03f,.01f,-.4f))+
                ("LITTLE_METACARPAL" to pos(-sign*.03f,.01f,-.4f))
            assertFalse(NaturalHandGeometry.measure(head,side,sample,frontal)!!.relaxedIntent)
            assertNull(NaturalHandGeometry.measure(head,side,sample,joints-"WRIST"))
            assertNull(NaturalHandGeometry.measure(head,side,sample,joints+("PALM" to joints.getValue("PALM").copy(positionTracked=false))))
            assertFalse(NaturalHandGeometry.measure(head,side,sample,joints+("INDEX_METACARPAL" to joints.getValue("LITTLE_METACARPAL"))+("LITTLE_METACARPAL" to joints.getValue("INDEX_METACARPAL")))!!.relaxedIntent)
            assertFalse(NaturalHandGeometry.measure(head.copy(x=.8f),side,sample,joints)!!.strictIntent)
        }
    }
}
