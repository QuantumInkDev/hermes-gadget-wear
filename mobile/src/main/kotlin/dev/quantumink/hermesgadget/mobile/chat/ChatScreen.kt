package dev.quantumink.hermesgadget.mobile.chat

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.AgentHandoff
import dev.quantumink.hermesgadget.mobile.HandoffMessage
import dev.quantumink.hermesgadget.mobile.HandoffPicker
import dev.quantumink.hermesgadget.mobile.HandoffSource
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.RelayActions
import dev.quantumink.hermesgadget.mobile.RelayReview
import dev.quantumink.hermesgadget.mobile.WalkingActions
import dev.quantumink.hermesgadget.mobile.speakerName
import dev.quantumink.hermesgadget.mobile.widgets.phoneSelectionLocked
import dev.quantumink.hermesgadget.protocol.CatalogPage
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.MetadataIntent

/** Where the chat shell is. Conversations and the profile page sit under the chat: the connection stays up. */
internal enum class ChatRoute { CHAT, CONVERSATIONS, PROFILE }

/** The chat's deliberate actions, bundled so the shell passes one thing down. */
internal class ChatActions(
    val connect: () -> Unit,
    val back: () -> Unit,
    val newSession: () -> Unit,
    val record: () -> Unit,
    val finish: () -> Unit,
    val cancelRecording: () -> Unit,
    val stopVoice: () -> Unit,
    val cancelTurn: () -> Unit,
    val draft: (String) -> Unit,
    val send: () -> Unit,
    val answer: (String, Boolean) -> Unit
)

