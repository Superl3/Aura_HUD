package com.aurahud.stockxr

import android.os.Bundle
import android.content.pm.PackageManager
import android.graphics.Color
import android.util.Log
import android.view.Gravity
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.xr.runtime.*
import androidx.xr.runtime.math.*
import androidx.xr.arcore.*
import androidx.xr.scenecore.*
import kotlinx.coroutines.*
import kotlin.math.*

class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Session? = null
    private var panel: PanelEntity? = null
    private var test: Job? = null
    private lateinit var status: TextView
    private val headPermission = "android.permission.HEAD_TRACKING"
    private val handPermission = "android.permission.HAND_TRACKING"
    private fun log(s: String) { Log.i("AuraXrS4", s) }
    private fun show(s: String) { status.text = s; log(s) }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        status = TextView(this).apply { textSize = 18f; text = "S4: creating Jetpack XR session" }
        root.addView(status)
        root.addView(Button(this).apply { text="Grant permissions / run 45s test"; setOnClickListener { prepare() } })
        root.addView(Button(this).apply { text="Exit"; setOnClickListener { finish() } })
        setContentView(root)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { Session.create(context=this@MainActivity, lifecycleOwner=this@MainActivity) }
                log("SESSION_CREATE "+result.javaClass.simpleName)
                if (result is SessionCreateSuccess) {
                    session = result.session
                    log("SCENE_AVAILABLE "+result.session.scene.javaClass.simpleName)
                    log("PASSTHROUGH_OPACITY "+result.session.scene.spatialEnvironment.currentPassthroughOpacity)
                    show("Session ready. Press Grant permissions / run 45s test.")
                } else show("Session unavailable: "+result.javaClass.simpleName)
            } catch(e: Exception) { show("SESSION_ERROR "+e.javaClass.simpleName); Log.e("AuraXrS4","Session error",e) }
        }
    }
    private fun prepare() {
        if(session==null) { show("No session available"); return }
        val p=listOf(headPermission,handPermission).filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(p.isNotEmpty()) requestPermissions(p.toTypedArray(), 4) else start()
    }
    override fun onRequestPermissionsResult(code: Int, p: Array<String>, g: IntArray) {
        super.onRequestPermissionsResult(code,p,g)
        if(code==4) { p.forEachIndexed { i,s -> log("GRANT "+s+"="+(g.getOrNull(i)==PackageManager.PERMISSION_GRANTED)) }; start() }
    }
    private fun start() {
        val s=session?:return
        if(test?.isActive==true) return
        test=scope.launch {
            var headCount=0; var headTracked=0; var hudUpdates=0; var leftCount=0; var rightCount=0
            var leftTracked=0; var rightTracked=0; var leftPinch=0; var rightPinch=0
            var maxDelta=0f; var maxAngle=0f; var first: Pose?=null
            val jobs=mutableListOf<Job>()
            try {
                val h=checkSelfPermission(headPermission)==PackageManager.PERMISSION_GRANTED
                val a=checkSelfPermission(handPermission)==PackageManager.PERMISSION_GRANTED
                log("PERMISSIONS head="+h+" hand="+a)
                if(h) try {
                    val res=s.configure(Config.Builder(s.config).setDeviceTracking(DeviceTrackingMode.SPATIAL).build())
                    log("HEAD_CONFIG "+res.javaClass.simpleName)
                } catch(e:Exception) { log("HEAD_CONFIG_ERROR "+e.javaClass.simpleName) }
                if(a) try {
                    val res=s.configure(Config.Builder(s.config).setHandTracking(HandTrackingMode.BOTH).build())
                    log("HAND_CONFIG "+res.javaClass.simpleName)
                } catch(e:Exception) { log("HAND_CONFIG_ERROR "+e.javaClass.simpleName) }
                val label=TextView(this@MainActivity).apply { text="AURA  |  S4"; textSize=28f; setTextColor(Color.GREEN); gravity=Gravity.CENTER; setBackgroundColor(Color.TRANSPARENT) }
                try {
                    panel=PanelEntity.create(s,label,FloatSize2d(0.34f,0.09f),"S4-HUD",Pose(Vector3(0f,0.1f,-1f)), parent=s.scene.activitySpace)
                    panel?.cornerRadius=0f
                    panel?.setEnabled(false)
                    log("PANEL_CREATE OK parentAttached="+(panel?.parent==s.scene.activitySpace)+" pixels="+panel?.sizeInPixels+" size="+panel?.size)
                } catch(e:Exception) { log("PANEL_CREATE_ERROR "+e.javaClass.simpleName) }
                if(h) try {
                    val device=ArDevice.getInstance(s)
                    jobs+=launch {
                        try { device.state.collect { st ->
                            headCount++
                            if(st.trackingState==TrackingState.TRACKING) {
                                headTracked++
                                val pose=st.devicePose
                                if(first==null) first=pose
                                val base=first!!
                                val d=pose.translation-base.translation
                                maxDelta=max(maxDelta,sqrt(d.x*d.x+d.y*d.y+d.z*d.z))
                                val q=pose.rotation; val q0=base.rotation
                                val dot=abs(q.x*q0.x+q.y*q0.y+q.z*q0.z+q.w*q0.w).coerceIn(0f,1f)
                                maxAngle=max(maxAngle,(2*acos(dot)*180/PI).toFloat())
                                val target=Pose(pose.translation+pose.rotation*Vector3(0f,0.10f,-1f),pose.rotation)
                                val transformed=s.scene.perceptionSpace.transformPoseTo(target,s.scene.activitySpace)
                                panel?.setPose(transformed)
                                hudUpdates++
                            }
                        }} catch(e:CancellationException){throw e} catch(e:Exception){log("HEAD_STREAM_ERROR "+e.javaClass.simpleName)}
                    }
                } catch(e:Exception) { log("HEAD_API_ERROR "+e.javaClass.simpleName) }
                if(a) for(side in listOf("left","right")) try {
                    val hand=if(side=="left") Hand.left(s) else Hand.right(s)
                    jobs+=launch {
                        var wasPinch=false
                        try { hand.state.collect { st ->
                            if(side=="left")leftCount++ else rightCount++
                            if(st.trackingState==TrackingState.TRACKING) {
                                if(side=="left")leftTracked++ else rightTracked++
                                val thumb=st.handJoints[HandJointType.THUMB_TIP]?.translation
                                val index=st.handJoints[HandJointType.INDEX_TIP]?.translation
                                if(thumb!=null && index!=null) {
                                    val d=thumb-index; val dist=sqrt(d.x*d.x+d.y*d.y+d.z*d.z)
                                    val now=if(wasPinch)dist<0.045f else dist<0.025f
                                    if(now&&!wasPinch) { if(side=="left")leftPinch++ else rightPinch++; log("PINCH "+side) }
                                    wasPinch=now
                                }
                            } else wasPinch=false
                        }} catch(e:CancellationException){throw e} catch(e:Exception){log("HAND_STREAM_ERROR "+side+" "+e.javaClass.simpleName)}
                    }
                } catch(e:Exception){log("HAND_API_ERROR "+side+" "+e.javaClass.simpleName)}
                show("Test starts in 5s. Look around, lean left/right and pinch both hands. Green HUD for 30s; then hidden 10s.")
                delay(5000)
                if(panel?.parent==s.scene.activitySpace && headTracked>0) {
                    panel?.setEnabled(true)
                    s.scene.mainPanelEntity.setEnabled(false)
                    log("HUD_ENABLED mainPanel=false attached="+(panel?.parent==s.scene.activitySpace)+" enabled="+panel?.isEnabled()+" alpha="+panel?.getAlpha())
                } else log("HUD_NOT_ENABLED no tracked pose or panel")
                repeat(3) { delay(10000); log("PROGRESS head="+headTracked+" left="+leftTracked+" right="+rightTracked+" hud="+hudUpdates) }
                panel?.setEnabled(false)
                log("HUD_DISABLED enabled="+panel?.isEnabled())
                delay(10000)
            } catch(e:CancellationException) { throw e } catch(e:Exception){log("TEST_ERROR "+e.javaClass.simpleName)} finally {
                jobs.forEach { it.cancel() }
                runCatching { panel?.setEnabled(false); panel?.parent=null; panel=null; s.scene.mainPanelEntity.setEnabled(true) }
                runCatching { s.configure(Config.Builder(s.config).setDeviceTracking(DeviceTrackingMode.DISABLED).setHandTracking(HandTrackingMode.DISABLED).build()); log("TRACKING_RESET") }; show("RESULT head="+headCount+" tracked="+headTracked+" translationMaxM="+maxDelta+" rotationMaxDeg="+maxAngle+" hudUpdates="+hudUpdates+" left="+leftCount+" leftTracked="+leftTracked+" leftPinch="+leftPinch+" right="+rightCount+" rightTracked="+rightTracked+" rightPinch="+rightPinch)
            }
        }
    }
    override fun onPause() { super.onPause(); test?.cancel() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

