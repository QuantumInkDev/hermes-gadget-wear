package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView

/** Your bubbles lean right with a tight bottom corner; the bot's lean left. */
private val MineShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 6.dp, bottomStart = 22.dp)
private val BotShape = RoundedCornerShape(topStart = 6.dp, topEnd = 22.dp, bottomEnd = 22.dp, bottomStart = 22.dp)

/** Your message: right-aligned, in the accent container. TalkBack reads it as one item, "You: …". */
@Composable
internal fun MyBubble(text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(start = 48.dp), horizontalArrangement = Arrangement.End) {
        Surface(
            Modifier.weight(1f, fill = false).semantics(mergeDescendants = true) {
                contentDescription = "You: $text"
            },
            shape = MineShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ) {
            Text(
                text,
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

/**
 * The bot's message: left-aligned with its name, in the raised surface. The name and the reply merge into one item, so
 * TalkBack reads "<bot>, …"; the reply's own buttons stay separate.
 */
@Composable
internal fun BotBubble(
    name: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Row(modifier.fillMaxWidth().padding(end = 24.dp)) {
        Surface(
            Modifier.weight(1f, fill = false),
            shape = BotShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                content()
            }
        }
    }
}

/** Where the bot's reply will appear, while the turn is still working on it. */
@Composable
internal fun WorkingBubble(name: String, modifier: Modifier = Modifier) {
    BotBubble(name, modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                Modifier.size(16.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp
            )
            Text("Working…", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The small check under the newest of your messages that the saved transcript shows was answered. */
@Composable
internal fun AnsweredLine(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painterResource(R.drawable.ic_check),
            null,
            Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text(
            "Answered",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

internal fun TurnAction.label(): String = when (this) {
    TurnAction.CHECK -> "Check"
    TurnAction.SEND_AGAIN -> "Send again"
    TurnAction.STOP_TRACKING -> "Stop tracking"
    TurnAction.CLEAR -> "Clear"
}

/** The status line under one of this phone's turns, with today's actions as small text buttons. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OutboxStatus(
    turn: TurnView,
    status: BubbleStatus,
    check: (String) -> Unit,
    resend: (String) -> Unit,
    abandon: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Text(
            status.text,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (status.actions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.End) {
                status.actions.forEach { action ->
                    TextButton(
                        {
                            when (action) {
                                TurnAction.CHECK -> check(turn.requestId)
                                TurnAction.SEND_AGAIN -> resend(turn.requestId)
                                TurnAction.STOP_TRACKING, TurnAction.CLEAR -> abandon(turn.requestId)
                            }
                        },
                        Modifier.heightIn(min = 48.dp)
                    ) { Text(action.label()) }
                }
            }
        }
    }
}
