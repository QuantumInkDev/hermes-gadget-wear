package dev.quantumink.hermesgadget.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quantumink.hermesgadget.mobile.widgets.phoneSelectionLocked
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.relay.HistoryRole
import kotlinx.coroutines.delay

@Composable
internal fun ConversationPage(
    model: PhoneConversation,
    page: dev.quantumink.hermesgadget.protocol.CatalogPage?,
    connect: () -> Unit,
    record: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    handoff: ((HandoffSource, String) -> Unit)? = null
) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val walkingPreferences = remember(context) {
        dev.quantumink.hermesgadget.client.WalkingPreferences(context)
    }
    val walking by walkingPreferences.enabled.collectAsStateWithLifecycle()
    LaunchedEffect(state.visible, state.speaking) {
        model.refreshMediaVolume()
        while (state.visible && state.speaking) {
            delay(500)
            model.refreshMediaVolume()
        }
    }
    ConversationContent(
        state, page, connect, record, back, model::draft, model::send,
        model::finishRecording, model::cancelRecording, model::stopPlayback,
        { model.cancel() }, { model.cancel(true) }, model::answer, modifier,
        RelayActions.of(model),
        if (walking) WalkingActions(model::replay, model::tellMore) else null,
        { on -> runCatching { walkingPreferences.set(on) } },
        handoff
    )
}

