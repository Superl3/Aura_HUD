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
import io.github.superl3.aurahud.hardware.HardwareModule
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
    private val gestureTrial get() = BuildConfig.DEBUG && BuildConfig.S6_GESTURES && !managed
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
        // No automatic capture, download, connection or external request on creation.
        settings = AppSettings(this)
        // Only the explicitly requested S6 debug profile activates these mappings.
        hardware = HardwareModule.create(this, ProcessResources.microphone,
            if (gestureTrial) GestureConfig(lookUp=true, nod=true, requireCalibration=true,
                nodAction=InputKind.BACK, neutralDegrees=8f, lookUpDegrees=16f, dwellMs=250) else GestureConfig(),
            if (gestureTrial) PinchConfig(enabled=true, dwellMs=120,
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
    protected fun nativeTrackingSink(): NativeTrackingSink? =
        hardware?.let { it.nativeTrackingSink(it.start()) }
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
        s6CalibrationJob?.cancel()
        if (gestureTrial) s6CalibrationJob = hardware?.let { hw ->
            uiScope.launch {
                val neutral = S6NeutralWindow()
                var waiting = false
                while (foreground && ready && !switching) {
                    val s = hw.tracking.value
                    if (s.headCalibrated && s.generation != null) {
                        neutral.reset()
                        waiting = false
                        refreshS6Indicator()
                        delay(if (composition.state.mode == HudMode.HIDDEN) 500 else 80)
                        continue
                    }
                    if (!waiting) { Log.i("AuraHudS6", "CALIBRATION_WAIT upright-still"); waiting = true }
                    val g = s.generation
                    if (neutral.sample(g, s.headPose, SystemClock.elapsedRealtimeNanos()) &&
                        g != null && hw.calibrateNeutral(g)) {
                        Log.i("AuraHudS6", "CALIBRATION_ARMED")
                        // Once per explicit S6 launch, let the user SEE that the app is ready.
                        // Do not auto-wake after subsequent tracking recovery or idle.
                        if (!s6FeedbackShown) {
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
                        val action=S6GestureNavigation.route(event, before, composition.lease.owner,
                            s.generation != null, s.headCalibrated && s.headOrientationUsable,
                            s6Indicator.handReady(event,s), now)
                        s6Indicator.record(event,action?.kind,s,now)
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

    private fun feedbackFor(state: HudState): HudGestureFeedback? =
        if (gestureTrial && foreground && ready && !switching && state.mode != HudMode.HIDDEN)
            hardware?.let { s6Indicator.current(it.tracking.value,
                SystemClock.elapsedRealtimeNanos(), settings.language == "ko-KR") }
        else null

    private fun refreshS6Indicator() {
        if (!gestureTrial || !foreground || !ready || switching || composition.state.mode == HudMode.HIDDEN) return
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
        if (state.mode == HudMode.HIDDEN) s6Indicator.reset()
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
            ControlsExchange.Action.START_SPEECH -> value.feature?.let(::startApprovedSpeech)
            ControlsExchange.Action.IMPORT -> importApproved(value)
            ControlsExchange.Action.HIDE -> composition.hide()
            else -> Unit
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
        speechConsent = null
        assistantJob?.cancel()
        assistantJob = null
        if (::assistant.isInitialized) assistant.clear()
        credentials.clear()
    }
    override fun onPause() {
        foreground = false
        s6Indicator.reset(); s6GestureFeedback = null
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
