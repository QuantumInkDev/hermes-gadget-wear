package dev.quantumink.hermesgadget.mobile

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.quantumink.hermesgadget.mobile.chat.ActivityStrip
import dev.quantumink.hermesgadget.mobile.chat.AnsweredLine
import dev.quantumink.hermesgadget.mobile.chat.ApprovalCard
import dev.quantumink.hermesgadget.mobile.chat.BotBubble
import dev.quantumink.hermesgadget.mobile.chat.ChatActions
import dev.quantumink.hermesgadget.mobile.chat.ChatScreen
import dev.quantumink.hermesgadget.mobile.chat.ChatThread
import dev.quantumink.hermesgadget.mobile.chat.EmptyChat
import dev.quantumink.hermesgadget.mobile.chat.InfoBanner
import dev.quantumink.hermesgadget.mobile.chat.LoadingLine
import dev.quantumink.hermesgadget.mobile.chat.MyBubble
import dev.quantumink.hermesgadget.mobile.chat.OutboxStatus
import dev.quantumink.hermesgadget.mobile.chat.PairingCard
import dev.quantumink.hermesgadget.mobile.chat.PendingDeletes
import dev.quantumink.hermesgadget.mobile.chat.TaskChip
import dev.quantumink.hermesgadget.mobile.chat.ThreadRow
import dev.quantumink.hermesgadget.mobile.chat.phoneCopyRows
import dev.quantumink.hermesgadget.mobile.chat.previousProfileTurns
import dev.quantumink.hermesgadget.mobile.chat.quickChatRows
import dev.quantumink.hermesgadget.mobile.chat.relayThread
import dev.quantumink.hermesgadget.mobile.chat.savedRows
import dev.quantumink.hermesgadget.mobile.chat.taskCountText
import dev.quantumink.hermesgadget.mobile.chat.uniqueKeys
import dev.quantumink.hermesgadget.mobile.chat.WorkingBubble
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Picture
import dev.quantumink.hermesgadget.protocol.relay.HistoryRole
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        openSpeechSettings,
        model.pendingDeletes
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
    openSpeechSettings: () -> Unit = {},
    pendingDeletes: PendingDeletes? = null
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
        openSpeechSettings,
        pendingDeletes
    ) { bodyModifier ->
        ChatBody(
            state, page, connect, record, draft, send, finish, cancelRecording, stopVoice, cancelTurn,
            answer, relayActions, walking, bodyModifier
        )
    }
}

/**
 * The chat itself: one thread (Quick chat, a saved conversation, or a read-only phone copy) above one message box.
 * The shell supplies the top bar and banner.
 */
@Composable
private fun ChatBody(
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
    val relay = state.relay
    val listening = conversation.mode == ConversationMode.LISTENING
    val paired = state.connection.status == ConnectionStatus.PAIRED
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val speaker = speakerName(state.profile?.label, page?.profile?.name)
    val retained = relay.retainedSelected
    val saved = relay.relayOwnsComposer && retained == null
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val explain: (String) -> Unit = { text ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }
    val relayStop = {
        stopVoice()
        relayActions.stopSpeech()
    }
    val history = when {
        retained != null -> remember(retained) { phoneCopyRows(retained.messages) }
        saved -> remember(relay.transcript, relay.turns) { savedRows(relayThread(relay.transcript, relay.turns)) }
        else -> remember(state.visitTurns, conversation, state.typedEcho) { quickChatRows(state.visitTurns, conversation, state.typedEcho) }
    }
    val rows = uniqueKeys(
        history +
            listOfNotNull(
                conversation.prompt?.let { ThreadRow.Approval(it, conversation.canAnswer) },
                state.connection.pairingCode.takeIf { it.isNotBlank() }?.let {
                    ThreadRow.Pairing(it, state.connection.pairingCommand)
                }
            )
    )
    val attaching = relay.phase == RelayPhase.ATTACHING
    BoxWithConstraints(modifier) {
        val controlsHeight = if (keyboard) maxHeight else maxHeight * .65f
        Column(Modifier.fillMaxSize()) {
            if (saved) {
                // The refresh-owed notice is a banner in the shell's one banner slot (chatBanner).
                if (relay.phase == RelayPhase.SELECTED || attaching) {
                    taskCountText(relay.tasksWorking, relay.tasksNeedInput)?.let { TaskChip(it) }
                }
                if (attaching && rows.isNotEmpty()) LoadingLine()
            }
            retained?.let {
                InfoBanner(
                    "Phone copy · read only",
                    "Close",
                    relayActions.closeRetained,
                    detail = if (it.complete) {
                        "Complete at last listing; read only."
                    } else {
                        "Retained fragment; incomplete history."
                    },
                    icon = R.drawable.ic_conversations
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    rows.isNotEmpty() -> ChatThread(rows, speaker, Modifier.fillMaxSize()) { row ->
                        ThreadRowView(row, state, speaker, answer, relayActions, walking, explain)
                    }
                    saved && attaching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        LoadingLine()
                    }
                    saved && relay.phase == RelayPhase.SELECTED -> EmptyChat()
                    retained == null && !saved && paired && !conversation.busy && !listening -> EmptyChat(
                        hint = "Hold to talk, or write a message below.",
                        resume = relay.resumable?.let { item ->
                            ("Continue " + (item.title ?: "Untitled")) to { relayActions.select(item.id) }
                        }
                    )
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                val composer = Modifier.heightIn(max = controlsHeight).verticalScroll(rememberScrollState())
                when {
                    // A phone copy is read only: no message box, but a reply still speaking can always be stopped.
                    retained != null -> {
                        val speaking = state.speaking || state.preparingSpeech || relay.voice.speaking
                        Column(
                            composer.fillMaxWidth().padding(horizontal = 12.dp)
                                .padding(vertical = if (speaking) 10.dp else 0.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) { ActivityStrip(state, speaking, relayStop) }
                    }
                    saved -> Column {
                        val earlier = previousProfileTurns(relay.turns)
                        if (earlier.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "From an earlier profile",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                // The same action as the turn list's Stop tracking: earlier-profile turns can only be cleared.
                                TextButton(
                                    { earlier.filter { it.canAbandon }.forEach { relayActions.abandon(it.requestId) } },
                                    Modifier.heightIn(min = 48.dp),
                                    enabled = earlier.any { it.canAbandon }
                                ) { Text("Clear") }
                            }
                        }
                        RelayComposer(
                            state,
                            relayActions.draft,
                            send,
                            composer,
                            speaker = speaker,
                            voice = RelayVoiceControls(
                                record,
                                finish,
                                cancelRecording,
                                relayStop,
                                relayActions.clearVoiceNotes
                            ),
                            explain = explain
                        )
                    }
                    else -> ConversationControls(
                        state, draft, send, record, finish, cancelRecording,
                        stopVoice, cancelTurn, keyboard,
                        composer,
                        walking,
                        connect,
                        speaker
                    )
                }
            }
        }
    }
}

