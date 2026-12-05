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
import io.github.superl3.aurahud.hardware.MediaPhase
import io.github.superl3.aurahud.systemcontrol.*
import io.github.superl3.aurahud.transport.ApprovedRecordingTransfer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*

/** Deliberate local UI only, not exposed to model or remote command. */
internal class M3ControlsPanel(
    private val activity:ControlsActivity,
    recordingRoot:LinearLayout,
    aiRoot:LinearLayout,
    deviceRoot:LinearLayout,
    diagnosticsRoot:LinearLayout,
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
    private var root=recordingRoot
    private val mediaStatus:TextView
    private val mediaDiagnostics:TextView
    private val systemDiagnostics:TextView
    private val endpoint:TextView
    private val origin:EditText
    private val credential:EditText
    private val relay:CheckBox
    init {
        title(t("Camera and recording","카메라 및 녹화"))
        mediaStatus=label(t("Ready to record","녹화 준비"))
        label(t("Hidden HUD has no XR layer. Local recording continues with the Android capture notification; hiding the assistant ends external AI.",
            "HUD 숨김 시 XR 표시 없음. 로컬 녹화는 Android 캡처 알림과 함께 계속되며, AI 화면을 숨기면 외부 AI가 종료됩니다."))
        button(t("Grant camera / mic / notification permissions","카메라·마이크·알림 권한 허용")) {
            val missing=ProcessMedia.requiredPermissions(true,true).filter {
                activity.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
            if(missing.isNotEmpty()) activity.requestPermissions(missing.toTypedArray(),41)
            else status.text=t("Permissions granted","권한 허용됨")
        }
        button(t("Start local video only","현실 영상만 녹화")) { record(false) }
        button(t("Start local video + mic (recording only)","현실 영상 + 음성 (로컬 녹화 전용)")) { record(true) }
        button(t("Start video + mic (AI-ready; no upload yet)","현실 영상 + 음성 (AI 준비, 아직 전송 안 함)")) { record(true,true) }
        label(t("Track layout is fixed until stop. Only AI-ready recording can join a separately approved voice/camera AI session.",
            "종료 전까지 트랙 구성이 고정됩니다. AI 준비 녹화만 별도 승인 후 음성·카메라 AI와 병행할 수 있습니다."))
        label(t("Single recording: up to 30 min / 3 GiB sample payload. No automatic rollover.",
            "단일 녹화 최대 30분 / 샘플 데이터 3GiB. 자동 분할 없음."))
        label(t("Recovery preserves old incomplete files privately; recovered/retained data uses storage and is not automatically exported.",
            "복구 파일은 앱 내부에 보존되며 저장 공간을 사용합니다. 자동 삭제/내보내기 없음."))
        button(t("Retry idle recovery"," 녹화 없을 때 복구 다시 실행")) {
            if(ProcessMedia.busy()) status.text=t("Media busy","미디어 사용 중")
            else ProcessMedia.scope.launch { ProcessMedia.recoverIdle(activity.applicationContext,retry=true) }
        }
        button(t("Stop capture / finalize MP4","캡처 종료 및 MP4 저장")) { ProcessMedia.stopCurrent() }
        button(t("Export last finalized MP4","최근 완료된 MP4 내보내기")) {
            val file=lastRecording()
            if(file==null) status.text=t("No finalized recording","완료된 녹화 없음")
            else confirm(t("Export finalized recording?","완료된 녹화 내보내기?"),
                file.name+" ("+file.length()+" bytes)") { export(file) }
        }
        button(t("Send finalized MP4 to paired phone","완료된 MP4를 페어링된 폰으로 전송")) { sendRecording() }
        button(t("Cancel file transfer","파일 전송 취소")) { transfer?.close(); action?.cancel() }
        root=diagnosticsRoot
        title(t("Media and connection diagnostics","미디어 · 연결 진단"))
        mediaDiagnostics=label("")
        endpoint=label("")
        systemDiagnostics=label("")
        root=aiRoot
        title(t("Realtime OpenAI","OpenAI 실시간 AI"))
        label(t("Use the configured gateway. Enter interrupts; private tool approval requires a fresh F2 press after the preview. Never press Enter to approve.",
            "설정된 게이트웨이를 사용합니다. Enter는 답변 중단, 민감한 도구 승인은 미리보기 후 새 F2 입력만 가능합니다."))
        label(t("Do not enter a ChatGPT password or API key.","ChatGPT 비밀번호·API 키는 입력하지 마세요."))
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
        root=diagnosticsRoot
        label(t("Approved digital-screen capture: not verified / disabled.",
            "승인된 디지털 화면 캡처: 미검증 / 비활성"))
        root=deviceRoot
        title(t("Device","기기 제어"))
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
        root=diagnosticsRoot
        label(t("Launcher / quick settings / recenter: E4 accessibility not connected. Lens dimming and panel arrangement: NOT_VERIFIED.",
            "런처·퀵 설정·리센터: E4 접근성 미연결. 렌즈 차광 및 패널 배치: 미검증."))
    }
    private fun record(audio:Boolean,aiReady:Boolean=false) {
        if(!ProcessMedia.hasPermissions(activity,true,audio)) {
            status.text=t("Grant required permissions first","필요 권한을 먼저 허용하세요"); return
        }
        confirm(t("Start private local recording?","비공개 로컬 녹화 시작?"),
            when {
                aiReady -> t("Camera and microphone, local MP4 with AI surfaces and communication audio prepared. No external transmission until separately approved. Stop via notification or controls.",
                    "카메라 및 마이크를 로컬 MP4에 저장하며 AI용 표면과 통화용 오디오를 준비합니다. 별도 승인 전 외부 전송 없음. 알림 또는 설정에서 종료.")
                audio -> t("Camera and microphone, recording-only MP4. No AI surfaces or upload. Stop and select AI-ready to change modes.",
                    "카메라 및 마이크 로컬 MP4 전용. AI 입력 표면 및 외부 전송 없음. 모드를 바꾸려면 종료 후 AI 준비 녹화를 선택하세요.")
                else -> t("Camera only, no microphone or upload.","카메라만 녹화. 마이크 및 외부 전송 없음.")
            }) {
            status.text=if(ProcessMedia.startRecording(activity,audio,aiReady)) t("Preparing recording","녹화 준비 중") else
                t("Cannot start recording. Check diagnostics.","녹화 시작 실패. 진단을 확인하세요.")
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
                    systemDiagnostics.text=result.status.name+" / "+result.reason+
                        (s?.let { "\nVolume="+it.volume?.let { v -> v.index.toString()+"/"+v.max+" muted="+v.muted }+
                            "\nBrightness="+it.brightness?.level+" automatic="+it.brightness?.automatic+
                            "\nThermal status="+it.thermalStatus } ?: "")
                    status.text=if(s!=null)
                        t("Volume","음량")+": "+(s.volume?.let { it.index.toString()+"/"+it.max } ?: "—")+
                        " · "+t("Brightness","밝기")+": "+(s.brightness?.level?.toString() ?: "—")
                    else if(result.status==ControlStatus.REQUESTED) t("Request sent","요청 전송됨") else t("Request not confirmed. Check diagnostics.","요청 결과 미확인. 진단을 확인하세요.")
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
                mediaStatus.text=when(recordingUi(m,ProcessMedia.recordingRequested(),ProcessMedia.lastWasRecording)) {
                    RecordingUi.RECORDING -> t("Recording","녹화 중")
                    RecordingUi.STOPPING -> t("Finishing recording","녹화 종료 중")
                    RecordingUi.PREPARING -> t("Preparing recording","녹화 준비 중")
                    RecordingUi.SAVED -> t("Recording saved","녹화 저장 완료")
                    RecordingUi.SALVAGED -> t("Recording ended with error; file saved","오류로 종료, 녹화 파일 저장됨")
                    RecordingUi.FAILED -> t("Recording failed / no finalized file","녹화 실패 / 완료 파일 없음")
                    RecordingUi.OFF -> t("Not recording","녹화 꺼짐")
                }+if(m?.microphoneActive==true) t(" · Mic on"," · 마이크 사용") else ""
                mediaDiagnostics.text=rec+" | "+(m?.phase?.name ?: "IDLE")+
                    " | CAM="+(m?.cameraActive ?: false)+" MIC="+(m?.microphoneActive ?: false)+
                    " | AI APPROVAL="+(if(ProcessMedia.externalApproved()) "ON" else "OFF")+
                    "\n"+(ProcessMedia.issue.value ?: "")+
                    "\nCapture end="+(m?.end ?: "-")+" captureIssue="+(m?.captureIssue ?: "-")+
                    " finalizeIssue="+(m?.finalizationIssue ?: "-")+" sizeCap="+(m?.fileSizeLimitReached ?: false)+
                    "\nPCM missing="+(m?.pcmDeliveryGapFrames ?: 0)+" stale="+(m?.pcmStaleFrames ?: 0)+
                    " AAC overruns="+(m?.pcmEncoderOverruns ?: 0)+" clock discontinuities="+(m?.audioClockDiscontinuities ?: 0)+
                    "\nClock reanchors="+(m?.audioClockReanchors ?: 0)+" clock recovering="+(m?.audioClockRecoveryPending ?: false)+
                    " mic late close="+(m?.microphoneLateCloseConfirmed ?: false)+
                    "\nRecovery (counts this scan): "+ProcessMedia.recoveryStatus.value+
                    "\nLast finalized: "+(ProcessMedia.lastFile.value?.name ?: "-")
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
