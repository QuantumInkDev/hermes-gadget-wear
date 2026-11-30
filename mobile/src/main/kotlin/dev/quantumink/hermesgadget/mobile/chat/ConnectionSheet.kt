package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.client.ConnectionHealth
import dev.quantumink.hermesgadget.mobile.ConnectionHealthContent
import dev.quantumink.hermesgadget.mobile.ConnectionReportActions
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.connectionReportShareAllowed
import dev.quantumink.hermesgadget.protocol.ConnectionStatus

/** One line for the profile page's status chip. */
internal fun connectionChipText(state: PhoneConversationState): String = when (state.connection.status) {
    ConnectionStatus.PAIRED -> "Ready"
    ConnectionStatus.OFFLINE, ConnectionStatus.ERROR -> "Offline"
    ConnectionStatus.RETRYING -> "Reconnecting…"
    else -> "Connecting…"
}

internal fun connectionStatusText(state: PhoneConversationState): String = when (state.connection.status) {
    ConnectionStatus.PAIRED -> "Ready · paired for this connection"
    ConnectionStatus.OFFLINE, ConnectionStatus.ERROR -> "Offline"
    ConnectionStatus.PAIRING -> "Waiting for pairing approval"
    ConnectionStatus.RETRYING -> "Reconnecting…"
    ConnectionStatus.CONNECTING -> "Connecting…"
}

/** Status, endpoint, connect, pairing, details, report and the footnote, in that order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConnectionSheet(
    state: PhoneConversationState,
    connect: () -> Unit,
    dismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        // A new session or profile starts a fresh report preview, as the old dialog did.
        key(state.sessionVersion, state.profile?.endpoint?.url) {
            var details by remember { mutableStateOf(false) }
            val offline = state.connection.status == ConnectionStatus.OFFLINE ||
                state.connection.status == ConnectionStatus.ERROR
            val tls = state.profile?.endpoint?.isTls == true
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Connection & health",
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge
                    )
                    TextButton(dismiss) { Text("Close") }
                }
                Text(connectionStatusText(state), style = MaterialTheme.typography.titleMedium)
                Text(ConnectionHealth.summary(state.connection.diagnostics))
                Text(state.profile?.endpoint?.url.orEmpty())
                if (offline) {
                    Button({
                        dismiss()
                        connect()
                    }, enabled = tls) {
                        Text(if (state.connection.status == ConnectionStatus.ERROR) "Reconnect" else "Connect this phone")
                    }
                    if (!tls) Text("Phone conversations require a wss endpoint.")
                }
                if (state.connection.pairingCode.isNotBlank()) {
                    Text("Approve this phone on the selected box:")
                    Text(state.connection.pairingCommand)
                    Text("Pairing code: " + state.connection.pairingCode)
                }
                TextButton({ details = !details }) { Text(if (details) "Hide details" else "Details") }
                if (details) {
                    ConnectionHealthContent(
                        state.connection.diagnostics,
                        state.speaking,
                        state.preparingSpeech,
                        connectionReportShareAllowed(state),
                        showReport = false
                    )
                }
                Text(
                    "Share a report",
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium
                )
                ConnectionReportActions(state.connection.diagnostics, connectionReportShareAllowed(state))
                Text(
                    "This phone only. Phone pairing is separate from the watch. " +
                        "Audio and the phone connection stop when you leave this screen or lock the phone " +
                        "(the connection stays a few seconds longer while deletes finish).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