/** One row of the thread as bubbles and cards. */
@Composable
private fun ThreadRowView(
    row: ThreadRow,
    state: PhoneConversationState,
    speaker: String,
    answer: (String, Boolean) -> Unit,
    relayActions: RelayActions,
    walking: WalkingActions?,
    explain: (String) -> Unit
) {
    val conversation = state.connection.conversation
    val listening = conversation.mode == ConversationMode.LISTENING
    val paired = state.connection.status == ConnectionStatus.PAIRED
    val profileKey = state.profile?.endpoint?.url.orEmpty() + ":" + state.sessionVersion
    when (row) {
        is ThreadRow.Mine -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MyBubble(row.text)
            if (row.turn != null && row.status != null) {
                OutboxStatus(row.turn, row.status, relayActions.check, relayActions.resend, relayActions.abandon)
            } else if (row.answered) {
                AnsweredLine()
            }
        }
        is ThreadRow.QuickReply -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BotBubble(speaker) {
                // Archived replies are settled: their actions stay available. The live one pauses as it did in 0.2.7.
                if (row.showText) StructuredReply(row.state, profileKey, !row.live || (paired && !listening), actionsBelow = true)
                row.card?.let {
                    Text(it.title, style = MaterialTheme.typography.titleMedium)
                    Text(it.body)
                }
                row.picture?.let { ResponsePicture(it) }
            }
            if (row.live && walking != null) {
                val idle = state.visible && !conversation.busy && !listening
                TextButton(walking.replay, Modifier.heightIn(min = 48.dp), enabled = idle && state.replayReady) {
                    Text(stringResource(R.string.walking_replay))
                }
            }
        }
        is ThreadRow.Working -> WorkingBubble(speaker)
        is ThreadRow.SavedReply -> BotBubble(speaker) {
            val reply = remember(row.line.id, row.line.text) { ConversationState(reply = row.line.text) }
            StructuredReply(reply, "line:" + row.line.id, true, actionsBelow = true)
        }
        is ThreadRow.CopyReply -> BotBubble(speaker) {
            val reply = remember(row.key, row.text) { ConversationState(reply = row.text) }
            StructuredReply(reply, "copy:" + row.key, true, actionsBelow = true)
        }
        is ThreadRow.Approval -> ApprovalCard(row.prompt, row.canAnswer, answer)
        is ThreadRow.Pairing -> PairingCard(row.code, row.command, { copied ->
            explain(if (copied) "Copied" else "Clipboard unavailable. The command is still on screen.")
        })
    }
}

@Composable
private fun ResponsePicture(picture: Picture) {
    val image = remember(picture) {
        android.graphics.Bitmap.createBitmap(
            picture.argb(),
            picture.width,
            picture.height,
            android.graphics.Bitmap.Config.ARGB_8888
        )
    }
    Image(
        image.asImageBitmap(),
        "Profile response image",
        Modifier.fillMaxWidth().heightIn(max = 320.dp)
    )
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
