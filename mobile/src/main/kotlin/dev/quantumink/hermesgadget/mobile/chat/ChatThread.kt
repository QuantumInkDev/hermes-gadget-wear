package dev.quantumink.hermesgadget.mobile.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.protocol.Card
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Picture
import dev.quantumink.hermesgadget.protocol.Prompt
import dev.quantumink.hermesgadget.protocol.relay.HistoryRole
import dev.quantumink.hermesgadget.protocol.relay.session.RetainedMessage
import dev.quantumink.hermesgadget.protocol.relay.session.RetainedRole
import dev.quantumink.hermesgadget.protocol.relay.session.TranscriptLine
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView
import kotlinx.coroutines.launch

internal const val APPROVAL_KEY = "approval"
internal const val PAIRING_KEY = "pairing"

/** One row of the chat thread, oldest first. Keys are plain strings: the lazy list saves them in a Bundle. */
internal sealed interface ThreadRow {
    val key: String

    /** Your message. This phone's waiting saved-conversation turns carry their [turn] and [status] (the outbox). */
    data class Mine(
        override val key: String,
        val text: String,
        val answered: Boolean = false,
        val turn: TurnView? = null,
        val status: BubbleStatus? = null
    ) : ThreadRow

    /**
     * A Quick chat reply, archived or [live]: [showText] for the reply text, and its [card] and [picture]. A
     * carried-over reply never gets here (see [quickChatRows]).
     */
    data class QuickReply(
        override val key: String,
        val state: ConversationState,
        val showText: Boolean,
        val card: Card?,
        val picture: Picture?,
        val live: Boolean
    ) : ThreadRow

    /** Where the live reply will be while the turn works on it. */
    data class Working(override val key: String) : ThreadRow

    /** A reply line of a saved conversation. */
    data class SavedReply(override val key: String, val line: TranscriptLine) : ThreadRow

    /** A reply kept on this phone (phone copy, read only). */
    data class CopyReply(override val key: String, val text: String) : ThreadRow

    class Approval(val prompt: Prompt, val canAnswer: Boolean) : ThreadRow {
        override val key: String get() = APPROVAL_KEY
    }

    data class Pairing(val code: String, val command: String) : ThreadRow {
        override val key: String get() = PAIRING_KEY
    }
}

/**
 * Quick chat: this visit's archived turns, then the live exchange. The live exchange is skipped when it is the archived
 * last turn itself (a rejected send leaves it unchanged; `QuickChatHistory.sameExchange`), also once its carried-over
 * reply is set aside.
 *
 * While the live turn still shows the previous reply, card or picture (`ConversationState.replyCarriedOver`), they are
 * not drawn a second time, and while the turn works a working bubble stands where its reply will be. Keys follow the
 * archive index, so the live exchange keeps its key when it is archived. [typedEcho] is the message typed on this
 * phone, drawn as the live "You" bubble until the server sends words of its own.
 */
internal fun quickChatRows(
    visitTurns: List<ConversationState>,
    live: ConversationState,
    typedEcho: String = ""
): List<ThreadRow> {
    val rows = ArrayList<ThreadRow>()
    fun add(index: Int, turn: ConversationState, isLive: Boolean) {
        if (turn.transcript.isNotBlank()) rows.add(ThreadRow.Mine("q$index-you", turn.transcript))
        val showText = turn.reply.isNotBlank()
        if (showText || turn.card != null || turn.picture != null) {
            rows.add(ThreadRow.QuickReply("q$index-bot", turn, showText, turn.card, turn.picture, isLive))
        } else if (isLive && turn.busy && turn.mode != ConversationMode.LISTENING && turn.prompt == null) {
            rows.add(ThreadRow.Working("q$index-bot"))
        }
    }
    visitTurns.forEachIndexed { index, turn -> add(index, turn, false) }
    val last = visitTurns.lastOrNull()
    val own = QuickChatHistory.ownContent(live).let { it.copy(transcript = it.transcript.ifBlank { typedEcho }) }
    if (last == null || !(QuickChatHistory.sameExchange(last, live) || QuickChatHistory.sameExchange(last, own))) {
        add(visitTurns.size, own, true)
    }
    return rows
}

