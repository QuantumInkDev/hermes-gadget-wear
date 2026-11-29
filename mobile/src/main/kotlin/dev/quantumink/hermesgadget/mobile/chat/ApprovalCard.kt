package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.protocol.Prompt

/**
 * The approval: full width, outlined in the supporting accent, set apart from your bubbles by its border and its two
 * large buttons. Decline is on the left, Approve on the right, with space between them.
 *
 * The buttons stay visible but disabled until [canAnswer]: the stock chat arms a new prompt for a moment so a tap that
 * was already on its way can't answer it (0.2.7 behavior).
 */
@Composable
internal fun ApprovalCard(
    prompt: Prompt,
    canAnswer: Boolean,
    answer: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.secondary)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Needs your OK",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary
            )
            if (prompt.title.isNotBlank()) Text(prompt.title, style = MaterialTheme.typography.titleMedium)
            if (prompt.text.isNotBlank()) Text(prompt.text, style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedButton(
                    { answer(prompt.id, false) },
                    Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = canAnswer
                ) { Text("Decline") }
                Button(
                    { answer(prompt.id, true) },
                    Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = canAnswer
                ) { Text("Approve") }
            }
        }
    }
}
