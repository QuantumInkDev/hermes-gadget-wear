package dev.quantumink.hermesgadget.mobile.chat

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.mobile.RelayActions
import dev.quantumink.hermesgadget.mobile.RelayReview
import dev.quantumink.hermesgadget.mobile.metadataEditAllowed
import dev.quantumink.hermesgadget.mobile.relayNoticeText
import dev.quantumink.hermesgadget.mobile.relayReasonText
import dev.quantumink.hermesgadget.mobile.relayStorageText
import dev.quantumink.hermesgadget.mobile.relayStoppedText
import dev.quantumink.hermesgadget.mobile.retainedProblemText
import dev.quantumink.hermesgadget.mobile.turnStatusText
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.DeleteBlock
import dev.quantumink.hermesgadget.protocol.relay.session.MetadataIntent
import dev.quantumink.hermesgadget.protocol.relay.session.RelayNotice
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayReason
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.RetainedThread
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The Undo window for this delete: 5 s, or longer when Android's accessibility settings ask for more time. */
internal fun undoWindowMsFor(context: Context): Long {
    val manager = context.getSystemService(AccessibilityManager::class.java)
    val recommended = manager?.getRecommendedTimeoutMillis(
        5_000,
        AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
    ) ?: 5_000
    return undoWindowMs(recommended)
}

/**
 * The Undo bar's clock. The bar lasts as long as [PendingDeletes] says (never a [SnackbarDuration]), so the window is
 * checked every 250 ms while a batch shows. A new batch replaces the bar; Undo sends nothing.
 */
@Composable
internal fun UndoDeletesEffect(pendingDeletes: PendingDeletes, host: SnackbarHostState) {
    val batch by pendingDeletes.batch.collectAsState()
    LaunchedEffect(pendingDeletes, host, batch) {
        val shown = batch ?: return@LaunchedEffect // a cancelled showSnackbar takes its bar away
        launch {
            while (true) {
                delay(250)
                pendingDeletes.tick()
            }
        }
        val result = host.showSnackbar(deletedText(shown.titles), "Undo", duration = SnackbarDuration.Indefinite)
        if (result == SnackbarResult.ActionPerformed) pendingDeletes.undo()
    }
}

/**
 * The Undo bar's host. Its Undo action takes the bar's own text color (`inverseOnSurface`): the default action color
 * (`inversePrimary`) falls below 4.5:1 on `inverseSurface` in Electronic Moonlight.
 */
@Composable
internal fun UndoSnackbarHost(host: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(host, modifier) { Snackbar(it, actionColor = MaterialTheme.colorScheme.inverseOnSurface) }
}

private val RELAY_ONLINE = setOf(RelayPhase.READY, RelayPhase.ATTACHING, RelayPhase.SELECTED)

