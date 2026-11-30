package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.CatalogRepository
import dev.quantumink.hermesgadget.mobile.DirectoryPortrait
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.PhoneCopiesControls
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.mobile.RelayActions
import dev.quantumink.hermesgadget.mobile.SettingsToggle
import dev.quantumink.hermesgadget.mobile.WakeControls
import dev.quantumink.hermesgadget.mobile.catalogStatus
import dev.quantumink.hermesgadget.mobile.speakerName
import dev.quantumink.hermesgadget.protocol.CatalogPage
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import kotlinx.coroutines.launch

/** Everything about this profile that is not the conversation itself. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProfilePage(
    state: PhoneConversationState,
    page: CatalogPage?,
    actions: ChatActions,
    relayActions: RelayActions,
    walking: Boolean,
    setWalking: ((Boolean) -> Unit)?,
    handoffShown: Boolean,
    handoffEnabled: Boolean,
    canStartConversation: Boolean,
    openChat: () -> Unit,
    newConversation: () -> Unit,
    handoff: () -> Unit,
    openSpeechSettings: () -> Unit,
    openConnection: () -> Unit,
    modifier: Modifier = Modifier
) {
    val relay = state.relay
    val name = speakerName(state.profile?.label, page?.profile?.name)
    val tls = state.profile?.endpoint?.isTls == true
    val on = relay.enabled || state.relayRequested
    val wakeShown = relay.enabled && (relay.phase == RelayPhase.READY || relay.phase == RelayPhase.SELECTED)
    val wakeRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val paired = state.connection.status == ConnectionStatus.PAIRED
    val listening = state.connection.conversation.mode == ConversationMode.LISTENING
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(openChat) { Icon(painterResource(R.drawable.ic_back), "Back to chat") }
            Text(
                "Profile",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (page != null) {
                    DirectoryPortrait(
                        CatalogRepository.get(LocalContext.current),
                        page,
                        size = 96.dp,
                        shape = PortraitShape
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall)
                    page?.let { Text(it.sourceLabel, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        Text(
                            connectionChipText(state),
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(openChat, Modifier.weight(1f)) { Text("Chat") }
                OutlinedButton(newConversation, Modifier.weight(1f), enabled = canStartConversation) {
                    Text("New conversation")
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(handoff, Modifier.weight(1f), enabled = handoffShown && handoffEnabled) {
                    Text(stringResource(R.string.handoff_action))
                }
                OutlinedButton({
                    scope.launch { wakeRequester.bringIntoView() }
                }, Modifier.weight(1f), enabled = wakeShown) { Text("Wake box") }
            }

            SectionHeading("Conversations")
            SettingsToggle("Saved conversations", on, tls) { relayActions.enable(it) }
            if (phoneCopiesControlsShown(relay.enabled, relay.phase)) PhoneCopiesControls(relay, relayActions)

            SectionHeading("Voice")
            SettingsToggle(stringResource(R.string.walking_mode), walking, setWalking != null) {
                setWalking?.invoke(it)
            }
            Text(
                stringResource(R.string.walking_mode_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(openSpeechSettings, Modifier.fillMaxWidth()) {
                Text("Speech providers: " + if (state.connection.clientSpeech) "Phone voice" else "Server voice")
            }
            Text(
                "Server voice is the default. Optional phone and watch speech is set in Speech providers.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SectionHeading("Box & connection")
            OutlinedButton(openConnection, Modifier.fillMaxWidth()) { Text("Connection & health") }
            if (wakeShown) {
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(wakeRequester)) {
                    WakeControls(relay, relayActions)
                }
            }
            OutlinedButton(actions.newSession, Modifier.fillMaxWidth(), enabled = paired && !listening) {
                Text("Start over")
            }

            SectionHeading("About")
            Text(state.profile?.endpoint?.url.orEmpty())
            page?.let {
                Text("Source: " + it.sourceLabel)
                Text(catalogStatus(it.status, it.sourceId == "manual"))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DirectoryPortrait(
                        CatalogRepository.get(LocalContext.current),
                        it,
                        size = 48.dp,
                        shape = PortraitShape
                    )
                    Text("Watch picture")
                }
            }
        }
    }
}

/**
 * Retention and the cache review show as on the old Relay page: while saved conversations are on, and not while access
 * is removed or the profile-changed review is open.
 */
internal fun phoneCopiesControlsShown(enabled: Boolean, phase: RelayPhase): Boolean =
    enabled && phase != RelayPhase.STOPPED && phase != RelayPhase.REVIEW_REQUIRED

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium
    )
}
