package io.github.superl3.aurahud

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import io.github.superl3.aurahud.assistant.AssistantController
import io.github.superl3.aurahud.assistant.AssistantMode
import io.github.superl3.aurahud.transport.CompanionTextKind
import android.content.pm.PackageManager
import io.github.superl3.aurahud.assistant.AssistantModule
import io.github.superl3.aurahud.assistant.SessionGeminiSettings
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.renderer.HudPlacement
import io.github.superl3.aurahud.renderer.HudGestureFeedback
import io.github.superl3.aurahud.hardware.*
import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.renderer.*
import io.github.superl3.aurahud.hardware.LiveHardware
import io.github.superl3.aurahud.hardware.GestureConfig
import io.github.superl3.aurahud.hardware.PinchConfig
import io.github.superl3.aurahud.transport.PuckCompanionTransport
import io.github.superl3.aurahud.utility.UtilityController
import io.github.superl3.aurahud.utility.UtilityFeature
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import java.util.Locale

/** Real app composition. Activities share the process microphone arbiter and A's XR gate.
 * Only typed D1 requests are enabled until D2 accepts the M0 microphone contract. */
abstract class HudActivity : ComponentActivity() {
    protected abstract val managed: Boolean
    protected val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected var foreground = false
        private set
    protected var ready = false
        private set
    private val handler = Handler(Looper.getMainLooper())
    private val ownership = HudFeatureOwnership()
    private lateinit var utility: UtilityController
    private var utilityPresentationJob: Job? = null
    private lateinit var composition: LiveComposition
    private lateinit var settings: AppSettings
    private lateinit var assistant: AssistantController
    private val credentials = SessionGeminiSettings()
    private lateinit var bindings: ProductionBindings
    protected var hardware: LiveHardware? = null
        private set
    private var hardwareInput: Job? = null
    private var s6ProbeJob: Job? = null
    private var s6CalibrationJob: Job? = null
    private var s6FeedbackShown = false
    private val s6Indicator = S6GestureIndicator()
    protected var s6GestureFeedback: HudGestureFeedback? = null
        private set
    private val naturalTrial get() = BuildConfig.DEBUG && BuildConfig.M3_NATURAL_TRIAL && !managed
    private val gestureTrial get() = BuildConfig.DEBUG && (BuildConfig.S6_GESTURES || naturalTrial) && !managed
    private val naturalRouting=NaturalHudRouting()
    private val naturalFeedback=NaturalGestureFeedbackPresenter()
    private var mediaStatusJob:Job?=null
    private var realtime:M3RealtimeSession?=null
    private class ToolApproval(val lease:HudOwnerLease,val request:HudToolRequest,
                               val session:M3RealtimeSession,val preview:String,
                               val accepted:CompletableDeferred<Boolean>) {
        val input=ToolApprovalInput()
        val identity=HudApprovalPreview(preview)
        val presentation=ToolPresentationGate<HudApprovalReceipt>()
        val expiresAt=SystemClock.uptimeMillis()+7000
    }
    private var toolApproval:ToolApproval?=null
    protected fun activeApprovalPreview():HudApprovalPreview?=toolApproval?.identity
    // Managed has no equivalent exact native layer receipt; sensitive tools fail closed.
    protected open fun presentedApproval(preview:HudApprovalPreview):HudApprovalReceipt?=null
    private var phone: PuckCompanionTransport? = null
    private val phoneOwner = Any()
    private var speechConsent: HudOwnerLease? = null
    private var ticker: Job? = null
    private var memoLoad: Job? = null
    private var companionJob: Job? = null
    private var assistantJob: Job? = null
    private var controlsToken: String? = null
    private var pending: ControlsExchange.Result? = null
    private var script = ""
    private var errorCode: String? = null
    private var failed = false
    private var failureShown = false
    private var failurePending = false
    private var switching = false