/** Saved conversations: search, filters, the list with delete (swipe, menu, selection) and the Relay-off card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationsPage(
    state: PhoneConversationState,
    relayActions: RelayActions,
    pendingDeletes: PendingDeletes,
    undoHost: SnackbarHostState,
    speaker: String,
    knownTitles: Map<String, String?>,
    canStartConversation: Boolean,
    back: () -> Unit,
    openChat: () -> Unit,
    newConversation: () -> Unit,
    startDelete: (List<ConversationItem>) -> Unit,
    /** A failed delete's fix, through the same Undo window as every delete; the title names it in the bar. */
    startDeleteAgain: (MetadataIntent, DeleteFix, String?) -> Unit
) {
    val relay = state.relay
    val tls = state.profile?.endpoint?.isTls == true
    val online = tls && relay.phase in RELAY_ONLINE
    // Today's rule for phone copies: reachable whenever Relay is on, except while access or the profile is in question.
    val copiesReachable = tls && relay.enabled && relay.phase != RelayPhase.STOPPED &&
        relay.phase != RelayPhase.REVIEW_REQUIRED
    val hidden by pendingDeletes.hidden.collectAsState()
    var filter by remember(relay.identity) { mutableStateOf(ListFilter.of(relay.bookmarkFilter)) }
    var query by remember(relay.identity) { mutableStateOf(relay.onlineQuery) }
    var selection by remember(relay.identity) { mutableStateOf(emptySet<String>()) }
    var renaming by remember(relay.identity) { mutableStateOf<ConversationItem?>(null) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }
    val phoneCopies = filter == ListFilter.ON_THIS_PHONE && copiesReachable
    val sections = conversationSections(relay.conversations, hidden)
    val visible = if (online && !phoneCopies) sections.all else emptyList()
    val chosen = deleteTargets(selection, visible)
    val chosenIds = chosen.mapTo(LinkedHashSet()) { it.id }
    val selecting = chosen.isNotEmpty()
    // Selection mode ends when nothing chosen is left on screen; ids that left the list never select themselves again.
    LaunchedEffect(selecting) { if (!selecting) selection = emptySet() }
    BackHandler(selecting) { selection = emptySet() }
    val keyboard = LocalSoftwareKeyboardController.current

    val search = { text: String, chip: ListFilter ->
        if (chip == ListFilter.ON_THIS_PHONE) {
            relayActions.searchRetained(text)
        } else if (online) {
            relayActions.searchOnline(text, chip.bookmarked)
        }
    }
    val refresh = {
        if (phoneCopies) relayActions.searchRetained(query) else if (online) relayActions.refresh()
    }

    Scaffold(
        topBar = {
            if (selecting) {
                SelectionBar(
                    chosen.size,
                    leave = { selection = emptySet() },
                    selectAll = { selection = selectAll(visible) },
                    delete = {
                        startDelete(chosen)
                        selection = emptySet()
                    }
                )
            } else {
                PageBar(speaker, back, refresh, refreshEnabled = phoneCopies || (online && !relay.listing))
            }
        },
        snackbarHost = { UndoSnackbarHost(undoHost) },
        floatingActionButton = {
            if (online && canStartConversation && !selecting && !phoneCopies) {
                ExtendedFloatingActionButton(
                    text = { Text("New conversation") },
                    icon = { Icon(painterResource(R.drawable.ic_add), null) },
                    onClick = newConversation
                )
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        val list: @Composable (Modifier) -> Unit = { modifier ->
            LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                item("status") {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RelayStateCard(state, relayActions)
                        PageNotices(relay, relayActions)
                    }
                }
                if (copiesReachable) {
                    item("search") {
                        SearchAndChips(
                            speaker, query, filter, online,
                            setQuery = { query = it },
                            submit = {
                                keyboard?.hide()
                                search(query, filter)
                            },
                            clear = {
                                query = ""
                                search("", filter)
                            },
                            choose = { chip ->
                                filter = chip
                                selection = emptySet()
                                search(query, chip)
                            }
                        )
                    }
                }
                item("quick") {
                    QuickChatRow(
                        open = relay.selected == null && relay.retainedSelected == null,
                        enabled = !selecting
                    ) {
                        if (relay.retainedSelected != null) relayActions.closeRetained()
                        if (relay.selected != null) relayActions.leave()
                        openChat()
                    }
                }
                val groups = intentGroupsVisible(relay.enabled, relay.phase)
                when {
                    phoneCopies -> {
                        phoneCopyItems(relay, relayActions, openChat)
                        if (groups) intentGroups(relay, speaker, knownTitles, hidden, relayActions, startDeleteAgain)
                    }
                    online -> savedItems(
                        relay, sections, speaker, now, selecting, chosen, query, filter, knownTitles, hidden,
                        relayActions, openChat, startDeleteAgain,
                        toggle = { id -> selection = if (id in chosenIds) chosenIds - id else chosenIds + id },
                        startSelection = { id -> selection = setOf(id) },
                        rename = { renaming = it },
                        delete = { startDelete(listOf(it)) }
                    )
                    groups -> intentGroups(relay, speaker, knownTitles, hidden, relayActions, startDeleteAgain)
                }
            }
        }
        if (online && !phoneCopies) {
            PullToRefreshBox(relay.listing, relayActions.refresh, Modifier.padding(padding).fillMaxSize()) {
                list(Modifier)
            }
        } else {
            list(Modifier.padding(padding))
        }
    }

    renaming?.let { item ->
        RenameDialog(item.title.orEmpty(), { relayActions.editMetadata(item.id, it, null) }) { renaming = null }
    }
}

