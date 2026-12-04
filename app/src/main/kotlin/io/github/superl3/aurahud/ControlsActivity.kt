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
import io.github.superl3.aurahud.contract.FeatureId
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
    private var preview: AlertDialog? = null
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
        setContentView(ScrollView(this).apply { addView(root) })
        title(t("AuraHUD controls", "AuraHUD 설정"))
        status = label(request.error ?: t("HUD starts hidden. Choose an action.", "HUD는 숨김 상태로 시작합니다."))
        label(t("Keyboard: Space toggle · Enter select · arrows navigate · Back/ESC back · F1/Menu controls",
            "키보드: Space 표시/숨김 · Enter 선택 · 방향키 이동 · Back/ESC 뒤로 · F1/Menu 설정"))
        button(t("Show dashboard", "대시보드 표시")) { complete(ControlsExchange.Result(ControlsExchange.Action.DASHBOARD)) }
        button(t("Open memo", "메모 표시")) { feature(FeatureId.MEMO) }
        button(t("Open teleprompter", "텔레프롬프터 표시")) { feature(FeatureId.TELEPROMPTER) }
        button(t("Return hidden", "숨김 상태로 돌아가기")) { complete(ControlsExchange.Result(ControlsExchange.Action.HIDE)) }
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

        title(t("Input and permissions", "입력 및 권한"))
        label(t("Native head/pinch/touchpad: off until A2/B2 integration and device mapping validation.",
            "Native 머리/핀치/터치패드: A2/B2 통합 및 실기 매핑 확인 전까지 비활성."))
        label(t("Microphone and camera: no capture path is enabled; no permission requested automatically.",
            "마이크/카메라: 캡처 경로 비활성, 권한 자동 요청 없음."))
        if (request.managed) {
            button(t("Grant head tracking for explicit Managed fallback", "Managed 대체 경로 머리 추적 권한")) {
                if (checkSelfPermission(headPermission) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(headPermission), 20)
                else status.text = t("Head tracking permission granted", "머리 추적 권한 허용됨")
            }
        }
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

        title(t("Assistant — typed BYOK only", "어시스턴트 — 문자 입력 및 사용자 API 키"))
        label(t("Speech, Conversate and model download are unavailable until shared microphone and approved translation providers are integrated.",
            "음성/대화/모델 다운로드는 공통 마이크 및 승인된 번역 제공자 연결 전까지 사용 불가."))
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
        title(t("Phone companion", "스마트폰 연결"))
        label(t("Pairing, filters, reconnect and imported text preview are disabled: authenticated E2 snapshot/generation API is required. No v1 notification delivery.",
            "페어링/필터/재연결/수신 텍스트 승인은 E2 인증 세대·스냅샷 API 연결 전까지 비활성. v1 알림 전달 금지."))
        button(t("Notification status in HUD", "HUD 알림 상태")) { feature(FeatureId.NOTIFICATIONS) }
        title(t("Session", "세션"))
        if (!request.managed && request.error != null) button(t("Retry Native HUD", "Native HUD 재시도")) {
            complete(ControlsExchange.Result(ControlsExchange.Action.RETRY))
        }
        if (!request.managed) button(t("Choose Managed fallback", "Managed 대체 경로 선택")) {
            complete(ControlsExchange.Result(ControlsExchange.Action.MANAGED))
        }
        button(t("Exit HUD", "HUD 종료")) { complete(ControlsExchange.Result(ControlsExchange.Action.EXIT)) }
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
        if (::keyInput.isInitialized) keyInput.text.clear()
        if (::questionInput.isInitialized) questionInput.text.clear()
        super.onStop()
    }
    override fun onDestroy() {
        scope.cancel()
        if (!completed && ::request.isInitialized) ControlsExchange.cancel(request.token)
        super.onDestroy()
    }
}
