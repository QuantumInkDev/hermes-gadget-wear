package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.mobile.RelayActions
import dev.quantumink.hermesgadget.mobile.metadataEditAllowed
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.DeleteBlock
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase

/** What the menu can do right now; the screen decides, the menu only shows it. */
internal class ChatMenuState(
    val canStartConversation: Boolean,
    val handoffShown: Boolean,
    val handoffEnabled: Boolean,
    val walking: Boolean?,
    val canStartOver: Boolean
) {
    companion object {
        fun of(
            state: PhoneConversationState,
            handoffShown: Boolean,
            handoffEnabled: Boolean,
            walking: Boolean?
        ): ChatMenuState {
            val relay = state.relay
            val listening = state.connection.conversation.mode == ConversationMode.LISTENING
            return ChatMenuState(
                canStartConversation = (relay.phase == RelayPhase.READY || relay.phase == RelayPhase.SELECTED) &&
                    relay.pendingCreate == null,
                handoffShown = handoffShown,
                handoffEnabled = handoffEnabled,
                walking = walking,
                canStartOver = state.connection.status == ConnectionStatus.PAIRED && !listening
            )
        }
    }
}

@Composable
internal fun ChatMenuButton(
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    state: PhoneConversationState,
    menu: ChatMenuState,
    setWalking: ((Boolean) -> Unit)?,
    relayActions: RelayActions,
    newSession: () -> Unit,
    newConversation: () -> Unit,
    handoff: () -> Unit,
    rename: () -> Unit,
    connection: () -> Unit,
    /** Ids in the Undo window: already being deleted. */
    hidden: Set<String> = emptySet(),
    delete: (ConversationItem) -> Unit = {}
) {
    val relay = state.relay
    val selected = relay.selected
    val close = { setExpanded(false) }
    IconButton({ setExpanded(true) }) {
        Icon(painterResource(R.drawable.ic_more), "More options")
    }
    DropdownMenu(expanded, { setExpanded(false) }) {
        DropdownMenuItem(
            text = { Text("New conversation") },
            onClick = { close(); newConversation() },
            enabled = menu.canStartConversation
        )
        if (menu.handoffShown) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.handoff_action) + "…") },
                onClick = { close(); handoff() },
                enabled = menu.handoffEnabled
            )
        }
        if (setWalking != null && menu.walking != null) {
            val on = menu.walking
            DropdownMenuItem(
                text = { Text(stringResource(R.string.walking_mode)) },
                onClick = { close(); setWalking(!on) },
                trailingIcon = { Switch(on, null) },
                modifier = Modifier.semantics { stateDescription = if (on) "On" else "Off" }
            )
        }
        if (selected != null) {
            // Not while it is in its own delete Undo window (the chat's Delete leaves it first; this is the guard).
            val allowed = metadataEditAllowed(selected, relay) && selected.id !in hidden
            DropdownMenuItem(
                text = { Text("Rename") },
                onClick = { close(); rename() },
                enabled = allowed
            )
            DropdownMenuItem(
                text = { Text(if (selected.bookmarked) "Remove bookmark" else "Bookmark") },
                onClick = { close(); relayActions.editMetadata(selected.id, null, !selected.bookmarked) },
                enabled = allowed
            )
            // Starts the same Undo window as the list, after leaving the conversation (ChatScreen).
            DeleteMenuItem(if (selected.id in hidden) DeleteBlock.UNAVAILABLE else selected.deleteBlock) {
                close()
                delete(selected)
            }
        }
        DropdownMenuItem(
            text = { Text("Clear finished") },
            onClick = { close(); relayActions.clearSettled() },
            enabled = relay.turns.isNotEmpty()
        )
        DropdownMenuItem(
            text = { Text("Leave conversation") },
            onClick = { close(); relayActions.leave() },
            enabled = selected != null
        )
        DropdownMenuItem(
            text = { Text("Start over") },
            onClick = { close(); newSession() },
            enabled = menu.canStartOver
        )
        DropdownMenuItem(
            text = { Text("Connection & health") },
            onClick = { close(); connection() }
        )
    }
}

/** The optional name asked before a new saved conversation is created. */
@Composable
internal fun NewConversationDialog(create: (String) -> Unit, dismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("New conversation") },
        text = {
            OutlinedTextField(
                title,
                { title = it.take(120) },
                label = { Text("New conversation name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button({
                create(title)
                dismiss()
            }) { Text("Start a new conversation") }
        },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun RenameDialog(
    initial: String,
    rename: (String) -> Unit,
    dismiss: () -> Unit
) {
    var title by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Rename") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    title,
                    { title = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("New name") },
                    maxLines = 2
                )
                Text(
                    "Hermes validates this name. The returned stored name appears after confirmation.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button({
                rename(title)
                dismiss()
            }, enabled = title.isNotBlank()) { Text("Request rename") }
        },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } }
    )
}
