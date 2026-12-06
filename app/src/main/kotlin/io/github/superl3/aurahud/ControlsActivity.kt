package io.github.superl3.aurahud

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.View
import android.view.inputmethod.EditorInfo
import io.github.superl3.aurahud.utility.UtilityText
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.assistant.AssistantModule
import io.github.superl3.aurahud.transport.CompanionText
import io.github.superl3.aurahud.transport.CompanionTextKind
import kotlinx.coroutines.flow.collect
import io.github.superl3.aurahud.renderer.HudPlacement
import io.github.superl3.aurahud.renderer.HudPosition
import io.github.superl3.aurahud.utility.UtilityFeature
import kotlinx.coroutines.*

/** Explicit ordinary Android Home Space controls. No XR Session, camera or microphone.
 * The preview and credentials are ephemeral and excluded from saved view state and screenshots. */
class ControlsActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var request: ControlsExchange.Request
    private lateinit var prefs: AppSettings
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var keyInput: EditText
    private lateinit var questionInput: EditText
    private var completed = false
    private var mediaPanel: M3ControlsPanel? = null
    private var exportFile: File? = null
    private val exportDocument=registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val file=exportFile
        exportFile=null
        if(uri!=null && file!=null && file.isFile) scope.launch {
            status.text=try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri,"w")?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    } ?: error("EXPORT_DESTINATION_UNAVAILABLE")
                }
                "Export completed"
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { "Export failed / destination may be incomplete" }
        }
    }
    private var preview: AlertDialog? = null
    private var incomingPreview: AlertDialog? = null
    private var pendingImport: CompanionDelivery<CompanionText>? = null
    private var pendingSpeech: FeatureId? = null
    private var phoneJobs: Job? = null
    private var phoneAction: Job? = null
    private var modelAction: Job? = null
    private lateinit var phoneStatus: TextView
    private lateinit var offerText: TextView
    private lateinit var importStatus: TextView
    private val headPermission = "android.permission.HEAD_TRACKING"
    private fun t(en: String, ko: String) = if (prefs.language == "ko-KR") ko else en

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val token = intent.getStringExtra("controlToken")
        val found = ControlsExchange.lookup(token)
        if (savedInstanceState != null || found == null) {
            ControlsExchange.cancel(token); finish(); return
        }
        request = found
        prefs = AppSettings(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
        val host = root
        val scroll = ScrollView(this).apply { addView(host) }
        setContentView(scroll)
        title("AuraHUD")
        status = label(if (request.error != null) t("HUD needs attention", "HUD 상태를 확인하세요") else "")
        val pages = ProductSections(this, host, scroll, t("Back to menu", "메뉴로 돌아가기"))
        val hudPage = pages.section("HUD", android.R.drawable.ic_menu_view)
        val recordPage = pages.section(t("Recording", "녹화"), android.R.drawable.ic_menu_camera)
        val aiPage = pages.section(t("AI and voice", "AI · 음성"), android.R.drawable.ic_btn_speak_now)
        val textPage = pages.section(t("Memo and script", "메모 · 대본"), android.R.drawable.ic_menu_edit)
        val phonePage = pages.section(t("Phone", "스마트폰"), android.R.drawable.ic_menu_share)
        val devicePage = pages.section(t("Settings", "설정"), android.R.drawable.ic_menu_preferences)
        val diagnosticsPage = pages.section(t("Diagnostics", "개발자 진단"), android.R.drawable.ic_menu_info_details, advanced = true)
        root = diagnosticsPage
        request.error?.let { label(it) }
        label(t("Keyboard: Space toggle · Enter select · arrows navigate · Back/ESC back · F1/Menu controls",
            "키보드: Space 표시/숨김 · Enter 선택 · 방향키 이동 · Back/ESC 뒤로 · F1/Menu 설정"))
        root = hudPage
        button(t("Show dashboard", "대시보드 표시")) { complete(ControlsExchange.Result(ControlsExchange.Action.DASHBOARD)) }
        button(t("Open memo", "메모 표시")) { feature(FeatureId.MEMO) }
        button(t("Open teleprompter", "텔레프롬프터 표시")) { feature(FeatureId.TELEPROMPTER) }
        button(t("Return hidden", "숨김 상태로 돌아가기")) { complete(ControlsExchange.Result(ControlsExchange.Action.HIDE)) }
        root = devicePage
        title(t("HUD preferences", "HUD 환경"))
        choices(t("Position", "위치"), listOf("TOP", "CENTER", "BOTTOM"), prefs.placement.position.ordinal) {
            prefs.placement = prefs.placement.copy(position = HudPosition.entries[it])
        }
        label(t("Scale (0.65–1.25)", "크기 (0.65–1.25)"))
        root.addView(SeekBar(this).apply {
            max = 60
            progress = ((prefs.placement.scale - .65f) * 100).toInt().coerceIn(0,60)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) prefs.placement = HudPlacement(prefs.placement.position, .65f + value / 100f)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        })
        choices(t("HUD language (restart launcher for renderer language)", "HUD 언어 (렌더러 언어는 재실행 후 적용)"),
            AppSettings.languages, AppSettings.languages.indexOf(prefs.language)) { prefs.language = AppSettings.languages[it] }
        choices(t("Recognition / answer language", "인식/응답 언어"), AppSettings.languages,
            AppSettings.languages.indexOf(prefs.recognitionLanguage)) { prefs.recognitionLanguage = AppSettings.languages[it] }
        choices(t("Translation target (backend not enabled)", "번역 대상 언어 (백엔드 미활성)"), AppSettings.languages,
            AppSettings.languages.indexOf(prefs.translationLanguage)) { prefs.translationLanguage = AppSettings.languages[it] }

        root = diagnosticsPage
        title(t("Input and permissions", "입력 및 권한"))
        if (BuildConfig.DEBUG && BuildConfig.S6_GESTURES && !request.managed) {
            label(t("S6 trial: look straight and hold still. Ready dashboard appears once. Right pinch: wake/select. Left pinch: next. Look up: toggle. Nod down and return: back.",
                "S6 시험: 정면 자세 유지. 준비되면 HUD 한 번 표시. 오른손 핀치: 표시/선택. 왼손: 다음. 고개 들기: HUD. 고개 숙였다 들기: 뒤로."))
        } else label(t("Native tracking is connected; physical gestures remain disabled outside the S6 trial.",
            "Native 추적 연결됨. S6 시험 이외에는 제스처 비활성화."))
        root = devicePage
        button(t("Grant head tracking", "머리 추적 권한 부여")) {
            if (checkSelfPermission(headPermission) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(headPermission), 20)
            else status.text = t("Head tracking permission granted", "머리 추적 권한 허용")
        }
        button(t("Grant hand tracking", "손 추적 권한 부여")) {
            val hand = "android.permission.HAND_TRACKING"
            if (checkSelfPermission(hand) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(hand), 22)
            else status.text = t("Hand tracking permission granted", "손 추적 권한 허용")
        }
        mediaPanel=M3ControlsPanel(this,recordPage,aiPage,devicePage,diagnosticsPage,request,scope,status,::complete) { file ->
            if(exportFile==null) {
                exportFile=file
                try { exportDocument.launch(file.name) }
                catch(_:RuntimeException) { exportFile=null; status.text="Document picker unavailable" }
            }
        }
        root = textPage
        title(t("Local text", "로컬 텍스트"))
        val editor = UtilityFeature.create(this)
        val memo = edit(t("Memo", "메모"), UtilityText.MAX_TEXT_LENGTH, multiline = true).apply { isEnabled = false }
        val save = button(t("Save memo locally", "메모 로컬 저장")) {
            val text = memo.text.toString()
            scope.launch {
                status.text = if (editor.saveMemo(text)) t("Saved locally", "로컬 저장 완료")
                    else t("Memo save failed", "메모 저장 실패")
            }
        }.apply { isEnabled = false }
        scope.launch {
            val ok = editor.loadMemo()
            if (ok) memo.setText(editor.memoForEdit().orEmpty())
            memo.isEnabled = ok; save.isEnabled = ok
            if (!ok) status.text = t("Memo unavailable", "메모 불러오기 실패")
        }
        val script = edit(t("Teleprompter text", "텔레프롬프터 대본"), UtilityText.MAX_TEXT_LENGTH, multiline = true)
        script.setText(request.script)
        button(t("Apply script and show HUD", "대본 적용 및 HUD 표시")) {
            complete(ControlsExchange.Result(ControlsExchange.Action.FEATURE, FeatureId.TELEPROMPTER,
                script = script.text.toString()))
        }

        root = aiPage
        title(t("Voice and assistant", "음성 및 어시스턴트"))
        label(t("One on-device utterance per explicit start. Conversate requires consent from people being recorded. No automatic online fallback.",
            "명시적으로 시작한 발화만 기기 내 인식. 대화 상대의 동의 필요. 자동 온라인 전환 없음."))
        button(t("Approve mic and start voice", "마이크 승인 후 음성 시작")) { startSpeech(FeatureId.VOICE) }
        button(t("Approve mic and start conversation", "마이크 승인 후 대화 시작")) { startSpeech(FeatureId.CONVERSATE) }
        button(t("Prepare speech language model", "음성 언어 모델 준비")) {
            preview?.dismiss()
            preview = AlertDialog.Builder(this).setTitle(t("Download speech model?", "음성 모델 다운로드?"))
                .setMessage(t("May require network access. No speech is recorded.", "네트워크가 필요할 수 있습니다. 음성은 녹음하지 않습니다."))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    if (modelAction?.isActive != true) modelAction = scope.launch {
                        val provider = AssistantModule.createSpeech(this@ControlsActivity, ProcessResources.microphone)
                        status.text = when (provider.prepareLanguage(prefs.recognitionLanguage, userApproved = true)) {
                            is ProviderResult.Success -> t("Model prepared", "모델 준비 완료")
                            else -> t("Model not ready; see device recognition settings", "모델 준비 실패 또는 대기 중")
                        }
                    }
                }.show()
        }
        root = diagnosticsPage
        label(t("Translation is compile-tested separately; not enabled in the default build.", "번역은 별도 컴파일 검증됨. 기본 빌드에서 미승인."))
        root = aiPage
        label(t("Gemini sends approved text to Google's API. The key and model are kept only for this request, never saved.",
            "Gemini는 승인된 문장을 Google API로 전송합니다. 키와 모델은 이번 요청에만 사용하며 저장하지 않습니다."))
        val model = edit(t("Gemini model ID (user supplied)", "Gemini 모델 ID (직접 입력)"), 100)
        keyInput = edit(t("API key (not stored)", "API 키 (저장 안 함)"), 512).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        questionInput = edit(t("Type question", "질문 입력"), 6000, multiline = true)
        button(t("Preview external send", "외부 전송 내용 확인")) {
            val q = questionInput.text.toString()
            val m = model.text.toString()
            val k = keyInput.text.toString()
            if (q.isBlank() || !m.matches(Regex("[A-Za-z0-9._-]{1,100}")) ||
                k.isEmpty() || k.any { it.code !in 33..126 }) {
                status.text = t("Question, valid model and API key required", "질문, 유효한 모델 및 API 키 필요")
            } else { preview?.dismiss(); preview = AlertDialog.Builder(this)
                .setTitle(t("Send this exact text to Google Gemini?", "다음 내용을 Google Gemini에 전송할까요?"))
                .setMessage(q)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(t("Approve & show answer", "승인 및 응답 표시")) { _, _ ->
                    if (!isFinishing && !isDestroyed)
                        complete(ControlsExchange.Result(ControlsExchange.Action.QUESTION,
                            question = q, model = m, key = k))
                }.show() }
        }
        root = phonePage
        title(t("Phone companion", "스마트폰 연동"))
        phoneStatus = label(t("Disconnected", "연결 안 됨"))
        offerText = label("").apply { isSaveEnabled = false }
        importStatus = label(t("No pending import", "가져올 텍스트 없음"))
        if (request.phone != null) {
            button(t("Wireless connection / Internet", "무선 연결 / 인터넷")) {
                startActivity(android.content.Intent(this,NConnectionActivity::class.java).putExtra("controlToken",request.token))
            }
            button(t("Pair a phone", "스마트폰 페어링")) { runPhone { beginPairing() } }
            button(t("Cancel pairing", "페어링 취소")) { runPhone { cancelPairing() } }
            button(t("Connect saved phone", "저장된 스마트폰 연결")) { runPhone { startPaired() } }
            button(t("Disconnect", "연결 종료")) { runPhone { disconnect(); ProviderResult.Success(Unit, DataOrigin.DEVICE) } }
            button(t("Forget phone", "스마트폰 등록 삭제")) {
                preview?.dismiss()
                preview = AlertDialog.Builder(this).setTitle(t("Forget paired phone?", "등록된 스마트폰 삭제?"))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ -> runPhone { forgetPhone() } }.show()
            }
            button(t("Review received text", "받은 텍스트 확인")) { reviewImport() }
        } else label(t("Transport initialization failed", "통신 초기화 실패"))
        button(t("Notification status in HUD", "HUD 알림 상태")) { feature(FeatureId.NOTIFICATIONS) }
        root = devicePage
        title(t("Session", "세션"))
        if (!request.managed && request.error != null) button(t("Retry Native HUD", "Native HUD 재시도")) {
            complete(ControlsExchange.Result(ControlsExchange.Action.RETRY))
        }
        if (!request.managed) button(t("Choose Managed fallback", "Managed 대체 경로 선택")) {
            complete(ControlsExchange.Result(ControlsExchange.Action.MANAGED))
        }
        button(t("Exit HUD", "HUD 종료")) { complete(ControlsExchange.Result(ControlsExchange.Action.EXIT)) }
        pages.showMenu()
    }
    private fun startSpeech(feature: FeatureId) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            complete(ControlsExchange.Result(ControlsExchange.Action.START_SPEECH, feature))
        else {
            pendingSpeech = feature
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 21)
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 21) return
        val requested = pendingSpeech
        pendingSpeech = null
        if (requested != null && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED &&
            !isFinishing && !isDestroyed)
            complete(ControlsExchange.Result(ControlsExchange.Action.START_SPEECH, requested))
        else status.text = t("Microphone permission denied", "마이크 권한 거부")
    }

    private fun runPhone(action: suspend io.github.superl3.aurahud.transport.PuckCompanionTransport.() -> ProviderResult<*>) {
        val transport = request.phone ?: return
        if (phoneAction?.isActive == true) return
        phoneAction = scope.launch {
            status.text = t("Working", "처리 중")
            status.text = when (transport.action()) {
                is ProviderResult.Success -> t("Request accepted", "요청 수락")
                is ProviderResult.Unavailable -> t("Phone action unavailable", "스마트폰 작업 사용 불가")
                is ProviderResult.Failure -> t("Phone action failed", "스마트폰 작업 실패")
            }
        }
    }

    private fun clearImport() {
        incomingPreview?.dismiss(); incomingPreview = null
        pendingImport?.let { request.phone?.discardImport(it) }
        pendingImport = null
        if (::importStatus.isInitialized) importStatus.text = t("No pending import", "가져올 텍스트 없음")
    }

    private fun reviewImport() {
        val transport = request.phone ?: return
        val delivery = pendingImport ?: return
        if (!transport.acceptsImport(delivery)) { clearImport(); return }
        incomingPreview?.dismiss()
        incomingPreview = AlertDialog.Builder(this)
            .setTitle(if (delivery.value.kind == CompanionTextKind.MEMO) t("Import memo?", "메모 가져오기?") else t("Import script?", "대본 가져오기?"))
            .setMessage(delivery.value.text)
            .setNegativeButton(android.R.string.cancel) { _, _ -> clearImport() }
            .setPositiveButton(t("Approve", "승인")) { _, _ ->
                if (pendingImport === delivery && transport.approveImport(delivery)) {
                    pendingImport = null
                    complete(ControlsExchange.Result(ControlsExchange.Action.IMPORT, imported = delivery))
                } else clearImport()
            }.show()
    }

    override fun onResume() {
        super.onResume()
        mediaPanel?.resume()
    }
    override fun onPause() {
        mediaPanel?.pause()
        super.onPause()
    }
    override fun onStart() {
        super.onStart()
        if (!::request.isInitialized) return
        val transport = request.phone ?: return
        phoneJobs?.cancel()
        phoneJobs = scope.launch {
            launch {
                transport.authenticatedState.collect { value ->
                    phoneStatus.text = when (value.connection) {
                        ConnectionState.CONNECTED -> t("Connected", "연결됨")
                        ConnectionState.CONNECTING -> t("Connecting", "연결 중")
                        ConnectionState.DISCONNECTED -> t("Disconnected", "연결 안 됨")
                        ConnectionState.FAILED -> t("Connection failed", "연결 실패")
                    }
                    if (pendingImport?.let { !transport.acceptsImport(it) } == true) clearImport()
                }
            }
            launch {
                transport.pairingOffer.collect { offer ->
                    offerText.text = offer?.code.orEmpty()
                }
            }
            launch {
                transport.incomingText.collect { delivery ->
                    if (transport.acceptsImport(delivery)) {
                        clearImport()
                        pendingImport = delivery
                        importStatus.text = t("Text received. Review before importing.", "텍스트 수신. 저장 전 확인하세요.")
                    }
                }
            }
        }
    }

    private fun feature(id: FeatureId) = complete(ControlsExchange.Result(ControlsExchange.Action.FEATURE, id))
    private fun complete(value: ControlsExchange.Result) {
        if (!ControlsExchange.complete(request.token, value)) return
        completed = true
        preview?.dismiss(); preview = null
        if (::keyInput.isInitialized) keyInput.text.clear()
        if (::questionInput.isInitialized) questionInput.text.clear()
        setResult(Activity.RESULT_OK)
        finish()
    }
    private fun title(value: String) { root.addView(TextView(this).apply { text = value; textSize = 20f; setPadding(0,20,0,6) }) }
    private fun label(value: String) = TextView(this).apply { text = value; textSize = 15f; setPadding(0,4,0,4); root.addView(this) }
    private fun button(value: String, onClick: () -> Unit) = Button(this).apply {
        text = value; setOnClickListener { onClick() }; root.addView(this)
    }
    private fun edit(hintValue: String, limit: Int, multiline: Boolean = false) = EditText(this).apply {
        hint = hintValue
        isSaveEnabled = false
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters = arrayOf(InputFilter.LengthFilter(limit))
        inputType = InputType.TYPE_CLASS_TEXT or (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (multiline) minLines = 3 else setSingleLine(true)
        root.addView(this)
    }
    private fun choices(title: String, values: List<String>, initial: Int, change: (Int) -> Unit) {
        label(title)
        root.addView(RadioGroup(this).apply {
            val ids = values.map { item ->
                val generated = View.generateViewId()
                addView(RadioButton(this@ControlsActivity).apply { id = generated; text = item })
                generated
            }
            check(ids[initial.coerceIn(values.indices)])
            setOnCheckedChangeListener { _, id -> ids.indexOf(id).takeIf { it >= 0 }?.let(change) }
        })
    }
    override fun onStop() {
        // Do not retain unapproved key, prompt or preview dialog on backgrounding.
        preview?.dismiss(); preview = null
        phoneJobs?.cancel(); phoneJobs = null
        phoneAction?.cancel(); phoneAction = null
        modelAction?.cancel(); modelAction = null
        if (::request.isInitialized) clearImport()
        if (::offerText.isInitialized) offerText.text = ""
        if (::keyInput.isInitialized) keyInput.text.clear()
        if (::questionInput.isInitialized) questionInput.text.clear()
        super.onStop()
    }
    override fun onDestroy() {
        mediaPanel?.pause(); mediaPanel=null; exportFile=null
        scope.cancel()
        if (!completed && ::request.isInitialized) ControlsExchange.cancel(request.token)
        super.onDestroy()
    }
}
