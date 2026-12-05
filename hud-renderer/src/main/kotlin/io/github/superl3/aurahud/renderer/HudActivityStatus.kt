package io.github.superl3.aurahud.renderer

import java.util.Locale

/** Presentation-only states. M3 must map observed provider/session state,
 * never feature selection, consent, configured provider, or a pending request
 * to a positive active indicator. UNKNOWN is intentionally distinct from OFF.
 */
enum class HudRecordingState { UNKNOWN, STOPPED, STARTING, RECORDING, STOPPING, SALVAGED, ERROR }
enum class HudTransferState { UNKNOWN, OFF, SENDING, BLOCKED, ERROR }
enum class HudMicState { UNKNOWN, OFF, ACTIVE, BLOCKED, ERROR }
enum class HudAiState { UNKNOWN, IDLE, LISTENING, PROCESSING, SPEAKING, INTERRUPTED, ERROR }
enum class HudNetworkState { UNKNOWN, ONLINE, OFFLINE, RECONNECTING, ERROR }

data class HudActivityStatus(
    val recording: HudRecordingState = HudRecordingState.UNKNOWN,
    val transfer: HudTransferState = HudTransferState.UNKNOWN,
    val microphone: HudMicState = HudMicState.UNKNOWN,
    val ai: HudAiState = HudAiState.UNKNOWN,
    val network: HudNetworkState = HudNetworkState.UNKNOWN
)

internal enum class HudChipTone { NORMAL, ACTIVE, PENDING, WARNING }
internal enum class HudChipMark { OFF, ACTIVE, PENDING, UNKNOWN, WARNING, CONNECTED }
internal data class HudStatusChip(
    val label: String,
    val tone: HudChipTone,
    val icon: HudIcon,
    val mark: HudChipMark
)
internal fun HudActivityStatus.chips(locale: Locale): List<HudStatusChip> {
    val ko=locale.language=="ko"
    // Keep the full localized status in the model for diagnostics. Raster draws
    // only a line icon and a state mark (not color alone).
    val icons=listOf(HudIcon.RECORD,HudIcon.TRANSFER,HudIcon.MIC,HudIcon.SPARK,HudIcon.NETWORK)
    val unknown=listOf(recording==HudRecordingState.UNKNOWN,transfer==HudTransferState.UNKNOWN,
        microphone==HudMicState.UNKNOWN,ai==HudAiState.UNKNOWN,network==HudNetworkState.UNKNOWN)
    var index=0
    fun c(en:String,kr:String,tone:HudChipTone=HudChipTone.NORMAL):HudStatusChip {
        val i=index++
        val mark=when {
            unknown[i] -> HudChipMark.UNKNOWN
            tone==HudChipTone.ACTIVE -> HudChipMark.ACTIVE
            tone==HudChipTone.PENDING -> HudChipMark.PENDING
            tone==HudChipTone.WARNING -> HudChipMark.WARNING
            i==4 && network==HudNetworkState.ONLINE -> HudChipMark.CONNECTED
            else -> HudChipMark.OFF
        }
        return HudStatusChip(if(ko) kr else en,tone,icons[i],mark)
    }
    val active=HudChipTone.ACTIVE
    val pending=HudChipTone.PENDING
    val warning=HudChipTone.WARNING
    return listOf(
        when(recording) {
            HudRecordingState.UNKNOWN -> c("REC ?","녹화 ?",warning)
            HudRecordingState.STOPPED -> c("REC OFF","녹화 꺼짐")
            HudRecordingState.STARTING -> c("REC START","녹화 준비",pending)
            HudRecordingState.RECORDING -> c("REC ON","녹화 중",active)
            HudRecordingState.STOPPING -> c("REC END","녹화 종료중",pending)
            HudRecordingState.SALVAGED -> c("REC SAVED/ERR","녹화 보존/오류",warning)
            HudRecordingState.ERROR -> c("REC ERR","녹화 오류",warning)
        },
        when(transfer) {
            HudTransferState.UNKNOWN -> c("TX ?","전송 ?",warning)
            HudTransferState.OFF -> c("TX OFF","전송 꺼짐")
            HudTransferState.SENDING -> c("TX SEND","전송 중",active)
            HudTransferState.BLOCKED -> c("TX BLOCK","전송 차단",warning)
            HudTransferState.ERROR -> c("TX ERR","전송 오류",warning)
        },
        when(microphone) {
            HudMicState.UNKNOWN -> c("MIC ?","마이크 ?",warning)
            HudMicState.OFF -> c("MIC OFF","마이크 꺼짐")
            HudMicState.ACTIVE -> c("MIC ON","마이크 사용",active)
            HudMicState.BLOCKED -> c("MIC BLOCK","마이크 차단",warning)
            HudMicState.ERROR -> c("MIC ERR","마이크 오류",warning)
        },
        when(ai) {
            HudAiState.UNKNOWN -> c("AI ?","AI ?",warning)
            HudAiState.IDLE -> c("AI IDLE","AI 대기")
            HudAiState.LISTENING -> c("AI LISTEN","AI 듣는 중",active)
            HudAiState.PROCESSING -> c("AI THINK","AI 처리 중",pending)
            HudAiState.SPEAKING -> c("AI TALK","AI 답변 중",active)
            HudAiState.INTERRUPTED -> c("AI STOP","AI 중단",warning)
            HudAiState.ERROR -> c("AI ERR","AI 오류",warning)
        },
        when(network) {
            HudNetworkState.UNKNOWN -> c("NET ?","연결 ?",warning)
            HudNetworkState.ONLINE -> c("NET ON","연결 정상")
            HudNetworkState.OFFLINE -> c("NET OFF","연결 끊김",warning)
            HudNetworkState.RECONNECTING -> c("NET RETRY","재연결 중",pending)
            HudNetworkState.ERROR -> c("NET ERR","연결 오류",warning)
        }
    )
}
