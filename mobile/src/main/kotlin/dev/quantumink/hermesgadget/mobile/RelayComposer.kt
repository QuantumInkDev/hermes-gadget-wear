package dev.quantumink.hermesgadget.mobile

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
 * ([PhoneConversationState.relayDraft]), never the stock chat's; the microphone appears only when this connection
 * negotiated Relay voice input, and what it records goes only to this conversation.
 */
@Composable
internal fun RelayComposer(
    state: PhoneConversationState,
    draft: (String) -> Unit,
    send: () -> Unit,
    modifier: Modifier = Modifier,
    speaker: String = "Hermes",
    voice: RelayVoiceControls? = null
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
        modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (speaking && !recording) {
            AudioWaveform(state.playbackLevel, "Response")
            if (voice != null) TextButton(voice.stopVoice) { Text("Stop voice") }
        }
        if (recording) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton({
                        if (gesture.cancel() != null) voice.cancel()
                        holding = false
                    }) {
                        Icon(painterResource(R.drawable.ic_voice_cancel), "Cancel recording")
                    }
                    Column {
                        val elapsed = state.recordingStartedAt?.let {
                            ((now - it) / 1000).coerceAtLeast(0)
                        }
                        Text(
                            elapsed?.let { "%d:%02d".format(it / 60, it % 60) } ?: "0:00",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            if (elapsed == null) "Starting…" else "Recording",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    key(owner) {
                        AudioWaveform(
                            if (state.recordingStartedAt == null) 0f else state.relayLevel,
                            "Microphone",
                            Modifier.weight(1f)
                        )
                    }
                }
            }
        } else {
            OutlinedTextField(
                state.relayDraft,
                draft,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Message to $speaker") },
                enabled = relay.canSend && !state.sending,
                maxLines = 4
            )
        }
        if (state.error.isNotBlank()) {
            Text(
                state.error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    send,
                    enabled = relay.canSend && !state.sending && state.relayDraft.isNotBlank() &&
                        !recording
                ) { Text("Send") }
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
                }
            }
        }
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