@Composable
internal fun ConversationContent(
    state: PhoneConversationState,
    page: dev.quantumink.hermesgadget.protocol.CatalogPage?,
    connect: () -> Unit,
    record: () -> Unit,
    back: () -> Unit,
    draft: (String) -> Unit,
    send: () -> Unit,
    finish: () -> Unit,
    cancelRecording: () -> Unit,
    stopVoice: () -> Unit,
    cancelTurn: () -> Unit,
    newSession: () -> Unit,
    answer: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    relayActions: RelayActions = RelayActions.NONE,
    walking: WalkingActions? = null,
    setWalking: ((Boolean) -> Unit)? = null,
    handoff: ((HandoffSource, String) -> Unit)? = null
) {
    val conversation = state.connection.conversation
    val listening = conversation.mode == ConversationMode.LISTENING
    val paired = state.connection.status == ConnectionStatus.PAIRED
    var details by remember(state.profile?.endpoint?.url) { mutableStateOf(false) }
    // Captured when Hand off is tapped: later replies or callbacks never change what the owner is choosing from.
    var handoffSnapshot by remember(state.profile?.endpoint?.url) {
        mutableStateOf<Pair<HandoffSource, List<HandoffMessage>>?>(null)
    }
    val visibleMessages = if (handoff == null) emptyList() else AgentHandoff.visible(state)
    var health by remember(state.sessionVersion, state.profile?.endpoint?.url) {
        mutableStateOf(false)
    }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compactKeyboard = keyboard && maxHeight < 160.dp
        Column(Modifier.fillMaxSize()) {
            if (!compactKeyboard) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(back) {
                        Icon(painterResource(R.drawable.ic_back), "Back to profiles")
                    }
                    Text(
                        "Conversation",
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.titleMedium
                    )
                    val profile = state.profile
                    if (handoff != null && profile != null && visibleMessages.isNotEmpty()) {
                        TextButton({
                            handoffSnapshot = HandoffSource(
                                page?.key.orEmpty(),
                                profile.endpoint.url,
                                profile.label.ifBlank { page?.profile?.name.orEmpty() }
                            ) to visibleMessages
                        }, enabled = !phoneSelectionLocked(state)) {
                            Text(stringResource(R.string.handoff_action))
                        }
                    }
                    IconButton({ details = true }) {
                        Icon(painterResource(R.drawable.ic_more), "Connection details")
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val controlsHeight = if (keyboard) maxHeight else maxHeight * .65f
                Column(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            page?.let {
                                DirectoryPortrait(
                                    CatalogRepository.get(
                                        androidx.compose.ui.platform.LocalContext.current
                                    ),
                                    it
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    state.profile?.label.orEmpty(),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    when {
                                        listening -> "Listening"
                                        state.preparingSpeech -> "Preparing voice"
                                        state.speaking -> "Speaking"
                                        conversation.busy -> "Working"
                                        paired -> "Ready to talk"
                                        else -> state.connection.status.name.lowercase()
                                            .replaceFirstChar {
                                                it.uppercase()
                                            }
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        if (state.connection.status == ConnectionStatus.OFFLINE ||
                            state.connection.status == ConnectionStatus.ERROR
                        ) {
                            Text(
                                "Connect to start a private phone conversation.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button({
                                details = true
                            }, enabled = state.profile?.endpoint?.isTls == true) {
                                Text("Connect this phone")
                            }
                            if (state.profile?.endpoint?.isTls !=
                                true
                            ) {
                                Text("Phone conversations require a wss endpoint.")
                            }
                        }
                        if (state.connection.pairingCode.isNotBlank()) {
                            Text("Approve this phone on the selected box:")
                            Text(state.connection.pairingCommand)
                            Text("Pairing code: " + state.connection.pairingCode)
                        }
                        if (state.error.isNotBlank()) {
                            Text(
                                state.error,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (state.connection.error.isNotBlank()) {
                            Text(
                                state.connection.error,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (conversation.status.isNotBlank()) Text(conversation.status)
                        if (conversation.notice.isNotBlank()) Text(conversation.notice)
                        if (conversation.transcript.isNotBlank()) {
                            Text("You said", style = MaterialTheme.typography.labelLarge)
                            Text(conversation.transcript)
                        }
                        if (conversation.reply.isNotBlank()) {
                            Text(
                                speakerName(state.profile?.label, page?.profile?.name),
                                style = MaterialTheme.typography.labelLarge
                            )
                            StructuredReply(
                                conversation,
                                state.profile?.endpoint?.url.orEmpty() + ":" + state.sessionVersion,
                                paired && !listening
                            )
                        }
                        conversation.card?.let {
                            Text(it.title, style = MaterialTheme.typography.titleMedium)
                            Text(it.body)
                        }
                        conversation.picture?.let { picture ->
                            val image = androidx.compose.runtime.remember(picture) {
                                android.graphics.Bitmap.createBitmap(
                                    picture.argb(),
                                    picture.width,
                                    picture.height,
                                    android.graphics.Bitmap.Config.ARGB_8888
                                )
                            }
                            androidx.compose.foundation.Image(
                                image.asImageBitmap(),
                                "Profile response image",
                                Modifier.fillMaxWidth().heightIn(max = 320.dp)
                            )
                        }
                        conversation.prompt?.let { prompt ->
                            Text(prompt.title, style = MaterialTheme.typography.titleMedium)
                            Text(prompt.text)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button({
                                    answer(prompt.id, true)
                                }, enabled = conversation.canAnswer) { Text("Approve") }
                                Button({
                                    answer(prompt.id, false)
                                }, enabled = conversation.canAnswer) { Text("Decline") }
                            }
                        }

                        if (state.profile?.endpoint?.isTls == true) {
                            RelaySection(
                                state.relay,
                                state.relayRequested,
                                relayActions,
                                speaker = speakerName(state.profile.label, page?.profile?.name)
                            )
                        }

                        if (
                            !state.relay.relayOwnsComposer &&
                            paired &&
                            conversation.reply.isBlank() &&
                            conversation.transcript.isBlank() &&
                            !conversation.busy && !listening
                        ) {
                            Text(
                                "What would you like to work on?",
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Text(
                                "Hold to talk, or write a message below.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        if (state.relay.relayOwnsComposer) {
                            RelayComposer(
                                state,
                                relayActions.draft,
                                send,
                                Modifier.heightIn(
                                    max = controlsHeight
                                ).verticalScroll(rememberScrollState()),
                                speaker = speakerName(state.profile?.label, page?.profile?.name),
                                voice = RelayVoiceControls(
                                    record,
                                    finish,
                                    cancelRecording,
                                    {
                                        stopVoice()
                                        relayActions.stopSpeech()
                                    },
                                    relayActions.clearVoiceNotes
                                )
                            )
                        } else {
                            ConversationControls(
                                state, draft, send, record, finish, cancelRecording,
                                stopVoice, cancelTurn, keyboard,
                                Modifier.heightIn(
                                    max = controlsHeight
                                ).verticalScroll(rememberScrollState()),
                                walking,
                                connect
                            )
                        }
                    }
                }
            }
        }
    }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text("Phone connection") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TextButton({
                        details = false
                        health = true
                    }) { Text("Connection health") }
                    Text(
                        dev.quantumink.hermesgadget.client.ConnectionHealth.summary(
                            state.connection.diagnostics
                        )
                    )
                    Text(state.profile?.endpoint?.url.orEmpty())
                    Text(
                        "Phone pairing is separate from the watch. " +
                            "Audio and the phone connection stop when you leave this screen " +
                            "or lock the phone."
                    )
                    Text(
                        "Server voice is the default. " +
                            "Optional phone and watch speech is set in Speech providers."
                    )
                    setWalking?.let { change ->
                        SettingsToggle(
                            androidx.compose.ui.res.stringResource(R.string.walking_mode),
                            walking != null,
                            true,
                            change
                        )
                    }
                    TextButton({
                        newSession()
                        details = false
                    }, enabled = paired && !listening) { Text("New session") }
                }
            },
            confirmButton = {
                if (state.connection.status in
                    setOf(ConnectionStatus.OFFLINE, ConnectionStatus.ERROR)
                ) {
                    Button(
                        {
                            details = false
                            connect()
                        },
                        enabled =
                        state.profile?.endpoint?.isTls == true
                    ) {
                        Text("Connect this phone")
                    }
                }
            },
            dismissButton = { TextButton({ details = false }) { Text("Close") } }
        )
    }
    handoffSnapshot?.let { (source, messages) ->
        val locked = phoneSelectionLocked(state)
        HandoffPicker(messages, locked, { handoffSnapshot = null }) { chosen ->
            handoffSnapshot = null
            handoff?.invoke(source, AgentHandoff.text(source.label, messages, chosen))
        }
    }
    if (health) {
        androidx.compose.runtime.key(state.sessionVersion, state.profile?.endpoint?.url) {
            ConnectionHealthDialog(
                state.connection.diagnostics,
                state.speaking,
                state.preparingSpeech,
                shareAllowed = connectionReportShareAllowed(state),
                close = { health = false }
            )
        }
    }
}

/** Picks which captured messages a handoff carries; the default is the last question and the last reply. */
@Composable
private fun HandoffPicker(
    messages: List<HandoffMessage>,
    locked: Boolean,
    dismiss: () -> Unit,
    review: (Set<Int>) -> Unit
) {
    var chosen by remember(messages) { mutableStateOf(AgentHandoff.defaultSelection(messages)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.handoff_pick_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.handoff_pick_intro))
                messages.forEachIndexed { index, message ->
                    val checked = index in chosen
                    Row(
                        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                            chosen = if (it) chosen + index else chosen - index
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked, null)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(
                                stringResource(
                                    if (message.role == HistoryRole.USER) {
                                        R.string.handoff_role_user
                                    } else {
                                        R.string.handoff_role_assistant
                                    }
                                ),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(message.text, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (chosen.isEmpty()) Text(stringResource(R.string.handoff_pick_none))
                if (locked) Text(stringResource(R.string.handoff_locked))
            }
        },
        confirmButton = {
            Button({ review(chosen) }, enabled = chosen.isNotEmpty() && !locked) {
                Text(stringResource(R.string.handoff_review))
            }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.handoff_cancel)) } }
    )
}
