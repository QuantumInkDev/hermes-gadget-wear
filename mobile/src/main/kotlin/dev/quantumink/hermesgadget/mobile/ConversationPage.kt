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
import dev.quantumink.hermesgadget.mobile.chat.ChatActions
import dev.quantumink.hermesgadget.mobile.chat.ChatScreen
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
    handoff: ((HandoffSource, String) -> Unit)? = null,
    openSpeechSettings: () -> Unit = {}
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
        handoff,
        openSpeechSettings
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
    handoff: ((HandoffSource, String) -> Unit)? = null,
    openSpeechSettings: () -> Unit = {}
) {
    ChatScreen(
        state,
        page,
        ChatActions(
            connect, back, newSession, record, finish, cancelRecording, stopVoice, cancelTurn, draft, send,
            answer
        ),
        relayActions,
        walking,
        setWalking,
        handoff,
        openSpeechSettings
    ) { bodyModifier ->
        ConversationBody(
            state, page, connect, record, draft, send, finish, cancelRecording, stopVoice, cancelTurn,
            answer, relayActions, walking, bodyModifier
        )
    }
}

/** Today's content column: transcript, reply, the Relay section and the composer. The shell supplies the chrome. */
@Composable
private fun ConversationBody(
    state: PhoneConversationState,
    page: dev.quantumink.hermesgadget.protocol.CatalogPage?,
    connect: () -> Unit,
    record: () -> Unit,
    draft: (String) -> Unit,
    send: () -> Unit,
    finish: () -> Unit,
    cancelRecording: () -> Unit,
    stopVoice: () -> Unit,
    cancelTurn: () -> Unit,
    answer: (String, Boolean) -> Unit,
    relayActions: RelayActions,
    walking: WalkingActions?,
    modifier: Modifier
) {
    val conversation = state.connection.conversation
    val listening = conversation.mode == ConversationMode.LISTENING
    val paired = state.connection.status == ConnectionStatus.PAIRED
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(modifier) {
        val controlsHeight = if (keyboard) maxHeight else maxHeight * .65f
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (conversation.status.isNotBlank()) Text(conversation.status)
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

/** Picks which captured messages a handoff carries; the default is the last question and the last reply. */
@Composable
internal fun HandoffPicker(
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
