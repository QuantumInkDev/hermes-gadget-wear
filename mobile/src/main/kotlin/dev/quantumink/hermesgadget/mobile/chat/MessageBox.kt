package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.AudioWaveform
import dev.quantumink.hermesgadget.mobile.R

/** Said when the greyed-out mic is tapped in a conversation that offers no voice. */
internal const val VOICE_UNAVAILABLE_HERE = "Voice isn't available here. Type instead."

/** The mic, Send and the greyed-out mic share one size, so the field never shifts when the button changes. */
private val RoundButton = 56.dp

/**
 * The one message box of both modes: a field and one round button, the mic while the field is empty and Send once
 * there is text. While recording, [recordingBar] takes the field's place and the mic stays exactly where it was, so
 * the hold that started the recording is never interrupted.
 *
 * The row is laid out left to right in every locale (slide left to cancel is physical); the field keeps the text
 * direction.
 */
@Composable
internal fun MessageBox(
    text: String,
    onText: (String) -> Unit,
    placeholder: String,
    recording: Boolean,
    sendEnabled: Boolean,
    send: () -> Unit,
    recordingBar: @Composable (Modifier) -> Unit,
    mic: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    fieldEnabled: Boolean = true
) {
    val textDirection = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            if (recording) {
                recordingBar(Modifier.weight(1f))
            } else {
                CompositionLocalProvider(LocalLayoutDirection provides textDirection) {
                    MessageField(text, onText, placeholder, Modifier.weight(1f), fieldEnabled)
                }
            }
            if (!recording && text.isNotBlank()) {
                FilledIconButton(
                    send,
                    Modifier.size(RoundButton).semantics { contentDescription = "Send message" },
                    enabled = sendEnabled
                ) {
                    Icon(painterResource(R.drawable.ic_voice_send), null)
                }
            } else {
                mic()
            }
        }
    }
}

/** The shared field: a raised pill with a visible edge, outlined in the accent while focused. */
@Composable
private fun MessageField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier,
    enabled: Boolean
) {
    val colors = MaterialTheme.colorScheme
    OutlinedTextField(
        value,
        onValueChange,
        modifier.heightIn(min = RoundButton),
        enabled = enabled,
        placeholder = { Text(placeholder) },
        minLines = 1,
        maxLines = 4,
        shape = RoundedCornerShape(28.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainerHigh,
            disabledContainerColor = colors.surfaceContainerHigh,
            focusedBorderColor = colors.primary,
            unfocusedBorderColor = colors.outline
        )
    )
}

/** What replaces the field while holding to talk: Cancel, the timer and the live microphone level (0.2.7). */
@Composable
internal fun RecordingBar(
    startedAt: Long?,
    now: Long,
    level: Float,
    owner: Any,
    cancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.heightIn(min = RoundButton),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(cancel) {
            Icon(painterResource(R.drawable.ic_voice_cancel), "Cancel recording")
        }
        Column {
            val elapsed = startedAt?.let { ((now - it) / 1000).coerceAtLeast(0) }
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
            AudioWaveform(if (startedAt == null) 0f else level, "Microphone", Modifier.weight(1f))
        }
    }
}

/** The greyed-out mic of a conversation that offers no voice: a tap says why instead of doing nothing. */
@Composable
internal fun UnavailableMic(explain: () -> Unit) {
    Box(
        Modifier.size(RoundButton)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
            .clickable(onClickLabel = "Explain", role = Role.Button, onClick = explain)
            .semantics { contentDescription = "Voice isn't available here" },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painterResource(R.drawable.ic_voice_mic),
            null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The media-muted hint: a thin line above the box. */
@Composable
internal fun MediaMutedLine(modifier: Modifier = Modifier) {
    Text(
        "Media volume is muted. Use your volume buttons to hear replies.",
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