@Composable
private fun PageBar(speaker: String, back: () -> Unit, refresh: () -> Unit, refreshEnabled: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(painterResource(R.drawable.ic_back), "Back to chat") }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text("Conversations", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(
                "$speaker · saved on the box",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(refresh, enabled = refreshEnabled) { Icon(painterResource(R.drawable.ic_refresh), "Refresh") }
    }
}

@Composable
private fun SelectionBar(count: Int, leave: () -> Unit, selectAll: () -> Unit, delete: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(leave) { Icon(painterResource(R.drawable.ic_close), "Leave selection") }
            Text(
                "$count selected",
                Modifier.weight(1f).padding(start = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium
            )
            TextButton(selectAll, Modifier.heightIn(min = 48.dp)) { Text("Select all") }
            IconButton(delete) { Icon(painterResource(R.drawable.ic_delete), "Delete selected") }
        }
    }
}

/** Everything that is not the list: Relay off, checking, connecting, unavailable, review, access removed, storage. */
@Composable
private fun RelayStateCard(state: PhoneConversationState, actions: RelayActions) {
    val relay = state.relay
    if (state.profile?.endpoint?.isTls != true) {
        return StateCard { Text(relayReasonText(RelayReason.TLS_REQUIRED)) }
    }
    when (relay.phase) {
        RelayPhase.OFF -> StateCard {
            Text("Saved conversations", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(
                "Continue a Hermes conversation from this phone with typed messages. Off by default; " +
                    "the normal chat is unchanged. Voice in a Relay conversation comes later.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (relay.reason != RelayReason.NONE) {
                Text(relayReasonText(relay.reason), color = MaterialTheme.colorScheme.error)
            }
            if (state.relayRequested) {
                Text("Relay is on. It starts when you connect.")
            } else {
                Button({ actions.enable(true) }) { Text("Turn on") }
            }
        }
        RelayPhase.CHECKING -> Text("Checking saved Relay state.")
        RelayPhase.CONNECTING -> Text("Relay is on. Connecting.")
        RelayPhase.STORAGE_PROBLEM -> StateCard {
            Text(relay.storage?.let(::relayStorageText).orEmpty(), color = MaterialTheme.colorScheme.error)
            TextButton(actions.retryStorage, Modifier.heightIn(min = 48.dp)) { Text("Check again") }
        }
        RelayPhase.UNAVAILABLE -> StateCard { Text(relayReasonText(relay.reason)) }
        RelayPhase.REVIEW_REQUIRED -> StateCard { RelayReview(relay, actions) }
        RelayPhase.STOPPED -> StateCard {
            Text(relayStoppedText(relay))
            Button(actions.reauthorize) { Text("Allow Relay again") }
        }
        RelayPhase.READY, RelayPhase.ATTACHING, RelayPhase.SELECTED -> Unit
    }
}

@Composable
private fun StateCard(content: @Composable () -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** The controller's notice and the unsaved-state retry, as in today's Relay section (the chat shows a banner). */
@Composable
private fun PageNotices(relay: RelayUiState, actions: RelayActions) {
    if (relay.notice != RelayNotice.NONE) {
        Text(
            relayNoticeText(relay.notice),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error
        )
    }
    if (relay.unsaved) {
        Text("Some changes are not saved yet.", color = MaterialTheme.colorScheme.error)
        TextButton(actions.retryStorage, Modifier.heightIn(min = 48.dp)) { Text("Save again") }
    }
}

@Composable
private fun SearchAndChips(
    speaker: String,
    query: String,
    filter: ListFilter,
    online: Boolean,
    setQuery: (String) -> Unit,
    submit: () -> Unit,
    clear: () -> Unit,
    choose: (ListFilter) -> Unit
) {
    var bookmarkMenu by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            query,
            { setQuery(it.take(256)) },
            Modifier.fillMaxWidth(),
            placeholder = {
                Text(if (filter == ListFilter.ON_THIS_PHONE) "Search this phone" else "Search $speaker's conversations")
            },
            leadingIcon = {
                IconButton(submit) {
                    Icon(
                        painterResource(R.drawable.ic_search),
                        if (filter == ListFilter.ON_THIS_PHONE) "Search this phone" else "Search online"
                    )
                }
            },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(clear) { Icon(painterResource(R.drawable.ic_close), "Clear search") } }
            } else {
                null
            },
            supportingText = {
                Text(
                    if (filter == ListFilter.ON_THIS_PHONE) {
                        "Local Relay text; read only. Copies grant no attach, send or control permission."
                    } else {
                        "Online human text and titles. Existing Hermes sources need separate opt-in."
                    }
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() })
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                filter == ListFilter.ALL,
                { choose(ListFilter.ALL) },
                { Text("All") },
                enabled = online
            )
            Box {
                val bookmarks = filter == ListFilter.BOOKMARKED || filter == ListFilter.NOT_BOOKMARKED
                FilterChip(
                    bookmarks,
                    { bookmarkMenu = true },
                    { Text(if (filter == ListFilter.NOT_BOOKMARKED) "Not bookmarked" else "Bookmarked") },
                    enabled = online,
                    leadingIcon = { Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(18.dp)) },
                    trailingIcon = { Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp)) }
                )
                DropdownMenu(bookmarkMenu, { bookmarkMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Bookmarked") },
                        onClick = {
                            bookmarkMenu = false
                            choose(ListFilter.BOOKMARKED)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Not bookmarked") },
                        onClick = {
                            bookmarkMenu = false
                            choose(ListFilter.NOT_BOOKMARKED)
                        }
                    )
                }
            }
            FilterChip(
                filter == ListFilter.ON_THIS_PHONE,
                { choose(ListFilter.ON_THIS_PHONE) },
                { Text("On this phone") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_phone_copy), null, Modifier.size(18.dp)) }
            )
        }
    }
}

