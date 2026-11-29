package dev.quantumink.hermesgadget.mobile

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.chat.ActivityStrip
import dev.quantumink.hermesgadget.mobile.chat.MediaMutedLine
import dev.quantumink.hermesgadget.mobile.chat.MessageBox
import dev.quantumink.hermesgadget.mobile.chat.RecordingBar
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationMode
import kotlinx.coroutines.delay

/** Walking mode's deliberate playback actions; null keeps the ordinary controls. */
internal class WalkingActions(val replay: () -> Unit, val tellMore: () -> Unit)

/**
 * The Quick chat composer: the activity strip, the shared message box and the mic hint. Hold-to-talk is 0.2.7's:
 * the gesture, its owner and every end condition below are unchanged; only the layout moved into [MessageBox].
 */
@Composable
internal fun ConversationControls(
    state: PhoneConversationState,
    draft: (String) -> Unit,
    send: () -> Unit,
    record: () -> Unit,
    finishRecording: () -> Unit,
    cancelRecording: () -> Unit,
    stopVoice: () -> Unit,
    cancelTurn: () -> Unit,
    keyboardVisible: Boolean,
    modifier: Modifier = Modifier,
    walking: WalkingActions? = null,
    /** Offline or failed: the microphone connects instead of sitting disabled. */
    connect: (() -> Unit)? = null,
    /** Who the message goes to, for the field's placeholder. */
    speaker: String = "Hermes"
) {
    val conversation = state.connection.conversation
    val listening = conversation.mode == ConversationMode.LISTENING
    val paired = state.connection.status == ConnectionStatus.PAIRED
    val ready = state.visible && paired && !state.sending && (!conversation.busy || listening)
    val owner = state.sessionVersion to state.profile?.endpoint?.url
    val distance = with(LocalDensity.current) { 64.dp.toPx() }
    val gesture = remember(owner, distance) { VoiceMessageGesture(distance) }
    var holding by remember(owner) { mutableStateOf(false) }
    var endAtStart by remember(owner) { mutableLongStateOf(state.recordingEndVersion) }
    var errorAtStart by remember(owner) { mutableStateOf(state.error) }
    LaunchedEffect(holding, state.recordingEndVersion, state.error) {
        if (holding && (
                state.recordingEndVersion != endAtStart ||
                    (state.error.isNotBlank() && state.error != errorAtStart)
                )
        ) {
            if (gesture.cancel() != null) cancelRecording()
            holding = false
        }
    }
    val recording = holding || listening
    var now by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(recording, state.recordingStartedAt) {
        while (recording) {
            now = SystemClock.uptimeMillis()
            delay(200)
        }
    }
    Column(
        modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!recording) {
            ActivityStrip(
                state,
                speaking = state.speaking || state.preparingSpeech,
                stopVoice = stopVoice,
                working = conversation.busy,
                cancelTurn = cancelTurn,
                cancelEnabled = paired,
                walking = walking
            )
        }
        if (state.mediaMuted) MediaMutedLine()
        MessageBox(
            state.draft,
            draft,
            "Message $speaker",
            recording,
            sendEnabled = ready && !conversation.busy,
            send = send,
            recordingBar = { barModifier ->
                RecordingBar(
                    state.recordingStartedAt,
                    now,
                    conversation.level,
                    owner,
                    {
                        if (gesture.cancel() != null) cancelRecording()
                        holding = false
                    },
                    barModifier
                )
            },
            mic = {
                VoiceRecordButton(
                    owner,
                    gesture,
                    ready,
                    recording,
                    {
                        endAtStart = state.recordingEndVersion
                        errorAtStart = state.error
                        record()
                    },
                    finishRecording,
                    cancelRecording,
                    {
                        holding =
                            it
                    },
                    connect = connect?.takeIf {
                        PhoneReconnect.micConnects(state.visible, state.connection.status)
                    }
                )
            }
        )
        if (recording || state.draft.isBlank()) {
            Text(
                PhoneReconnect.micHint(recording, state.connection.status, connect != null),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
