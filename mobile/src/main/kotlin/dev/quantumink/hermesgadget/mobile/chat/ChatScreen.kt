package dev.quantumink.hermesgadget.mobile.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.AgentHandoff
import dev.quantumink.hermesgadget.mobile.HandoffMessage
import dev.quantumink.hermesgadget.mobile.HandoffPicker
import dev.quantumink.hermesgadget.mobile.HandoffSource
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.mobile.RelayActions
import dev.quantumink.hermesgadget.mobile.RelayReview
import dev.quantumink.hermesgadget.mobile.RelaySection
import dev.quantumink.hermesgadget.mobile.WalkingActions
import dev.quantumink.hermesgadget.mobile.speakerName
import dev.quantumink.hermesgadget.mobile.widgets.phoneSelectionLocked
import dev.quantumink.hermesgadget.protocol.CatalogPage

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
    chatBody: @Composable (Modifier) -> Unit
) {
    val owner = state.profile?.endpoint?.url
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
    val banner = chatBanner(state)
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
            // Task 9 opens the failed deletes from here.
            BannerAction.SHOW -> Unit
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
                                connection = { sheet = true }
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
                speakerName(state.profile?.label, page?.profile?.name),
                back = { route = ChatRoute.CHAT }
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
    }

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

/** Until the saved-conversations list moves here, this page holds today's Relay section. */
@Composable
private fun ConversationsPage(
    state: PhoneConversationState,
    relayActions: RelayActions,
    speaker: String,
    back: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(painterResource(R.drawable.ic_back), "Back to chat") }
            Text(
                "Conversations",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.profile?.endpoint?.isTls == true) {
                RelaySection(state.relay, state.relayRequested, relayActions, speaker = speaker)
            }
        }
    }
}
