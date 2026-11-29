package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.client.PlaybackOutput
import dev.quantumink.hermesgadget.client.PlaybackStop
import dev.quantumink.hermesgadget.mobile.AudioWaveform
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.mobile.WalkingActions
import dev.quantumink.hermesgadget.protocol.ConversationMode
import kotlinx.coroutines.delay

/** How long the strip says why playback stopped by itself. */
internal const val PLAYBACK_STOP_SHOWN_MS = 6000L

/** The stop-reason line while it is due ([atMs] and [now] are wall-clock ms), else null. */
internal fun playbackStopLine(stop: PlaybackStop?, atMs: Long, now: Long): String? =
    stop?.takeIf { now - atMs in 0L until PLAYBACK_STOP_SHOWN_MS }?.let(::playbackStopText)

/**
 * What is happening right above the message box: why playback stopped, walking mode's big buttons, and the speaking
 * or working strip. It emits its parts straight into the caller's column, so nothing takes space when idle.
 *
 * - Speaking: a waveform, "Speaking…" and a filled Stop at the right edge, away from the mic. Walking mode keeps its
 *   own larger Stop, so the strip shows none there (0.2.7 behavior).
 * - Working (only when not speaking): "Working…" with the server's progress line, and Cancel turn.
 */
@Composable
internal fun ActivityStrip(
    state: PhoneConversationState,
    speaking: Boolean,
    stopVoice: (() -> Unit)?,
    working: Boolean = false,
    cancelTurn: (() -> Unit)? = null,
    cancelEnabled: Boolean = true,
    walking: WalkingActions? = null
) {
    PlaybackStopNote(state.playbackStop, state.playbackStopAtMs)
    if (walking != null) WalkingControls(state, walking, stopVoice ?: {})
    if (speaking) {
        StripSurface {
            if (state.preparingSpeech && !state.speaking) {
                Text("Preparing voice…", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            } else {
                AudioWaveform(state.playbackLevel, "Response", Modifier.weight(1f))
                Text("Speaking…", style = MaterialTheme.typography.bodyMedium)
            }
            if (walking == null && stopVoice != null) {
                Button(stopVoice, Modifier.heightIn(min = 48.dp)) { Text("Stop voice") }
            }
        }
    } else if (working) {
        val conversation = state.connection.conversation
        StripSurface {
            CircularProgressIndicator(
                Modifier.size(20.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp
            )
            Column(Modifier.weight(1f)) {
                Text(
                    if (conversation.prompt != null) "Needs your OK" else "Working…",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (conversation.status.isNotBlank()) {
                    Text(
                        conversation.status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (cancelTurn != null) {
                TextButton(cancelTurn, Modifier.heightIn(min = 48.dp), enabled = cancelEnabled) {
                    Text("Cancel turn")
                }
            }
        }
    }
    // Keep the walking actions clear of the hold-to-talk button below.
    if (walking != null) Spacer(Modifier.height(16.dp))
}

@Composable
private fun StripSurface(content: @Composable RowScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/** One polite line for a few seconds after a spoken reply stopped by itself, saying why. */
@Composable
private fun PlaybackStopNote(stop: PlaybackStop?, atMs: Long) {
    var line by remember(stop, atMs) {
        mutableStateOf(playbackStopLine(stop, atMs, System.currentTimeMillis()))
    }
    LaunchedEffect(stop, atMs) {
        val left = atMs + PLAYBACK_STOP_SHOWN_MS - System.currentTimeMillis()
        if (line != null && left > 0) delay(left)
        line = null
    }
    line?.let { text ->
        StripSurface {
            Text(
                text,
                Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun WalkingControls(
    state: PhoneConversationState,
    walking: WalkingActions,
    stop: () -> Unit
) {
    val conversation = state.connection.conversation
    val idle = state.visible && !conversation.busy &&
        conversation.mode != ConversationMode.LISTENING
    val speaking = state.speaking || state.preparingSpeech
    Text(
        stringResource(
            when (state.output) {
                PlaybackOutput.HEADPHONES -> R.string.walking_output_headphones
                PlaybackOutput.SPEAKER -> R.string.walking_output_speaker
                PlaybackOutput.OTHER -> R.string.walking_output_other
                PlaybackOutput.UNKNOWN -> R.string.walking_on
            }
        ),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
    if (!state.connection.clientSpeech) {
        Text(
            stringResource(R.string.walking_server_voice),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val large = Modifier.weight(1f).heightIn(min = 52.dp)
        FilledTonalButton(walking.replay, large, enabled = idle && state.replayReady) {
            WalkingLabel(stringResource(R.string.walking_replay))
        }
        Button(stop, large, enabled = speaking) {
            WalkingLabel(stringResource(R.string.walking_stop))
        }
        FilledTonalButton(walking.tellMore, large, enabled = idle && state.moreReady) {
            WalkingLabel(stringResource(R.string.walking_more))
        }
    }
}

@Composable
private fun WalkingLabel(value: String) {
    Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}