/** A saved conversation: its transcript lines as bubbles, then this phone's turns still waiting (see [relayThread]). */
internal fun savedRows(items: List<ThreadItem>): List<ThreadRow> = items.map { item ->
    when (item) {
        is ThreadItem.Line -> if (item.line.role == HistoryRole.USER) {
            ThreadRow.Mine("line-" + item.line.id, item.line.text, answered = item.answered)
        } else {
            ThreadRow.SavedReply("line-" + item.line.id, item.line)
        }
        is ThreadItem.Outbox -> ThreadRow.Mine(
            "turn-" + item.turn.requestId,
            item.turn.text.ifEmpty { item.turn.preview.ifEmpty { "(removed)" } },
            turn = item.turn,
            status = item.status
        )
    }
}

/** A phone copy: its messages, read only. */
internal fun phoneCopyRows(messages: List<RetainedMessage>): List<ThreadRow> = messages.map {
    if (it.role == RetainedRole.USER) ThreadRow.Mine("copy-" + it.id, it.text) else ThreadRow.CopyReply("copy-" + it.id, it.text)
}

/** Makes every key unique, so a repeated server id can never crash the list: later repeats get "#index". */
internal fun uniqueKeys(rows: List<ThreadRow>): List<ThreadRow> {
    val seen = HashSet<String>()
    return rows.mapIndexed { index, row ->
        if (seen.add(row.key)) {
            row
        } else {
            val key = row.key + "#" + index
            seen.add(key)
            when (row) {
                is ThreadRow.Mine -> row.copy(key = key)
                is ThreadRow.QuickReply -> row.copy(key = key)
                is ThreadRow.Working -> row.copy(key = key)
                is ThreadRow.SavedReply -> row.copy(key = key)
                is ThreadRow.CopyReply -> row.copy(key = key)
                // One of each at most: the screen adds them once.
                is ThreadRow.Approval, is ThreadRow.Pairing -> row
            }
        }
    }
}

/** What counts as new content at the bottom: the newest row and how much of it there is. */
internal fun threadSignature(rows: List<ThreadRow>): String {
    val last = rows.lastOrNull() ?: return ""
    val detail = when (last) {
        is ThreadRow.Mine -> last.status?.text.orEmpty() + if (last.answered) " answered" else ""
        is ThreadRow.QuickReply ->
            "${if (last.showText) last.state.reply.length else 0} ${last.card != null} ${last.picture != null}"
        is ThreadRow.Working -> "working"
        is ThreadRow.SavedReply -> last.line.text.length.toString()
        is ThreadRow.CopyReply -> last.text.length.toString()
        is ThreadRow.Approval -> last.prompt.id
        is ThreadRow.Pairing -> last.code
    }
    return last.key + "|" + detail
}

/** The task counts of a saved conversation, in today's words; null when there is nothing to say. */
internal fun taskCountText(working: Int?, needsInput: Int?): String? {
    working ?: return null
    val waiting = needsInput ?: 0
    return if (working > 0 || waiting > 0) "Working: $working, needs input elsewhere: $waiting" else null
}

/**
 * The one thread, newest at the bottom. It follows new content while you are at the bottom; once you scroll up it
 * stays put and a "New reply ↓" chip shows instead. A message you send always brings you back down. While an approval
 * is off screen, a "<bot> needs your OK ↓" chip takes the chip's place.
 */