    private val controls = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val token = controlsToken ?: return@registerForActivityResult
        controlsToken = null
        pending = if (result.resultCode == Activity.RESULT_OK) ControlsExchange.consume(token)
            else { ControlsExchange.cancel(token); null }
        if (foreground) processPending()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppSettings.localized(newBase))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Metadata-only private orphan recovery, never automatic capture or upload.
        ProcessMedia.scope.launch { ProcessMedia.recoverIdle(applicationContext) }
        // No automatic capture, download, connection or external request on creation.
        settings = AppSettings(this)
        // Only the explicitly requested S6 debug profile activates these mappings.
        hardware = HardwareModule.create(this, ProcessResources.microphone,
            if (gestureTrial) GestureConfig(lookUp=true, nod=true, requireCalibration=true,
                nodAction=InputKind.BACK, neutralDegrees=8f, lookUpDegrees=16f, dwellMs=250) else GestureConfig(),
            if (naturalTrial) PinchConfig(enabled=true,naturalInteraction=true,wristInvocation=true)
            else if (gestureTrial) PinchConfig(enabled=true, dwellMs=120,
                leftAction=InputKind.NEXT, rightAction=InputKind.SELECT) else PinchConfig())
        phone = ProcessPhone.acquire(this, phoneOwner)
        bindings = ProductionBindings(hardware = hardware, companion = phone)
        utility = UtilityFeature.create(this, ownership)
        utility.setLocale(Locale.forLanguageTag(settings.language))
        val speech = AssistantModule.createSpeech(this, bindings.microphone)
        assistant = AssistantController(uiScope, speech, RecognizerAudioSource,
            AssistantModule.createTranslation(), AssistantModule.createAssistant(this, credentials))
        composition = LiveComposition(utility, SystemClock::elapsedRealtime, ::present,
            CompanionBoundary(bindings::authenticatedState),
            assistantStarted = { _, _ -> }, assistantCleared = ::clearAssistant,
            assistantSelected = ::assistantSelect,
            assistantInitial = { feature -> HudContent.Message(
                when (feature) {
                    FeatureId.ASSISTANT -> localized("Type a question in Controls", "설정에서 질문을 입력하세요")
                    FeatureId.VOICE, FeatureId.CONVERSATE -> localized("Open controls to approve microphone", "설정에서 마이크 사용을 승인하세요")
                    else -> localized("Translation backend not approved", "번역 백엔드 미승인")
                },
                DataOrigin.DEVICE) },
            ownership = ownership, utilityLeaseChanged = ::collectUtilityPresentation)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (composition.state.mode == HudMode.HIDDEN || !ready) openControls()
                else route(InputKind.BACK)
            }
        })
    }

    private fun collectUtilityPresentation(captured: HudOwnerLease?) {
        utilityPresentationJob?.cancel()
        utilityPresentationJob = captured?.let { lease ->
            // Dispatch (not Main.immediate) so explicit input publication runs first.
            uiScope.launch(Dispatchers.Main) {
                utility.presentation.collect { composition.syncUtility(captured = lease) }
            }
        }
    }

    protected fun localized(en: String, ko: String) = if (settings.language == "ko-KR") ko else en
    protected fun placement(): HudPlacement = settings.placement
    /** Called on Main by A2 at each new foreground epoch, not on the XR worker. */
    protected fun nativeTrackingSink(): NativeTrackingSink? {
        val hw=hardware ?: return null
        val target=hw.nativeTrackingSink(hw.start())
        if(!naturalTrial || target !is NaturalTrackingSink) return target
        return object:FullHandTrackingSink {
            override fun onTrackingStarted(session:NativeTrackingSession)=target.onTrackingStarted(session)
            override fun onTrackingEnded(generation:TrackingGeneration)=target.onTrackingEnded(generation)
            override fun onTrackingFrame(frame:NativeTrackingFrame)=target.onTrackingFrame(frame)
            override fun onTrackingFrameWithJoints(frame:NativeTrackingFrame,left:NativeHandJoints?,right:NativeHandJoints?) {
                fun map(j:NativeHandJoints?)=j?.let { joints ->
                    NativeHandJoint.entries.associate { it.name to joints[it] }
                }.orEmpty()
                target.onTrackingFrameWithJoints(frame,map(left),map(right))
            }
        }
    }
    protected abstract fun activateBackend()
    protected abstract fun drawBackend(state: HudState)
    protected abstract fun applyPlacement(value: HudPlacement)
    protected abstract fun pauseBackend()
    protected abstract fun destroyBackend()
    protected open fun failBackend() = pauseBackend()
    protected open fun requestManaged() { finish() }

    override fun onResume() {
        super.onResume()
        foreground = true
        ready = false
        hardware?.start()
        composition.resume()
        // Run after Android's RESUMED lifecycle dispatch (HudHost is itself an observer).
        handler.post {
            if (!foreground || isFinishing || isDestroyed || switching) return@post
            if (processTransition()) return@post
            if (failed) {
                if (!failureShown) { failureShown = true; openControls(errorCode) }
                return@post
            }
            activateBackend()
        }
    }
    protected fun backendReady() {
        if (!foreground || isFinishing || isDestroyed || switching || failed) return
        ready = true
        applyPlacement(placement())
        drawBackend(composition.state)
        memoLoad?.cancel()
        val captured = composition.lease
        memoLoad = uiScope.launch {
            utility.loadMemo()
            if (foreground && captured === composition.lease) composition.syncUtility(captured = captured)
        }
        companionJob?.cancel()
        // C2 reads the current v2 snapshot at every publication. Never subscribe to v1.
        utility.bindCompanion(bindings.companion)
        companionJob = bindings.companion?.let { transport ->
            uiScope.launch { transport.authenticatedState.collect { composition.companionChanged() } }
        }
        s6ProbeJob?.cancel()
        if (BuildConfig.DEBUG && BuildConfig.S6_PROBE) s6ProbeJob = hardware?.let { hw ->
            uiScope.launch {
                val probe = S6InputProbe()
                while (foreground && ready && !switching) {
                    probe.snapshot(hw, composition.state.mode)
                    delay(2000)
                }
            }
        }
        mediaStatusJob?.cancel()
        mediaStatusJob=uiScope.launch {
            while(foreground && ready && !switching) {
                refreshS6Indicator()
                delay(250)
            }
        }
        s6CalibrationJob?.cancel()
        if (gestureTrial) s6CalibrationJob = hardware?.let { hw ->
            uiScope.launch {
                val neutral = S6NeutralWindow()
                var waiting = false
                while (foreground && ready && !switching) {
                    val s = hw.tracking.value
                    if(naturalTrial) routeWrist(s)
                    if (s.headCalibrated && s.generation != null) {
                        neutral.reset()
                        waiting = false
                        refreshS6Indicator()
                        delay(if (!naturalTrial && composition.state.mode == HudMode.HIDDEN) 500 else 80)
                        continue
                    }
                    if (!waiting) { Log.i("AuraHudS6", "CALIBRATION_WAIT upright-still"); waiting = true }
                    val g = s.generation
                    if (neutral.sample(g, s.headPose, SystemClock.elapsedRealtimeNanos()) &&
                        g != null && hw.calibrateNeutral(g)) {
                        Log.i("AuraHudS6", "CALIBRATION_ARMED")
                        // Once per explicit S6 launch, let the user SEE that the app is ready.
                        // Do not auto-wake after subsequent tracking recovery or idle.
                        if (!naturalTrial && !s6FeedbackShown) {
                            s6FeedbackShown = true
                            if (composition.state.mode == HudMode.HIDDEN && pending == null) {
                                composition.showDashboard()
                                Log.i("AuraHudS6", "READY_FEEDBACK mode=" + composition.state.mode.name)
                            }
                        }
                    }
                    refreshS6Indicator()
                    delay(125)
                }
            }
        }
        hardwareInput?.cancel()
        hardwareInput = hardware?.let { hw ->
            uiScope.launch {
                hw.input.events().collect { event ->
                    if (!foreground || !ready || switching) return@collect
                    val gesture = event.source == InputSource.HEAD_GESTURE || event.source == InputSource.HAND_TRACKING
                    val before = composition.state.mode
                    val s = hw.tracking.value
                    val routed = if (gesture) {
                        if (!gestureTrial) return@collect
                        val now=SystemClock.elapsedRealtimeNanos()
                        val action=if(naturalTrial && event.source==InputSource.HAND_TRACKING) {
                            val routed=s.generation?.let { generation ->
                                naturalRouting.hand(event,s,generation,now,composition.state,composition.lease.owner)
                            }
                            naturalFeedback.recordHand(event,s,routed!=null,now)
                            routed
                        } else {
                            S6GestureNavigation.route(event,before,composition.lease.owner,s.generation!=null,
                                s.headCalibrated && s.headOrientationUsable,s6Indicator.handReady(event,s),now)
                                .also { s6Indicator.record(event,it?.kind,s,now) }
                        }
                        if(action==null) {
                            refreshS6Indicator()
                            return@collect
                        }
                        action
                    } else event
                    if (gesture && before == HudMode.HIDDEN && routed.kind == InputKind.TOGGLE)
                        s6FeedbackShown = true
                    composition.input(routed)
                    if (gesture) refreshS6Indicator()
                    if (BuildConfig.DEBUG && BuildConfig.S6_PROBE)
                        Log.i("AuraHudS6", "INPUT source=" + event.source.name + " kind=" + event.kind.name +
                            " routed=" + routed.kind.name + " before=" + before.name +
                            " after=" + composition.state.mode.name)
                }
            }
        }
        processPending()
    }
    protected fun rendererHide() { if (::composition.isInitialized) composition.hide() }
    protected fun rendererFailure(code: String) {
        if (failurePending || failed) return
        failurePending = true
        handler.post {
            failurePending = false
            if (isDestroyed || isFinishing) return@post
            errorCode = code
            failed = true
            ready = false
            mediaStatusJob?.cancel(); mediaStatusJob=null
            s6CalibrationJob?.cancel(); s6CalibrationJob = null
            s6ProbeJob?.cancel(); s6ProbeJob = null
            hardwareInput?.cancel(); hardwareInput = null
            hardware?.stop()
            composition.failure()
            failBackend()
            clearAssistant()
            pending = null
            failureShown = false
            if (foreground && !switching) { failureShown = true; openControls(code) }
        }
    }
    protected fun trackingLost() {
        if (::composition.isInitialized && composition.state.mode != HudMode.HIDDEN) composition.hide()
    }

    private fun routeWrist(s:TrackingSnapshot) {
        val g=s.generation ?: return
        val now=SystemClock.elapsedRealtimeNanos()
        val target=naturalRouting.wrist(s,g,now) ?: return
        val allowed=foreground && ready && !switching && composition.lease.owner!=HudOwner.ASSISTANT
        naturalFeedback.recordWrist(s,allowed,now)
        if(allowed) when(target) {
            WristHudTarget.DASHBOARD -> composition.showDashboard()
            WristHudTarget.QUICK_MENU -> composition.showQuickMenu()
        }
    }
    private fun activityStatus():HudActivityStatus {
        val m=ProcessMedia.state.value
        val ai=realtime?.state?.value
        val actualSpeaker=ProcessMedia.engine(this).speaker.state.value
        val rec=when {
            m?.recordingActive==true -> HudRecordingState.RECORDING
            ProcessMedia.recordingRequested() && m?.phase==MediaPhase.STOPPING -> HudRecordingState.STOPPING
            ProcessMedia.recordingRequested() -> HudRecordingState.STARTING
            m?.phase==MediaPhase.FAILED && ProcessMedia.lastWasRecording && m.completedFile!=null -> HudRecordingState.SALVAGED
            m?.phase==MediaPhase.FAILED && ProcessMedia.lastWasRecording -> HudRecordingState.ERROR
            else -> HudRecordingState.STOPPED
        }
        val mic=when {
            m?.microphoneActive==true -> HudMicState.ACTIVE
            m?.microphoneIssue!=null -> HudMicState.ERROR
            ProcessResources.microphone.owner!=null -> HudMicState.UNKNOWN
            else -> HudMicState.OFF
        }
        val tx=when {
            ai?.phase==RealtimeStatus.Phase.FAILED -> HudTransferState.ERROR
            realtime?.live()!=true -> HudTransferState.OFF
            ai?.lastMediaAcceptedNanos?.let { SystemClock.elapsedRealtimeNanos()-it in 0..750_000_000L }==true &&
                ai.phase !in setOf(RealtimeStatus.Phase.STOPPED,RealtimeStatus.Phase.FAILED) -> HudTransferState.SENDING
            else -> HudTransferState.OFF
        }
        val aiState=when(ai?.phase) {
            RealtimeStatus.Phase.FAILED -> HudAiState.ERROR
            RealtimeStatus.Phase.CONNECTING,RealtimeStatus.Phase.THINKING -> HudAiState.PROCESSING
            RealtimeStatus.Phase.LISTENING -> if(m?.microphoneActive==true) HudAiState.LISTENING else HudAiState.UNKNOWN
            RealtimeStatus.Phase.SPEAKING -> if(actualSpeaker.playing) HudAiState.SPEAKING else HudAiState.PROCESSING
            else -> HudAiState.IDLE
        }
        val net=when {
            ai?.phase==RealtimeStatus.Phase.FAILED && ai.issue==RealtimeIssue.NETWORK -> HudNetworkState.ERROR
            ai?.phase in setOf(RealtimeStatus.Phase.LISTENING,RealtimeStatus.Phase.THINKING,RealtimeStatus.Phase.SPEAKING) -> HudNetworkState.ONLINE
            phone?.hasValidatedInternet()==true -> HudNetworkState.ONLINE
            else -> HudNetworkState.UNKNOWN
        }
        return HudActivityStatus(rec,tx,mic,aiState,net)
    }
    private fun feedbackFor(state:HudState):HudGestureFeedback? {
        if(!foreground || !ready || switching || state.mode==HudMode.HIDDEN) return null
        val s=hardware?.tracking?.value
        val now=SystemClock.elapsedRealtimeNanos()
        val f=if(naturalTrial && s!=null) {
            val n=naturalFeedback.current(s,now,Locale.forLanguageTag(settings.language))
            HudGestureFeedback(n.label,n.detail,HudFeedbackTone.valueOf(n.tone.name))
        } else if(gestureTrial && s!=null) s6Indicator.current(s,now,settings.language=="ko-KR")
        else HudGestureFeedback()
        return f.copy(activity=activityStatus())
    }

    private fun refreshS6Indicator() {
        if (!foreground || !ready || switching || composition.state.mode == HudMode.HIDDEN) return
        val next=feedbackFor(composition.state)
        if(next != s6GestureFeedback) {
            s6GestureFeedback=next
            // Revalidate utility notification generation/revision at presentation.
            // Feedback itself never acts as input, changes ownership, or extends idle.
            composition.redrawForFeedback()
        }
    }

    private fun present(state: HudState) {
        s6GestureFeedback=feedbackFor(state)
        if (state.mode == HudMode.HIDDEN) { s6Indicator.reset(); naturalFeedback.reset() }
        if (ready) drawBackend(state)
        if (!foreground || !ready || state.mode == HudMode.HIDDEN) {
            ticker?.cancel()
            ticker = null
        } else if (ticker?.isActive != true) {
            ticker = uiScope.launch(start = CoroutineStart.LAZY) {
                while (foreground && ready && composition.state.mode != HudMode.HIDDEN) {
                    delay(composition.nextTickMillis)
                    composition.tick()
                }
            }
            ticker?.start()
        }
    }

    private fun route(kind: InputKind) {
        if (!foreground || !ready || switching) return
        composition.input(InputEvent(InputSource.KEYBOARD, kind, SystemClock.elapsedRealtimeNanos()))
    }
    // B owns device/source matching. No mapping is installed by default.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (foreground && ready && !switching && hardware?.onMotionEvent(event) == true) return true
        return super.dispatchTouchEvent(event)
    }
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (foreground && ready && !switching && hardware?.onMotionEvent(event) == true) return true
        return super.dispatchGenericMotionEvent(event)
    }
    // Deliberate Android keyboard/DPAD fallback only. Never infer Aura touchpad or pinch mappings.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BuildConfig.DEBUG && BuildConfig.S6_PROBE && foreground && ready) S6InputProbe.navigationKey(event)
        // Explicit approval is a separate physical key, never SELECT/Enter.
        if(event.keyCode==KeyEvent.KEYCODE_F2) {
            toolApproval?.let { ticket ->
                val eligible=approvalEligible(ticket)
                if(ticket.input.accept(event,SystemClock.uptimeMillis(),eligible))
                    ticket.accepted.complete(true)
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_F1) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openControls()
            return true
        }
        val kind = when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE -> InputKind.TOGGLE
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> InputKind.SELECT
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> InputKind.NEXT
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> InputKind.PREVIOUS
            KeyEvent.KEYCODE_ESCAPE -> InputKind.BACK
            else -> null
        } ?: return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (kind == InputKind.BACK && composition.state.mode == HudMode.HIDDEN) openControls()
            else route(kind)
        }
        return true
    }

    protected fun openControls(error: String? = null) {
        if (!foreground || controlsToken != null || isFinishing || switching) return
        composition.hide()
        clearAssistant()
        val request = ControlsExchange.begin(script, managed, error ?: errorCode, phone)
        controlsToken = request.token
        try {
            controls.launch(Intent(this, ControlsActivity::class.java).putExtra("controlToken", request.token))
        } catch (_: RuntimeException) {
            ControlsExchange.cancel(request.token); controlsToken = null
            finish() // system remains accessible even if Home Space controls could not open
        }
    }

    private fun processTransition(): Boolean {
        val action = pending?.action ?: return false
        if (action == ControlsExchange.Action.EXIT) {
            pending = null; finish(); return true
        }
        if (action == ControlsExchange.Action.RETRY && !managed) {
            pending = null
            failed = false; failureShown = false; errorCode = null
            ready = false
            destroyBackend()
            if (foreground) activateBackend()
            return true
        }
        if (action == ControlsExchange.Action.MANAGED && !managed) {
            pending = null
            switching = true
            ready = false
            composition.pause()
            requestManaged()
            return true
        }
        return false
    }
    protected fun switchFailed() {
        switching = false
        failed = false
        rendererFailure("XR_OWNER_BUSY")
    }

    private fun processPending() {
        if (!foreground || switching || isFinishing) return
        if (processTransition()) return
        if (!ready) return
        val value = pending ?: return
        pending = null // one use, never replay after recreation or resume
        utility.setLocale(Locale.forLanguageTag(settings.language))
        value.script?.let {
            if (utility.setTeleprompter(it, DataOrigin.DEVICE)) script = it
        }
        when (value.action) {
            ControlsExchange.Action.DASHBOARD -> composition.showDashboard()
            ControlsExchange.Action.FEATURE -> value.feature?.let(composition::openFeature)
            ControlsExchange.Action.QUESTION -> sendApprovedQuestion(value)
            ControlsExchange.Action.START_REALTIME -> value.gateway?.let(::startApprovedRealtime)
            ControlsExchange.Action.START_SPEECH -> value.feature?.let(::startApprovedSpeech)
            ControlsExchange.Action.IMPORT -> importApproved(value)
            ControlsExchange.Action.HIDE -> composition.hide()
            else -> Unit
        }
    }

    private fun startApprovedRealtime(approval:GatewayApproval) {
        val feature=when(approval.mode) {
            RealtimeMode.ASSISTANT -> FeatureId.ASSISTANT
            RealtimeMode.SUMMARY -> FeatureId.CONVERSATE
            else -> FeatureId.TRANSLATION
        }
        composition.openRealtime(feature)
        val captured=composition.lease
        fun error(code:String) {
            composition.publishAssistant(captured,HudContent.Message(code,DataOrigin.DEVICE))
        }
        if(!foreground || !ready || !approval.validInput() ||
            SystemClock.elapsedRealtime()>approval.expiresAt) { error("APPROVAL_EXPIRED"); return }
        if(M3RealtimeSession.busy() || assistant.busy) { error("PREVIOUS_SESSION_FINISHING"); return }
        if(approval.relayGeneration!=null &&
            phone?.authenticatedState?.value?.generation!==approval.relayGeneration) {
            error("PHONE_GENERATION_CHANGED"); return
        }
        val pair=ProcessMedia.startExternal(this,approval.source==VisualSource.REAL_CAMERA)
            ?: run { error(ProcessMedia.issue.value ?: "MEDIA_BUSY"); return }
        val session=M3RealtimeSession.launch(this,pair.first,pair.second,approval,phone,
            HudToolDispatcher { req -> dispatchRealtimeTool(captured,req) })
        if(session==null) { ProcessMedia.revoke(pair.first,pair.second); error("AI_START_DENIED"); return }
        realtime=session
        assistantJob?.cancel()
        assistantJob=uiScope.launch {
            session.state.collect { status ->
                if(realtime===session && toolApproval==null)
                    publishRealtimeStatus(captured,status)
            }
        }
    }
    private fun publishRealtimeStatus(captured:HudOwnerLease,status:RealtimeStatus) {
        val text=when {
            status.issue!=null -> "AI: "+status.issue?.name
            status.caption.isNotBlank() -> status.caption.take(1000)
            else -> "AI: "+status.phase.name+
                if(status.phase==RealtimeStatus.Phase.SPEAKING) "\nEnter: interrupt" else ""
        }
        composition.publishAssistant(captured,
            if(status.caption.isNotBlank() && status.issue==null)
                HudContent.Assistant(AssistantResponse(text,DataOrigin.REMOTE_SERVICE))
            else HudContent.Message(text,DataOrigin.DEVICE))
    }
    /** All tool requests remain subject to the exact current assistant lease.
     * User-confirmed local UI only; no arbitrary shell, intent, or permission action. */
    private fun toolCurrent(captured:HudOwnerLease,req:HudToolRequest)=
        foreground && ready && !switching && captured===composition.lease &&
            captured.owner==HudOwner.ASSISTANT && realtime?.live()==true && req.isCurrent()

    // Fail closed while speech is pending, initializing, or not confirmed
    // released. RI must dispatch sensitive tools only after playback drains;
    // an interrupt also invalidates its call, so RM never interrupts then approves.
    private fun approvalAudioQuiet(session:M3RealtimeSession):Boolean {
        val phase=session.approvalPhase()
        val speaker=ProcessMedia.engine(this).speaker.state.value
        return phase in setOf(RealtimeStatus.Phase.LISTENING,RealtimeStatus.Phase.THINKING) &&
            !speaker.playing && speaker.releaseConfirmed && (speaker.generation==null || speaker.end!=null)
    }
    private fun approvalContext(ticket:ToolApproval):Boolean =
        toolApproval===ticket && realtime===ticket.session && SystemClock.uptimeMillis()<=ticket.expiresAt &&
            toolCurrent(ticket.lease,ticket.request) && approvalAudioQuiet(ticket.session)
    private fun approvalEligible(ticket:ToolApproval):Boolean {
        if(!approvalContext(ticket)) { ticket.presentation.cancel(); return false }
        return ticket.presentation.valid(presentedApproval(ticket.identity))
    }
    /** The exact submitted preview remains live through the protected operation.
     * Never authorize a cached receipt after a focus/visibility gap. */
    private suspend fun withRealtimeToolApproval(captured:HudOwnerLease,req:HudToolRequest,
        message:String, operation:suspend (() -> Boolean)->ToolOutcome):ToolOutcome {
        fun denied()=ToolOutcome("Denied by user policy",false)
        val session=realtime ?: return denied()
        if(managed || !toolCurrent(captured,req) || toolApproval!=null) return denied()
        if(!approvalAudioQuiet(session)) return ToolOutcome("Denied: audio release not confirmed",false)
        val preview="F2: approve / Enter: cancel\n"+message
        val ticket=ToolApproval(captured,req,session,preview,CompletableDeferred())
        toolApproval=ticket
        try {
            if(!composition.publishAssistant(captured,HudContent.Message(ticket.preview,DataOrigin.DEVICE)) ||
                toolApproval!==ticket) return denied()
            val approved=withTimeoutOrNull(7000) {
                // Arming starts at the first fresh fully laid-out focused XR submission.
                while(approvalContext(ticket) && !ticket.accepted.isCompleted) {
                    val receipt=presentedApproval(ticket.identity)
                    if(receipt!=null && ticket.presentation.arm(receipt)) {
                        ticket.input.presented(SystemClock.uptimeMillis())
                        break
                    }
                    delay(25)
                }
                while(!ticket.accepted.isCompleted && approvalEligible(ticket)) delay(25)
                ticket.accepted.isCompleted && ticket.accepted.await() && approvalEligible(ticket)
            }==true
            if(!approved || !approvalEligible(ticket)) return denied()
            return operation { approvalEligible(ticket) }
        } finally {
            ticket.presentation.cancel()
            ticket.input.cancel()
            if(toolApproval===ticket) {
                toolApproval=null
                if(captured===composition.lease && foreground)
                    realtime?.state?.value?.let { publishRealtimeStatus(captured,it) }
            }
        }
    }
    private fun exactShort(text:String):Boolean=text.isNotBlank() && text.length<=48 &&
        text.none { it.isISOControl() || Character.isSurrogate(it) ||
            Character.getType(it)==Character.FORMAT.toInt() }
    private suspend fun dispatchRealtimeTool(captured:HudOwnerLease,req:HudToolRequest):ToolOutcome {
        fun ok(text:String)=ToolOutcome(text,true)
        fun denied()=ToolOutcome("Denied by user policy",false)
        if(!toolCurrent(captured,req)) return denied()
        return when(req.tool) {
            HudTool.TIME -> ok(java.time.Instant.ofEpochMilli(utility.dashboard().timestampEpochMillis)
                .atZone(java.time.ZoneId.systemDefault()).toString())
            HudTool.BATTERY -> ok(utility.dashboard().batteryPercent?.let { "Puck battery: $it%" }
                ?: "Battery unavailable")
            HudTool.MEMO_READ -> {
                val whole=utility.memoForEdit() ?: return ok("Memo unavailable")
                val excerpt=whole.take(48)
                if(!exactShort(excerpt)) return ok("Memo requires local review")
                withRealtimeToolApproval(captured,req,"Send memo excerpt?\n"+excerpt) { authorized ->
                    if(utility.memoForEdit()==whole && authorized()) ok(excerpt) else denied()
                }
            }
            HudTool.NOTIFICATIONS -> {
                val peer=phone ?: return ok("Phone unavailable")
                val observed=peer.authenticatedState.value
                val items=observed.notifications ?: return ok("Notification snapshot unavailable")
                val latest=items.filter { it.origin==DataOrigin.COMPANION }.maxByOrNull { it.postedAtEpochMillis }
                    ?: return ok("No shared notifications")
                val excerpt=(latest.appLabel+": "+latest.title).take(48)
                if(!exactShort(excerpt)) return ok("Notification requires local review")
                withRealtimeToolApproval(captured,req,"Send alert excerpt?\n"+excerpt) { authorized ->
                    if(peer.authenticatedState.value.accepts(observed) && authorized()) ok(excerpt) else denied()
                }
            }
            HudTool.MEMO_WRITE -> {
                val text=req.argument ?: return denied()
                if(!exactShort(text)) return ok("Use local memo editor for longer text")
                withRealtimeToolApproval(captured,req,"Replace memo?\n"+text) { authorized ->
                    if(utility.saveMemo(text,authorized)) ok("Memo saved locally") else denied()
                }
            }
            HudTool.TELEPROMPTER -> {
                if(req.argument!="show") return ok("Teleprompter navigation requires its local HUD owner")
                withRealtimeToolApproval(captured,req,"Leave AI and show teleprompter?") { authorized ->
                    if(authorized()) composition.openFeature(FeatureId.TELEPROMPTER)
                    denied() // changing owner ends this AI lease
                }
            }
            HudTool.RECORD_START -> ok("Use local recording controls, then approve AI. Capture tracks cannot be added mid-run.")
            HudTool.RECORD_STOP -> {
                val session=realtime ?: return denied()
                if(!session.recordingInThisSession()) return ok("No shared recording")
                withRealtimeToolApproval(captured,req,"Stop local recording and AI?") { authorized ->
                    if(realtime===session && authorized()) session.stopRecording()
                    denied() // stopping invalidates the grant
                }
            }
        }
    }

    private fun startApprovedSpeech(feature: FeatureId) {
        if (feature != FeatureId.VOICE && feature != FeatureId.CONVERSATE) return
        composition.openFeature(feature)
        val captured = composition.lease
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            composition.publishAssistant(captured, HudContent.Message("PERMISSION_REQUIRED", DataOrigin.DEVICE))
            return
        }
        if (assistant.busy) {
            composition.publishAssistant(captured, HudContent.Message("Previous capture finishing", DataOrigin.DEVICE))
            return
        }
        speechConsent = captured
        assistant.start(if (feature == FeatureId.VOICE) AssistantMode.VOICE else AssistantMode.CONVERSATE,
            settings.recognitionLanguage, micConsent = true)
        observeAssistant(captured)
    }

    private fun assistantSelect(captured: HudOwnerLease) {
        toolApproval?.let { pending ->
            // Enter/SELECT always means decline/interrupt during a preview.
            // Replayed or ambiguous input cannot release any private data.
            pending.presentation.cancel()
            pending.input.cancel()
            pending.accepted.complete(false)
            if(pending.lease===captured && realtime===pending.session) pending.session.interrupt()
            return
        }
        realtime?.let { session ->
            if(!session.summary()) session.interrupt()
            return
        }
        val feature = captured.feature
        if (captured !== speechConsent ||
            (feature != FeatureId.VOICE && feature != FeatureId.CONVERSATE) ||
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            openControls()
            return
        }
        // Deliberate SELECT only, never continuous background recording.
        if (assistant.busy) assistant.stop()
        else assistant.start(if (feature == FeatureId.VOICE) AssistantMode.VOICE else AssistantMode.CONVERSATE,
            settings.recognitionLanguage, micConsent = true)
    }

    private fun observeAssistant(captured: HudOwnerLease) {
        assistantJob?.cancel()
        assistantJob = uiScope.launch {
            assistant.state.collect { result ->
                val action = result.hudAction(settings.language)
                if (action is HudAction.ShowContent) composition.publishAssistant(captured, action.content)
            }
        }
    }

    private fun importApproved(value: ControlsExchange.Result) {
        val original = value.imported ?: return
        val transport = phone ?: return
        if (!transport.authenticatedState.value.accepts(original)) return
        val delivery = CompanionDelivery(original.generation, original.value.text)
        val captured = composition.lease
        when (original.value.kind) {
            CompanionTextKind.MEMO -> uiScope.launch {
                if (utility.importMemo(delivery, approved = true) &&
                    foreground && composition.lease === captured) composition.openFeature(FeatureId.MEMO)
            }
            CompanionTextKind.TELEPROMPTER -> {
                if (utility.importTeleprompter(delivery, approved = true)) {
                    script = original.value.text
                    composition.openFeature(FeatureId.TELEPROMPTER)
                }
            }
        }
    }

    private fun sendApprovedQuestion(value: ControlsExchange.Result) {
        val question = value.question ?: return
        val model = value.model ?: return
        val key = value.key ?: return
        composition.openFeature(FeatureId.ASSISTANT)
        val captured = composition.lease
        if (!credentials.configure(model, key, userApproved = true)) {
            composition.publishAssistant(captured, HudContent.Message("API_KEY_REQUIRED", DataOrigin.DEVICE))
            return
        }
        // Only reached from a one-use, explicitly approved preview in ControlsActivity.
        if (assistant.busy) {
            credentials.clear()
            composition.publishAssistant(captured, HudContent.Message("Previous request finishing", DataOrigin.DEVICE))
            return
        }
        assistant.sendTypedQuestion(question, settings.recognitionLanguage, userApprovedExternalText = true)
        observeAssistant(captured)
    }
    private fun clearAssistant() {
        toolApproval?.let { it.presentation.cancel(); it.input.cancel(); it.accepted.complete(false) }; toolApproval=null
        realtime?.stop(); realtime=null
        speechConsent = null
        assistantJob?.cancel()
        assistantJob = null
        if (::assistant.isInitialized) assistant.clear()
        credentials.clear()
    }
    override fun onPause() {
        foreground = false
        s6Indicator.reset(); naturalFeedback.reset(); s6GestureFeedback = null
        mediaStatusJob?.cancel(); mediaStatusJob=null
        switching = false // cancel an interrupted preflight; resume may reacquire normally
        pending = null
        composition.pause()
        clearAssistant()
        memoLoad?.cancel(); memoLoad = null
        companionJob?.cancel(); companionJob = null
        utilityPresentationJob?.cancel(); utilityPresentationJob = null
        ticker?.cancel(); ticker = null
        s6CalibrationJob?.cancel(); s6CalibrationJob = null
        s6ProbeJob?.cancel(); s6ProbeJob = null
        hardwareInput?.cancel(); hardwareInput = null
        hardware?.stop()
        pauseBackend()
        ready = false
        super.onPause()
    }
    override fun onStop() {
        if (!foreground && controlsToken == null) pending = null
        super.onStop()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::composition.isInitialized) composition.pause()
        clearAssistant()
        ControlsExchange.cancel(controlsToken)
        pending = null
        destroyBackend()
        hardware?.close(); hardware = null
        ProcessPhone.release(phoneOwner); phone = null
        uiScope.cancel()
        super.onDestroy()
    }
}