/** The chat shell: top bar, banner slot, the chat body, and the pages and sheet that open from it. */
@Composable
internal fun ChatScreen(
    state: PhoneConversationState,
    page: CatalogPage?,
    actions: ChatActions,
    relayActions: RelayActions,
    walking: WalkingActions?,
    setWalking: ((Boolean) -> Unit)?,
    handoff: ((HandoffSource, String) -> Unit)?,
    openSpeechSettings: () -> Unit,
    /** The model's Undo window; previews and tests without a model get one that lives with this screen. */
    pendingDeletes: PendingDeletes? = null,
    chatBody: @Composable (Modifier) -> Unit
) {
    val owner = state.profile?.endpoint?.url
    val deletes = pendingDeletes ?: remember { PendingDeletes(SystemClock::elapsedRealtime) }
    val hidden by deletes.hidden.collectAsState()
    val undoHost = remember(owner) { SnackbarHostState() }
    // Titles of rows deleted on this visit, so a delete that comes back without its row can be named. Memory only.
    val knownTitles = remember(owner) { mutableStateMapOf<String, String?>() }
    val context = LocalContext.current
    // Every delete starts here: the rows hide at once and nothing is sent until the Undo window ends.
    val startDelete = { items: List<ConversationItem> ->
        if (items.isNotEmpty()) {
            if (knownTitles.size > 64) knownTitles.clear()
            items.forEach { knownTitles[it.id] = it.title }
            deletes.start(
                items.map { it.id },
                items.map { it.title },
                undoWindowMsFor(context),
                relayActions.deleteConversations
            )
        }
    }
    // A failed delete's fix is a delete too: the same Undo window, and only its end sends it (a fresh delete with the
    // refreshed revision, or the same request again).
    val startDeleteAgain = { intent: MetadataIntent, fix: DeleteFix, title: String? ->
        val id = intent.conversationId.value
        if (title != null) knownTitles[id] = title
        deletes.start(
            listOf(id),
            listOf(title),
            undoWindowMsFor(context),
            deleteAgainSend(fix, intent.requestId.value, relayActions.deleteAgain, relayActions.retryMetadata)
        )
    }
    var route by rememberSaveable(owner) { mutableStateOf(ChatRoute.CHAT) }
    var sheet by remember(owner) { mutableStateOf(false) }
    var menuOpen by remember(owner) { mutableStateOf(false) }
    var newConversation by remember(owner) { mutableStateOf(false) }
    var rename by remember(owner) { mutableStateOf(false) }
    var review by remember(owner) { mutableStateOf(false) }
    var bannerDetail by remember(owner) { mutableStateOf(false) }
    // Captured when Hand off is tapped: later replies or callbacks never change what the owner is choosing from.
    var handoffSnapshot by remember(owner) {
        mutableStateOf<Pair<HandoffSource, List<HandoffMessage>>?>(null)
    }
    val visibleMessages = if (handoff == null) emptyList() else AgentHandoff.visible(state)
    val handoffShown = handoff != null
    val handoffEnabled = state.profile != null && visibleMessages.isNotEmpty() && !phoneSelectionLocked(state)
    val startHandoff = {
        val profile = state.profile
        if (profile != null && visibleMessages.isNotEmpty()) {
            handoffSnapshot = HandoffSource(
                page?.key.orEmpty(),
                profile.endpoint.url,
                profile.label.ifBlank { page?.profile?.name.orEmpty() }
            ) to visibleMessages
        }
    }
    val menu = ChatMenuState.of(state, handoffShown, handoffEnabled, if (setWalking != null) walking != null else null)
    // A failed delete being deleted again is in its Undo window: not counted as failed meanwhile.
    val banner = chatBanner(
        state,
        failedDeleteCount(state.relay.metadataIntents.filterNot { it.conversationId.value in hidden })
    )
    val status = chatStatusLine(state)
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val runBannerAction = { action: BannerAction ->
        when (action) {
            BannerAction.REVIEW -> review = true
            BannerAction.ALLOW_AGAIN -> relayActions.reauthorize()
            BannerAction.CONNECT -> actions.connect()
            BannerAction.CHECK_AGAIN, BannerAction.SAVE_AGAIN -> relayActions.retryStorage()
            BannerAction.REFRESH -> {
                // Retry refresh: the same deliberate select of the open conversation as before.
                state.relay.selected?.id?.let(relayActions.select)
                Unit
            }
            BannerAction.SHOW -> {
                route = ChatRoute.CONVERSATIONS
                relayActions.acknowledgeDeletesNotSent()
            }
        }
    }

    // Sheet first, then pages: each back step goes one level up, and the chat itself still goes to Profiles.
    BackHandler(route != ChatRoute.CHAT) { route = ChatRoute.CHAT }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactKeyboard = keyboard && maxHeight < 160.dp
        when (route) {
            ChatRoute.CHAT -> Column(Modifier.fillMaxSize()) {
                if (!compactKeyboard) {
                    ChatTopBar(
                        state,
                        page,
                        status,
                        back = actions.back,
                        openProfile = { route = ChatRoute.PROFILE },
                        openConversations = { route = ChatRoute.CONVERSATIONS },
                        openConnection = { sheet = true },
                        menu = {
                            ChatMenuButton(
                                menuOpen,
                                { menuOpen = it },
                                state,
                                menu,
                                setWalking,
                                relayActions,
                                actions.newSession,
                                newConversation = { newConversation = true },
                                handoff = startHandoff,
                                rename = { rename = true },
                                connection = { sheet = true },
                                hidden = hidden,
                                delete = { selected ->
                                    // Leaves the conversation first, back to Quick chat, then starts the Undo window.
                                    // Undo only brings the row back; it never re-enters the conversation.
                                    relayActions.leave()
                                    startDelete(listOf(selected))
                                }
                            )
                        }
                    )
                    BannerSlot(banner, onAction = runBannerAction, onOpen = {
                        if (banner?.kind == BannerKind.PROFILE_CHANGED) review = true else bannerDetail = true
                    })
                }
                chatBody(Modifier.weight(1f))
            }
            ChatRoute.CONVERSATIONS -> ConversationsPage(
                state,
                relayActions,
                deletes,
                undoHost,
                speakerName(state.profile?.label, page?.profile?.name),
                knownTitles,
                canStartConversation = menu.canStartConversation,
                back = { route = ChatRoute.CHAT },
                openChat = { route = ChatRoute.CHAT },
                newConversation = { newConversation = true },
                startDelete = startDelete,
                startDeleteAgain = startDeleteAgain
            )
            ChatRoute.PROFILE -> ProfilePage(
                state,
                page,
                actions,
                relayActions,
                walking = walking != null,
                setWalking = setWalking,
                handoffShown = handoffShown,
                handoffEnabled = handoffEnabled,
                canStartConversation = menu.canStartConversation,
                openChat = { route = ChatRoute.CHAT },
                newConversation = { newConversation = true },
                handoff = startHandoff,
                openSpeechSettings = openSpeechSettings,
                openConnection = { sheet = true },
                modifier = Modifier.fillMaxSize()
            )
        }
        // The Undo bar outlives page changes; the Conversations page shows it in its own scaffold, above its button.
        if (route != ChatRoute.CONVERSATIONS) UndoSnackbarHost(undoHost, Modifier.align(Alignment.BottomCenter))
    }
    UndoDeletesEffect(deletes, undoHost)

    if (sheet) ConnectionSheet(state, actions.connect) { sheet = false }
    if (newConversation) NewConversationDialog(relayActions.create) { newConversation = false }
    state.relay.selected?.let { selected ->
        if (rename) {
            RenameDialog(selected.title.orEmpty(), { relayActions.editMetadata(selected.id, it, null) }) {
                rename = false
            }
        }
    }
    if (review && banner?.kind == BannerKind.PROFILE_CHANGED) {
        AlertDialog(
            onDismissRequest = { review = false },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) { RelayReview(state.relay, relayActions) }
            },
            confirmButton = { TextButton({ review = false }) { Text("Close") } }
        )
    }
    if (bannerDetail && banner != null && banner.kind != BannerKind.PROFILE_CHANGED) {
        AlertDialog(
            onDismissRequest = { bannerDetail = false },
            text = { Text(banner.text, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                banner.action?.let { action ->
                    TextButton({
                        bannerDetail = false
                        runBannerAction(action)
                    }) { Text(action.label()) }
                }
            },
            dismissButton = { TextButton({ bannerDetail = false }) { Text("Close") } }
        )
    }
    handoffSnapshot?.let { (source, messages) ->
        HandoffPicker(messages, phoneSelectionLocked(state), { handoffSnapshot = null }) { chosen ->
            handoffSnapshot = null
            handoff?.invoke(source, AgentHandoff.text(source.label, messages, chosen))
        }
    }
}