@Composable
internal fun ChatThread(
    rows: List<ThreadRow>,
    bot: String,
    modifier: Modifier = Modifier,
    row: @Composable (ThreadRow) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(rows)
    var follow by remember { mutableStateOf(true) }
    var unseen by remember { mutableStateOf(false) }
    var lastMine by remember { mutableStateOf<String?>(null) }
    // Reverse layout: item 0 is the newest, at the bottom edge.
    val atBottom by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    }
    LaunchedEffect(listState) {
        // Only your own scrolling decides whether the thread follows; new content alone never stops it.
        snapshotFlow { listState.isScrollInProgress to atBottom }.collect { (scrolling, bottom) ->
            if (bottom) {
                follow = true
                unseen = false
            } else if (scrolling) {
                follow = false
            }
        }
    }
    val signature = threadSignature(rows)
    LaunchedEffect(signature) {
        val mine = current.lastOrNull { it is ThreadRow.Mine }?.key
        val sent = mine != null && mine != lastMine && current.lastOrNull() is ThreadRow.Mine
        lastMine = mine
        if (follow || sent) {
            listState.scrollToItem(0)
            follow = true
            unseen = false
        } else {
            unseen = true
        }
    }
    val minimum = with(LocalDensity.current) { 48.dp.roundToPx() }
    val approvalSeen by remember(minimum) {
        derivedStateOf {
            val info = listState.layoutInfo
            info.visibleItemsInfo.any { it.key == APPROVAL_KEY && shownPart(it, info) >= minOf(it.size, minimum) }
        }
    }
    val approvalRow = rows.indexOfLast { it is ThreadRow.Approval }
    val chip = when {
        approvalRow >= 0 && !approvalSeen -> "$bot needs your OK" to rows.size - 1 - approvalRow
        unseen -> "New reply" to 0
        else -> null
    }
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize(),
            listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)
        ) {
            items(rows.asReversed(), key = { it.key }, contentType = { it.javaClass }) { row(it) }
        }
        chip?.let { (label, target) ->
            JumpChip(label, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
                scope.launch { listState.animateScrollToItem(target) }
            }
        }
    }
}

private fun shownPart(item: LazyListItemInfo, info: LazyListLayoutInfo): Int =
    minOf(item.offset + item.size, info.viewportEndOffset) - maxOf(item.offset, info.viewportStartOffset)

/** A jump chip above the message box, announced politely. TalkBack reads its label without the arrow. */
@Composable
private fun JumpChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick,
        modifier.semantics {
            contentDescription = label
            liveRegion = LiveRegionMode.Polite
        },
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp
    ) {
        Text(
            "$label ↓",
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge
        )
    }
}

/** An information banner inside the chat (accent icon on the raised surface), announced politely, with one action. */
@Composable
internal fun InfoBanner(
    text: String,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    icon: Int = R.drawable.ic_warning
) {
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (detail != null) {
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(onAction, Modifier.heightIn(min = 48.dp)) { Text(action) }
        }
    }
}

/** The small task-count chip under the banner slot. */
@Composable
internal fun TaskChip(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
    }
}

/** "Loading the conversation." while a saved conversation attaches. */
@Composable
internal fun LoadingLine(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
        Text(
            "Loading the conversation.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The empty chat, centered: the question, a hint, and in Quick chat the deliberate Continue chip (never automatic). */
@Composable
internal fun EmptyChat(
    modifier: Modifier = Modifier,
    hint: String? = null,
    resume: Pair<String, () -> Unit>? = null
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "What would you like to work on?",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        if (hint != null) {
            Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        resume?.let { (label, go) -> SuggestionChip(go, { Text(label) }) }
    }
}

/** The pairing card: what to run on the box, the code in large type, and Copy. */
@Composable
internal fun PairingCard(code: String, command: String, copied: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val label = MaterialTheme.typography.labelLarge.toSpanStyle()
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Approve this phone on the selected box:")
            // One text, so it reads "Pairing code: …"; the line height is the large code's.
            Text(
                buildAnnotatedString {
                    withStyle(label) { append("Pairing code: ") }
                    append(code)
                },
                style = MaterialTheme.typography.headlineMedium
            )
            if (command.isNotBlank()) {
                SelectionContainer { Text(command, fontFamily = FontFamily.Monospace) }
            }
            TextButton(
                { copied(copyPairing(context, command.ifBlank { code })) },
                Modifier.heightIn(min = 48.dp)
            ) { Text("Copy") }
        }
    }
}

private fun copyPairing(context: Context, text: String): Boolean = try {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("Pairing command", text))
    true
} catch (_: SecurityException) {
    false
}
