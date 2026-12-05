package io.github.superl3.aurahud

import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import io.github.superl3.aurahud.assistant.realtime.*
import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.systemcontrol.*
import io.github.superl3.aurahud.transport.ApprovedRecordingTransfer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*

/** Deliberate local UI only, not exposed to model or remote command. */
internal class M3ControlsPanel(
    private val activity:ControlsActivity,
    private val root:LinearLayout,
    private val request:ControlsExchange.Request,
    private val scope:CoroutineScope,
    private val status:TextView,
    private val complete:(ControlsExchange.Result)->Unit,
    private val export:(File)->Unit
) {
    private val ko=AppSettings(activity).language=="ko-KR"
    private fun t(en:String,kr:String)=if(ko) kr else en
    private val visible=AtomicBoolean(false)
    private val authorization=AtomicReference<SystemCommand?>(null)
    private val system=SystemControlController(AndroidSystemControl(activity),
        ControlAuthorization { command -> visible.get() && authorization.get()===command })
    private var preview:AlertDialog?=null
    private var monitor:Job?=null
    private var action:Job?=null
    private var transfer:ApprovedRecordingTransfer?=null
    private val mediaStatus:TextView
    private val endpoint:TextView
    private val origin:EditText
    private val credential:EditText
    private val relay:CheckBox
    init {
        title(t("Camera and recording","카메라 및 녹화"))
        mediaStatus=label("Media idle")
        label(t("Local recording is separate from AI upload. Hiding the HUD does not stop it.",
            "로컬 녹화와 AI 전송은 별개입니다. HUD를 숨겨도 녹화는 계속됩니다."))
        button(t("Grant camera / mic / notification permissions","카메라·마이크·알림 권한 허용")) {
            val missing=ProcessMedia.requiredPermissions(true,true).filter {
                activity.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
            if(missing.isNotEmpty()) activity.requestPermissions(missing.toTypedArray(),41)
            else status.text=t("Permissions granted","권한 허용됨")
        }
        button(t("Start local video only","현실 영상만 녹화")) { record(false) }
        button(t("Start local video + mic (AI-ready)","현실 영상 + 음성 녹화 (AI 병행 가능)")) { record(true) }
        button(t("Stop capture / finalize MP4","캡처 종료 및 MP4 저장")) { ProcessMedia.stopCurrent() }
        button(t("Export last finalized MP4","최근 완료된 MP4 내보내기")) {
            val file=lastRecording()
            if(file==null) status.text=t("No finalized recording","완료된 녹화 없음")
            else confirm(t("Export finalized recording?","완료된 녹화 내보내기?"),
                file.name+" ("+file.length()+" bytes)") { export(file) }
        }
        button(t("Send finalized MP4 to paired phone","완료된 MP4를 페어링된 폰으로 전송")) { sendRecording() }
        button(t("Cancel file transfer","파일 전송 취소")) { transfer?.close(); action?.cancel() }
        endpoint=label("")
        title(t("Realtime OpenAI gateway","OpenAI 실시간 게이트웨이"))
        label(t("Requires an operator HTTPS gateway and its separate access credential. No ChatGPT login/API key here. Experimental media path; no automatic reconnect. Manual interrupt: Enter.",
            "별도 HTTPS 게이트웨이와 접근 자격증명이 필요합니다. ChatGPT 로그인/API 키를 입력하지 마세요. 실기 검증 전 시험 경로이며 자동 재연결하지 않습니다. Enter로 답변 중단."))
        origin=edit("https://gateway.example",256)
        credential=edit(t("Gateway access credential (not stored)","게이트웨이 접근 자격증명 (저장 안 함)"),256)
        credential.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        relay=CheckBox(activity).apply {
            text=t("Use separately approved paired-phone relay","별도 승인한 페어링 스마트폰 중계 사용")
            root.addView(this)
        }
        button(t("Approve AI voice + camera","AI 음성 및 현실 카메라 승인")) {
            approveAi(RealtimeMode.ASSISTANT,VisualSource.REAL_CAMERA)
        }
        button(t("Approve AI voice only","AI 음성만 승인")) {
            approveAi(RealtimeMode.ASSISTANT,VisualSource.NONE)
        }
        button(t("Translate Korean to English","한국어 → 영어 음성 번역")) {
            approveAi(RealtimeMode.TRANSLATE_KO_EN,VisualSource.NONE)
        }
        button(t("Translate English to Korean","영어 → 한국어 음성 번역")) {
            approveAi(RealtimeMode.TRANSLATE_EN_KO,VisualSource.NONE)
        }
        button(t("Approved conversation summary","승인된 대화 요약")) {
            approveAi(RealtimeMode.SUMMARY,VisualSource.NONE)
        }
        label(t("Approved digital-screen capture: not verified / disabled.",
            "승인된 디지털 화면 캡처: 미검증 / 비활성"))
        title(t("Stock system control","순정 시스템 제어"))
        button(t("Read volume / brightness / thermal status","음량·밝기·열 상태 조회")) { execute(SystemCommand.ReadState) }
        val volume=edit(t("Media stream index","Android 미디어 음량 인덱스"),4,true)
        button(t("Apply media index","음량 인덱스 적용")) {
            volume.text.toString().toIntOrNull()?.let { n ->
                confirm(t("Change Android media index?","Android 음량 인덱스 변경?"),
                    "$n (Android readback, not acoustic volume)") { execute(SystemCommand.SetMediaVolume(n)) }
            }
        }
        val brightness=edit(t("Brightness 1-255","밝기 1-255"),3,true)
        button(t("Open brightness special-access settings","밝기 변경 특별 접근 설정")) {
            runCatching { activity.startActivity(BrightnessPermission.userSettingsIntent(activity)) }
        }
        button(t("Apply manual brightness","수동 밝기 적용")) {
            brightness.text.toString().toIntOrNull()?.let { n ->
                confirm(t("Change manual brightness?","수동 밝기 변경?"),"$n / 255") {
                    execute(SystemCommand.SetBrightness(n))
                }
            }
        }
        for(app in ApprovedApp.entries) button(t("Launch ","실행 ")+app.name) {
            if(ProcessMedia.busy()) status.text=t("Stop capture explicitly before launching another app","다른 앱 실행 전 캡처를 명시적으로 종료하세요")
            else confirm(t("Launch approved app?","승인된 앱 실행?"),app.name) { execute(SystemCommand.Launch(app)) }
        }
        label(t("Launcher / quick settings / recenter: E4 accessibility not connected. Lens dimming and panel arrangement: NOT_VERIFIED.",
            "런처·퀵 설정·리센터: E4 접근성 미연결. 렌즈 차광 및 패널 배치: 미검증."))
    }
    private fun record(audio:Boolean) {
        if(!ProcessMedia.hasPermissions(activity,true,audio)) {
            status.text=t("Grant required permissions first","필요 권한을 먼저 허용하세요"); return
        }
        confirm(t("Start private local recording?","비공개 로컬 녹화 시작?"),
            if(audio) t("Camera and microphone, local MP4 only. AI upload needs separate approval. Stop via notification or controls.",
                "카메라 및 마이크를 로컬 MP4에 저장합니다. AI 전송은 별도 승인. 알림 또는 설정에서 종료.")
            else t("Camera only, no microphone or upload.","카메라만 녹화. 마이크 및 외부 전송 없음.")) {
            status.text=if(ProcessMedia.startRecording(activity,audio)) "Capture requested" else
                ProcessMedia.issue.value ?: "Capture busy"
        }
    }
    private fun approveAi(mode:RealtimeMode,source:VisualSource) {
        if(!ProcessMedia.hasPermissions(activity,source==VisualSource.REAL_CAMERA,true)) {
            status.text=t("Grant required permissions first","필요 권한을 먼저 허용하세요"); return
        }
        val gen=if(relay.isChecked) request.phone?.authenticatedState?.value?.generation else null
        if(relay.isChecked && gen==null) { status.text="Authenticated phone required"; return }
        val approval=GatewayApproval(origin.text.toString().trim(),credential.text.toString(),mode,source,gen,
            SystemClock.elapsedRealtime()+30000)
        if(!approval.validInput()) { status.text="Valid HTTPS gateway and access credential required"; return }
        confirm(t("Approve external AI transmission?","외부 AI 전송 승인?"),
            approval.origin+"\n"+mode.name+" / "+source.name+
            "\nMicrophone upload"+(if(source==VisualSource.REAL_CAMERA) " + selected camera JPEGs" else "")+
            "\n"+(if(gen!=null) "Paired phone relay (phone must separately arm)" else "Direct HTTPS/WSS")+
            "\nMax 120 seconds / 8 images / bounded estimated usage. No automatic reconnect. Separate from recording.") {
            if(gen!=null && request.phone?.authenticatedState?.value?.generation!==gen) {
                status.text="Phone connection changed"; return@confirm
            }
            credential.text.clear()
            complete(ControlsExchange.Result(ControlsExchange.Action.START_REALTIME,
                gateway=GatewayApproval(approval.origin,approval.credential,approval.mode,approval.source,
                    approval.relayGeneration,SystemClock.elapsedRealtime()+15000)))
        }
    }
    private fun lastRecording():File?=ProcessMedia.lastFile.value?.takeIf { it.isFile } ?:
        ProcessMedia.recordingDirectory(activity).listFiles()?.filter {
            it.isFile && it.name.startsWith("Aura-") && it.extension=="mp4" && it.length()>0
        }?.maxByOrNull { it.lastModified() }
    private fun sendRecording() {
        val file=lastRecording(); val peer=request.phone; val g=peer?.authenticatedState?.value?.generation
        if(file==null || peer==null || g==null) { status.text="Finalized file and authenticated phone required"; return }
        confirm(t("Send this MP4 to phone?","이 MP4를 스마트폰에 전송?"),
            file.name+" ("+file.length()+" bytes). Arm recording receive on phone separately.") {
            if(action?.isActive==true || peer.authenticatedState.value.generation!==g) return@confirm
            val handle=runCatching { peer.prepareApprovedRecording(g,file) }.getOrNull()
                ?: run { status.text="Transfer unavailable"; return@confirm }
            transfer=handle
            action=scope.launch {
                try {
                    status.text="Transfer requested"
                    withContext(Dispatchers.IO) { handle.send() }
                    if(visible.get()) status.text="Recording transfer acknowledged"
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { if(visible.get()) status.text="Transfer failed / completion unknown" }
                finally { handle.close(); if(transfer===handle) transfer=null }
            }
        }
    }
    private fun execute(command:SystemCommand) {
        if(!visible.get() || action?.isActive==true || authorization.get()!=null) return
        authorization.set(command)
        action=scope.launch {
            try {
                val result=system.execute(command)
                if(visible.get()) {
                    val s=result.snapshot
                    status.text=result.status.name+" / "+result.reason+
                        (s?.let { "\nVolume="+it.volume?.let { v -> v.index.toString()+"/"+v.max+" muted="+v.muted }+
                            "\nBrightness="+it.brightness?.level+" automatic="+it.brightness?.automatic+
                            "\nThermal status="+it.thermalStatus } ?: "")
                }
            } finally { authorization.compareAndSet(command,null) }
        }
    }
    fun resume() {
        visible.set(true); monitor?.cancel()
        monitor=scope.launch {
            while(visible.get()) {
                val m=ProcessMedia.state.value
                val rec=if(m?.recordingActive==true) "REC ON" else if(ProcessMedia.recordingRequested()) "REC PENDING" else "REC OFF"
                mediaStatus.text=rec+" | "+(m?.phase?.name ?: "IDLE")+
                    " | CAM="+(m?.cameraActive ?: false)+" MIC="+(m?.microphoneActive ?: false)+
                    "\n"+(ProcessMedia.issue.value ?: "")+" "+(ProcessMedia.lastFile.value?.name ?: "")
                endpoint.text="Phone endpoint: "+(request.phone?.registeredEndpoint?.value ?: "-")
                delay(500)
            }
        }
    }
    fun pause() {
        visible.set(false); authorization.set(null); preview?.dismiss(); preview=null
        transfer?.close(); transfer=null; action?.cancel(); action=null
        monitor?.cancel(); monitor=null; credential.text.clear()
    }
    private fun confirm(title:String,message:String,yes:()->Unit) {
        if(!visible.get()) return
        preview?.dismiss()
        preview=AlertDialog.Builder(activity).setTitle(title).setMessage(message)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(android.R.string.ok) { _,_->if(visible.get()) yes() }.show()
    }
    private fun title(text:String) { label(text).textSize=20f }
    private fun label(text:String)=TextView(activity).apply { this.text=text; textSize=15f; root.addView(this) }
    private fun button(text:String,action:()->Unit) { root.addView(Button(activity).apply {
        this.text=text; setOnClickListener { if(visible.get()) action() }
    }) }
    private fun edit(hint:String,limit:Int,numeric:Boolean=false)=EditText(activity).apply {
        this.hint=hint; isSaveEnabled=false; importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
        imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters=arrayOf(InputFilter.LengthFilter(limit)); setSingleLine(true)
        inputType=if(numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        root.addView(this)
    }
}