@Composable
private fun QuickChatRow(open: Boolean, enabled: Boolean, onClick: () -> Unit) {
    ListRow(
        title = "Quick chat",
        subtitle = "Live chat, nothing saved here" + if (open) " · open" else "",
        icon = R.drawable.ic_bolt,
        accent = true,
        highlighted = open,
        modifier = Modifier.clickable(enabled = enabled, onClickLabel = "Open", role = Role.Button, onClick = onClick)
    )
}

/** One list row: leading icon, title, a supporting line and an optional trailing slot. */
@Composable
private fun ListRow(
    title: String,
    subtitle: String,
    icon: Int?,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    highlighted: Boolean = false,
    badges: List<String> = emptyList(),
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Surface(
        Modifier.fillMaxWidth(),
        color = if (highlighted) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.background
        },
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when {
                leading != null -> leading()
                icon != null -> Surface(
                    Modifier.size(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = if (accent) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (accent) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(22.dp)) }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    if (subtitle.isNotEmpty()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    badges.forEach { RowBadge(it) }
                }
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun RowBadge(text: String) {
    Text(
        text,
        Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun Line(text: String, error: Boolean = false) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** "On this phone": today's retained-history search and list. A copy opens read only in the chat. */
private fun LazyListScope.phoneCopyItems(relay: RelayUiState, actions: RelayActions, openChat: () -> Unit) {
    item("copies-label") { SectionLabel("On this phone") }
    relay.retainedProblem?.let { problem ->
        item("copies-problem") { Line(retainedProblemText(problem), error = true) }
    }
    if (relay.retentionDays == 0) {
        item("copies-off") { Line("Retention disabled. Online text is not retained.") }
    }
    if (relay.retained.isEmpty()) {
        item("copies-empty") { Line("No retained matches in this exact profile and review scope.") }
    }
    items(relay.retained, key = { "copy:" + it.id }) { copy ->
        PhoneCopyRow(copy, open = relay.retainedSelected?.id == copy.id) {
            actions.openRetained(copy.id)
            openChat()
        }
    }
}

@Composable
private fun PhoneCopyRow(copy: RetainedThread, open: Boolean, onClick: () -> Unit) {
    ListRow(
        title = copy.title.ifBlank { "Untitled" },
        subtitle = (if (copy.complete) "retained" else "partial") + if (open) " · open" else "",
        icon = if (copy.bookmarked) R.drawable.ic_bookmark else R.drawable.ic_phone_copy,
        highlighted = open,
        badges = listOf("phone copy", "read only"),
        modifier = Modifier.clickable(onClickLabel = "Open phone copy", role = Role.Button, onClick = onClick)
    )
}

/**
 * "Not confirmed" deletes and "Other edits" whose conversation is not a listed row. Shown in every phase of
 * [intentGroupsVisible], so a failed intent and its Stop tracking button never become unreachable.
 */
private fun LazyListScope.intentGroups(
    relay: RelayUiState,
    speaker: String,
    knownTitles: Map<String, String?>,
    hidden: Set<String>,
    actions: RelayActions,
    startDeleteAgain: (MetadataIntent, DeleteFix, String?) -> Unit
) {
    val orphans = orphanIntents(
        relay.metadataIntents,
        relay.conversations.mapTo(HashSet()) { it.id },
        maybeInFlight = !relay.canEditMetadata
    )
    // One being deleted again is in its Undo window: hidden like any row in it.
    val deletes = orphans.deletes.filterNot { it.conversationId.value in hidden }
    if (deletes.isNotEmpty()) {
        item("orphans-label") { SectionLabel("Not confirmed") }
        items(deletes, key = { "orphan:" + it.requestId.value }) { intent ->
            val id = intent.conversationId.value
            val title = knownTitles[id] ?: relay.retained.firstOrNull { it.id == id }?.title?.ifBlank { null }
            Column {
                ListRow(title = title ?: "A conversation", subtitle = "", icon = R.drawable.ic_conversations)
                DeleteStatus(intent, speaker, listed = false, actions) { fix -> startDeleteAgain(intent, fix, title) }
            }
        }
    }
    if (orphans.edits.isNotEmpty()) {
        item("edits-label") { SectionLabel("Other edits") }
        items(orphans.edits, key = { "edit:" + it.requestId.value }) { intent ->
            Column {
                Line(editLabel(intent))
                EditStatus(intent, relay, actions)
            }
        }
    }
}

private fun LazyListScope.savedItems(
    relay: RelayUiState,
    sections: ConversationSections,
    speaker: String,
    now: Long,
    selecting: Boolean,
    chosen: List<ConversationItem>,
    query: String,
    filter: ListFilter,
    knownTitles: Map<String, String?>,
    hidden: Set<String>,
    actions: RelayActions,
    openChat: () -> Unit,
    startDeleteAgain: (MetadataIntent, DeleteFix, String?) -> Unit,
    toggle: (String) -> Unit,
    startSelection: (String) -> Unit,
    rename: (ConversationItem) -> Unit,
    delete: (ConversationItem) -> Unit
) {
    val searching = query.isNotBlank() || filter != ListFilter.ALL
    val copies = relay.retained.mapTo(HashSet()) { it.id }
    val chosenIds = chosen.mapTo(HashSet()) { it.id }
    if (relay.phase == RelayPhase.READY) {
        relay.resumable?.let { last ->
            item("resume") {
                ListRow(
                    title = "Last conversation: " + (last.title ?: "Untitled"),
                    subtitle = "",
                    icon = R.drawable.ic_conversations,
                    trailing = {
                        TextButton({
                            actions.select(last.id)
                            openChat()
                        }, Modifier.heightIn(min = 48.dp), enabled = !selecting) { Text("Resume") }
                    }
                )
            }
        }
    }
    if (relay.listing && searching) item("searching") { Line("Searching online…") }
    fun section(label: String, rows: List<ConversationItem>) {
        if (rows.isEmpty()) return
        item("label:$label") { SectionLabel(label) }
        items(rows, key = { "row:" + it.id }) { row ->
            ConversationRow(
                row, relay, speaker, now,
                selecting = selecting,
                checked = row.id in chosenIds,
                phoneCopy = row.id in copies,
                actions = actions,
                open = {
                    actions.select(row.id)
                    openChat()
                },
                toggle = { toggle(row.id) },
                startSelection = { startSelection(row.id) },
                rename = { rename(row) },
                delete = { delete(row) },
                deleteAgain = { intent, fix -> startDeleteAgain(intent, fix, row.title) }
            )
        }
    }
    section("Bookmarked", sections.bookmarked)
    section("Recent", sections.recent)
    if (sections.all.isEmpty() && !relay.listing) {
        item("empty") { Line(if (searching) "No rows in this online view." else "No conversations yet.") }
    }
    relay.pendingCreate?.let { pending ->
        item("creating") {
            ListRow(
                title = "Creating…",
                subtitle = "A new conversation (" + (pending.title ?: "no name") + ") is being created.",
                icon = R.drawable.ic_add,
                trailing = {
                    TextButton(actions.discardCreate, Modifier.heightIn(min = 48.dp)) { Text("Discard") }
                }
            )
        }
    }
    if (relay.hasMore) {
        item("more") {
            TextButton(
                actions.more,
                Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp),
                enabled = !relay.listing
            ) { Text("Load more") }
        }
    }
    unavailableText(relay.listUnavailableCount)?.let { text -> item("unavailable") { Line(text) } }
    intentGroups(relay, speaker, knownTitles, hidden, actions, startDeleteAgain)
    // Typed messages of conversations that are not open (today's "Your messages"; inside one, they sit under bubbles).
    if (relay.phase == RelayPhase.READY && relay.turns.isNotEmpty()) {
        item("turns-label") { SectionLabel("Your messages") }
        items(relay.turns, key = { "turn:" + it.requestId }) { turn -> TurnStatusRow(turn, actions) }
        item("turns-clear") {
            TextButton(actions.clearSettled, Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
                Text("Clear finished")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationRow(
    item: ConversationItem,
    relay: RelayUiState,
    speaker: String,
    now: Long,
    selecting: Boolean,
    checked: Boolean,
    phoneCopy: Boolean,
    actions: RelayActions,
    open: () -> Unit,
    toggle: () -> Unit,
    startSelection: () -> Unit,
    rename: () -> Unit,
    delete: () -> Unit,
    deleteAgain: (MetadataIntent, DeleteFix) -> Unit
) {
    val canDelete = item.deleteBlock == DeleteBlock.NONE
    val title = item.title ?: "Untitled"
    val isOpen = relay.selected?.id == item.id
    var menu by remember(item.id) { mutableStateOf(false) }
    val swipe = rememberSwipeToDismissBoxState()
    val deleteIntent = relay.metadataIntents.firstOrNull { it.delete && it.conversationId.value == item.id }
    val edits = relay.metadataIntents.filter { !it.delete && it.conversationId.value == item.id }
    val badges = listOfNotNull("read only".takeIf { !item.canContinue }, "phone copy".takeIf { phoneCopy })
    val subtitle = listOf(relativeTime(now, item.updatedAtMs), "open".takeIf { isOpen }.orEmpty())
        .filter { it.isNotEmpty() }.joinToString(" · ")
    val gestures = if (selecting) {
        Modifier.toggleable(checked, enabled = canDelete, role = Role.Checkbox) { toggle() }
    } else {
        Modifier.combinedClickable(
            onClickLabel = if (item.canContinue) "Open" else null,
            onLongClickLabel = if (canDelete) "Select" else "More options",
            onLongClick = { if (canDelete) startSelection() else menu = true },
            onClick = { if (item.canContinue) open() }
        ).semantics {
            if (!item.canContinue) stateDescription = "Read only"
            // Every swipe has a menu equivalent; TalkBack gets the same Delete as an action.
            if (canDelete) customActions = listOf(CustomAccessibilityAction("Delete") { delete(); true })
        }
    }
    Column {
        SwipeToDismissBox(
            swipe,
            backgroundContent = { SwipeDeleteBackground() },
            enableDismissFromStartToEnd = false,
            enableDismissFromEndToStart = canDelete && !selecting,
            onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) delete() }
        ) {
            ListRow(
                title = title,
                subtitle = subtitle,
                icon = if (item.bookmarked) R.drawable.ic_bookmark else R.drawable.ic_conversations,
                highlighted = isOpen || checked,
                badges = badges,
                modifier = gestures,
                leading = if (selecting) {
                    { Checkbox(checked, null, enabled = canDelete) }
                } else {
                    null
                },
                trailing = if (selecting) {
                    null
                } else {
                    {
                        Box {
                            IconButton({ menu = true }) {
                                Icon(painterResource(R.drawable.ic_more), "More options for $title")
                            }
                            RowMenu(
                                menu,
                                { menu = false },
                                item,
                                allowed = metadataEditAllowed(item, relay),
                                rename = rename,
                                bookmark = { actions.editMetadata(item.id, null, !item.bookmarked) },
                                delete = delete
                            )
                        }
                    }
                }
            )
        }
        if (item.metadataState != null) Line("Metadata unavailable; this row is read only.")
        deleteIntent?.let { intent -> DeleteStatus(intent, speaker, listed = true, actions) { deleteAgain(intent, it) } }
        edits.forEach { EditStatus(it, relay, actions) }
    }
}

@Composable
private fun SwipeDeleteBackground() {
    Surface(
        Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Delete", style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_delete), null)
        }
    }
}

@Composable
private fun RowMenu(
    expanded: Boolean,
    dismiss: () -> Unit,
    item: ConversationItem,
    allowed: Boolean,
    rename: () -> Unit,
    bookmark: () -> Unit,
    delete: () -> Unit
) {
    DropdownMenu(expanded, dismiss) {
        DropdownMenuItem(
            text = { Text("Rename") },
            onClick = {
                dismiss()
                rename()
            },
            enabled = allowed
        )
        DropdownMenuItem(
            text = { Text(if (item.bookmarked) "Remove bookmark" else "Bookmark") },
            onClick = {
                dismiss()
                bookmark()
            },
            enabled = allowed
        )
        DeleteMenuItem(item.deleteBlock) {
            dismiss()
            delete()
        }
    }
}

/** Delete in a ⋮ menu; when it is greyed out, the reason is under it. */
@Composable
internal fun DeleteMenuItem(block: DeleteBlock, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text("Delete")
                deleteBlockText(block)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        onClick = onClick,
        enabled = block == DeleteBlock.NONE,
        leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null) }
    )
}

/**
 * A delete that did not go through: the reason, the fix that would act now, and Stop tracking. The fix is a delete
 * too, so [again] starts it through the Undo window ([ChatScreen]); nothing is sent before that window ends.
 */
@Composable
private fun DeleteStatus(
    intent: MetadataIntent,
    speaker: String,
    listed: Boolean,
    actions: RelayActions,
    again: (DeleteFix) -> Unit
) {
    // Listed rows and the orphans shown are never the delete in flight (see orphanIntents).
    val line = shownDeleteLine(intent, speaker, inFlight = false) ?: return
    Column(Modifier.fillMaxWidth().padding(start = 70.dp, end = 8.dp, bottom = 4.dp)) {
        Text(
            line.text,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        FlowRow {
            deleteFixShown(line, intent, listed)?.let { fix ->
                TextButton({ again(fix) }, Modifier.heightIn(min = 48.dp)) { Text(deleteFixLabel(intent)) }
            }
            TextButton({ actions.abandonMetadata(intent.requestId.value) }, Modifier.heightIn(min = 48.dp)) {
                Text("Stop tracking")
            }
        }
    }
}

/** Today's rename and bookmark status line, with "Retry same edit" and "Stop tracking edit". */
@Composable
private fun EditStatus(intent: MetadataIntent, relay: RelayUiState, actions: RelayActions) {
    Column(Modifier.fillMaxWidth().padding(start = 70.dp, end = 8.dp, bottom = 4.dp)) {
        Text(editStatusText(intent.status), style = MaterialTheme.typography.bodyMedium)
        intent.coreCommitted?.let {
            Text(
                coreCommittedText(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FlowRow {
            if (intent.retryable) {
                TextButton(
                    { actions.retryMetadata(intent.requestId.value) },
                    Modifier.heightIn(min = 48.dp),
                    enabled = relay.canEditMetadata
                ) { Text("Retry same edit (may apply it)") }
            }
            TextButton({ actions.abandonMetadata(intent.requestId.value) }, Modifier.heightIn(min = 48.dp)) {
                Text("Stop tracking edit")
            }
        }
    }
}

/** A typed message outside the open conversation: today's status words and its Check, Send again and Stop tracking. */
@Composable
private fun TurnStatusRow(turn: TurnView, actions: RelayActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(turn.preview.ifEmpty { "(removed)" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            (if (turn.previousProfile) "Earlier profile, " else "") + turnStatusText(turn.status),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow {
            if (turn.canCheck) {
                TextButton({ actions.check(turn.requestId) }, Modifier.heightIn(min = 48.dp)) { Text("Check") }
            }
            if (turn.canResend) {
                TextButton({ actions.resend(turn.requestId) }, Modifier.heightIn(min = 48.dp)) { Text("Send again") }
            }
            if (turn.canAbandon) {
                TextButton({ actions.abandon(turn.requestId) }, Modifier.heightIn(min = 48.dp)) {
                    Text("Stop tracking")
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}
