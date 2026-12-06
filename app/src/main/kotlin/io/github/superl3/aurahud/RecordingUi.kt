package io.github.superl3.aurahud

import io.github.superl3.aurahud.hardware.MediaPhase
import io.github.superl3.aurahud.hardware.MediaState

internal enum class RecordingUi { OFF, RECORDING, STOPPING, PREPARING, SAVED, SALVAGED, FAILED }

/** Only ProcessMedia's terminal, validated, exact-run file reaches this view.
 * Historical export state is deliberately not an input. */
internal fun recordingUi(state:MediaState?, requested:Boolean, lastWasRecording:Boolean):RecordingUi = when {
    requested && state?.phase==MediaPhase.STOPPING -> RecordingUi.STOPPING
    requested && state?.recordingActive==true -> RecordingUi.RECORDING
    requested -> RecordingUi.PREPARING
    !lastWasRecording || state==null -> RecordingUi.OFF
    state.phase==MediaPhase.FAILED && state.completedFile!=null -> RecordingUi.SALVAGED
    state.phase==MediaPhase.FINISHED && state.completedFile!=null -> RecordingUi.SAVED
    state.phase in setOf(MediaPhase.FAILED,MediaPhase.FINISHED) -> RecordingUi.FAILED
    else -> RecordingUi.OFF
}
