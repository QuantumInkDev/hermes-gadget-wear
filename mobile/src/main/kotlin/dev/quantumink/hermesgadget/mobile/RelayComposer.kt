package dev.quantumink.hermesgadget.mobile

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.chat.ActivityStrip
import dev.quantumink.hermesgadget.mobile.chat.MessageBox
import dev.quantumink.hermesgadget.mobile.chat.RecordingBar
import dev.quantumink.hermesgadget.mobile.chat.UnavailableMic
import dev.quantumink.hermesgadget.mobile.chat.VOICE_UNAVAILABLE_HERE
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceNotice
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase
import kotlinx.coroutines.delay

/** Hold-to-talk and reply speech controls of the Relay composer; null keeps it typed-only. */
internal class RelayVoiceControls(
    val record: () -> Unit,
    val finish: () -> Unit,
    val cancel: () -> Unit,
    val stopVoice: () -> Unit,
    val clearNotes: () -> Unit
)

/** Plain words for each voice notice. Billing is stated as the server reported it, never guessed down. */
internal fun voiceNoticeText(notice: VoiceNotice): String = when (notice) {
    VoiceNotice.NONE -> ""
    VoiceNotice.TOO_SHORT -> "Recording too short. Nothing was sent."
    VoiceNotice.NOT_SENT -> "Recording stopped before it was sent. Nothing was transcribed."
    VoiceNotice.LOST_NOT_BILLED -> "Recording lost, not sent. Nothing was transcribed."
    VoiceNotice.EMPTY -> "Didn't catch that. Nothing was sent."
    VoiceNotice.TRANSCRIPT_TOO_LONG ->
        "That was too long for one message. Nothing was sent; you can type it."
    VoiceNotice.FAILED_NOT_BILLED ->
        "Transcription isn't available right now. Nothing was sent; you can type."
    VoiceNotice.FAILED_MAY_BE_BILLED ->
        "Transcription failed. Nothing was sent. The speech service may have been charged."
    VoiceNotice.UNKNOWN_MAY_BE_BILLED ->
        "Transcription outcome unknown. Nothing was sent. The speech service may have been charged."
    VoiceNotice.DRAFT_OFFERED -> "Your words are in the message box, not sent. Edit and send."
    VoiceNotice.BUSY -> "Voice is busy on the server. Try again in a moment."
    VoiceNotice.UPLINK_SLOW -> "The connection couldn't keep up, so the recording was discarded."
    VoiceNotice.PENDING_REVIEW -> "Can't record until earlier voice notes are cleared."
    VoiceNotice.PENDING_ITEMS -> "Can't record until pending items are reviewed. Nothing was sent."
    VoiceNotice.RESULT_DELAYED ->
        "Still waiting for the transcription. Nothing was sent yet; Relay checks again when this conversation reopens."
    VoiceNotice.MIC_FAILED -> "Microphone unavailable. Nothing was sent."
    VoiceNotice.STORAGE -> "Relay could not save the recording first, so nothing was sent."
    VoiceNotice.SPEECH_FAILED -> "The reply couldn't be spoken. It's on screen."
    VoiceNotice.SPEECH_INTERRUPTED -> "Speech stopped. The full reply is on screen."
}

/** The status line under the microphone. */
internal fun voiceStatusText(phase: VoicePhase): String = when (phase) {
    VoicePhase.IDLE -> "Hold to talk. Slide left to cancel."
    VoicePhase.STARTING, VoicePhase.RECORDING -> "Release to send. Slide left to cancel."
    VoicePhase.SENDING -> "Sending…"
    VoicePhase.TRANSCRIBING -> "Transcribing…"
}

internal const val VOICE_TYPE_INSTEAD =
    "Voice isn't available for this conversation — type instead."

/**
 * The composer that replaces the stock controls inside a selected Relay conversation. It edits its own draft
 * ([PhoneConversationState.relayDraft]), never the stock chat's; the microphone works only when this connection
 * negotiated Relay voice input, and what it records goes only to this conversation. Without voice the mic is greyed
 * out and a tap says so ([explain]). Hold-to-talk is 0.2.7's: only the layout moved into [MessageBox].
 */
@Composable
internal fun RelayComposer(
    state: PhoneConversationState,
    draft: (String) -> Unit,
    send: () -> Unit,
    modifier: Modifier = Modifier,
    speaker: String = "Hermes",
    voice: RelayVoiceControls? = null,
    explain: (String) -> Unit = {}
) {
    val relay = state.relay
    val view = relay.voice
    val offered = voice != null && view.offered
    val owner = state.sessionVersion to state.profile?.endpoint?.url
    val distance = with(LocalDensity.current) { 64.dp.toPx() }
    val gesture = remember(owner, distance) { VoiceMessageGesture(distance) }
    var holding by remember(owner) { mutableStateOf(false) }
    var endAtStart by remember(owner) { mutableLongStateOf(state.recordingEndVersion) }
    LaunchedEffect(holding, state.recordingEndVersion) {
        if (holding && state.recordingEndVersion != endAtStart) {
            gesture.cancel()
            holding = false
        }
    }
    val recordingPhase = view.phase == VoicePhase.STARTING || view.phase == VoicePhase.RECORDING
    val recording = offered && (holding || recordingPhase)
    var now by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(recording, state.recordingStartedAt) {
        while (recording) {
            now = SystemClock.uptimeMillis()
            delay(200)
        }
    }
    val speaking = state.speaking || state.preparingSpeech || view.speaking
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!recording) ActivityStrip(state, speaking, voice?.stopVoice)
        // Problems show as a short note above the box.
        if (state.error.isNotBlank()) {
            Text(
                state.error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        MessageBox(
            state.relayDraft,
            draft,
            "Message $speaker",
            recording,
            sendEnabled = relay.canSend && !state.sending && state.relayDraft.isNotBlank() && !recording,
            send = send,
            recordingBar = { barModifier ->
                RecordingBar(
                    state.recordingStartedAt,
                    now,
                    state.relayLevel,
                    owner,
                    {
                        if (gesture.cancel() != null) voice?.cancel()
                        holding = false
                    },
                    barModifier
                )
            },
            mic = {
                if (offered) {
                    VoiceRecordButton(
                        owner,
                        gesture,
                        recording || (state.visible && relay.micAvailable && !state.sending),
                        recording,
                        {
                            endAtStart = state.recordingEndVersion
                            voice.record()
                        },
                        voice.finish,
                        voice.cancel,
                        { holding = it }
                    )
                } else {
                    UnavailableMic { explain(VOICE_UNAVAILABLE_HERE) }
                }
            },
            fieldEnabled = relay.canSend && !state.sending
        )
        if (offered) {
            Text(
                voiceStatusText(
                    if (holding &&
                        !recordingPhase
                    ) {
                        VoicePhase.STARTING
                    } else {
                        view.phase
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            if (view.notice == VoiceNotice.PENDING_REVIEW && view.heldNotes > 0) {
                TextButton(voice.clearNotes) { Text("Clear voice notes") }
            }
        } else if (relay.canSend) {
            Text(
                VOICE_TYPE_INSTEAD,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
