package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.DeleteBlock
import dev.quantumink.hermesgadget.protocol.relay.session.MetadataIntent
import dev.quantumink.hermesgadget.protocol.relay.session.MetadataStatus
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The Conversations page's chips: All and the bookmark filters are today's online filter; the last is phone copies. */
internal enum class ListFilter {
    ALL,
    BOOKMARKED,
    NOT_BOOKMARKED,
    ON_THIS_PHONE;

    /** The online bookmark filter this chip asks for (null: no bookmark filter). */
    val bookmarked: Boolean?
        get() = when (this) {
            BOOKMARKED -> true
            NOT_BOOKMARKED -> false
            ALL, ON_THIS_PHONE -> null
        }

    companion object {
        fun of(bookmarkFilter: Boolean?): ListFilter = when (bookmarkFilter) {
            true -> BOOKMARKED
            false -> NOT_BOOKMARKED
            null -> ALL
        }
    }
}

internal data class ConversationSections(val bookmarked: List<ConversationItem>, val recent: List<ConversationItem>) {
    val all: List<ConversationItem> get() = bookmarked + recent

    override fun toString(): String = "ConversationSections(${bookmarked.size} bookmarked, ${recent.size} recent)"
}

/** Bookmarked first, then the rest, each newest first. Rows in the Undo window ([hidden]) are left out. */
internal fun conversationSections(items: List<ConversationItem>, hidden: Set<String>): ConversationSections {
    val shown = items.filterNot { it.id in hidden }.sortedByDescending { it.updatedAtMs }
    val (bookmarked, recent) = shown.partition { it.bookmarked }
    return ConversationSections(bookmarked, recent)
}

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS
private val SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US)

/** "Just now", "10 min ago", "2 h ago", "Yesterday", else "Nov 20". An unknown time (0) shows nothing. */
internal fun relativeTime(nowMs: Long, thenMs: Long): String {
    if (thenMs <= 0) return ""
    val elapsed = nowMs - thenMs
    return when {
        elapsed < MINUTE_MS -> "Just now"
        elapsed < HOUR_MS -> "${elapsed / MINUTE_MS} min ago"
        elapsed < DAY_MS -> "${elapsed / HOUR_MS} h ago"
        elapsed < 2 * DAY_MS -> "Yesterday"
        else -> SHORT_DATE.format(Instant.ofEpochMilli(thenMs).atZone(ZoneId.systemDefault()))
    }
}

/** What a failed delete offers: a NEW delete with the refreshed revision, or the SAME request again. */
internal enum class DeleteFix { DELETE_AGAIN_FRESH, DELETE_AGAIN_SAME }

internal data class DeleteLine(val text: String, val fix: DeleteFix?) {
    override fun toString(): String = "DeleteLine($fix, redacted)"
}

/** The line under a row whose delete did not go through. Null unless [intent] is a delete, and while it is PENDING. */
internal fun deleteLine(intent: MetadataIntent, bot: String): DeleteLine? {
    if (!intent.delete) return null
    return when (intent.status) {
        MetadataStatus.PENDING -> null
        MetadataStatus.STALE_SNAPSHOT, MetadataStatus.UNAVAILABLE ->
            DeleteLine("Not deleted: it changed on another device", DeleteFix.DELETE_AGAIN_FRESH)
        MetadataStatus.BUSY ->
            DeleteLine(
                "Not deleted: $bot is still working in it. Try again when it's done.",
                DeleteFix.DELETE_AGAIN_SAME
            )
        MetadataStatus.REFUSED -> DeleteLine("This phone isn't allowed to delete here.", null)
        MetadataStatus.UNKNOWN, MetadataStatus.TRANSIENT, MetadataStatus.EXPIRED ->
            DeleteLine("Delete not confirmed", DeleteFix.DELETE_AGAIN_SAME)
        // A delete is never answered with these; an accepted one leaves the intents.
        MetadataStatus.ACCEPTED, MetadataStatus.SUPERSEDED, MetadataStatus.RETIRED -> null
    }
}

/**
 * The line actually shown. The controller hides the row of the delete in flight, so a PENDING delete that is not in
 * flight (its answer was lost when the screen or socket went away) is "not confirmed": it is never hidden silently.
 */
internal fun shownDeleteLine(intent: MetadataIntent, bot: String, inFlight: Boolean): DeleteLine? =
    if (intent.delete && intent.status == MetadataStatus.PENDING && !inFlight) {
        DeleteLine("Delete not confirmed", DeleteFix.DELETE_AGAIN_SAME)
    } else {
        deleteLine(intent, bot)
    }

/** The fix's button label: the same request "may already be deleted" when its answer was lost. */
internal fun deleteFixLabel(intent: MetadataIntent): String = when (intent.status) {
    MetadataStatus.PENDING, MetadataStatus.UNKNOWN, MetadataStatus.TRANSIENT, MetadataStatus.EXPIRED ->
        "Delete again (it may already be deleted)"
    else -> "Delete again"
}

/**
 * The fix button to show, only when it would act: the controller resends the SAME id only while the intent is
 * retryable (never an expired id), and a fresh delete needs the refreshed row in the list.
 */
internal fun deleteFixShown(line: DeleteLine, intent: MetadataIntent, listed: Boolean): DeleteFix? = when (line.fix) {
    DeleteFix.DELETE_AGAIN_SAME -> line.fix.takeIf { intent.retryable }
    DeleteFix.DELETE_AGAIN_FRESH -> line.fix.takeIf { listed }
    null -> null
}

/**
 * What the end of a "Delete again" Undo window sends: a fresh delete of each row (refreshed revision, new request id),
 * or the same request [requestId] again. Nothing is sent before the window ends; Undo sends nothing.
 */
internal fun deleteAgainSend(
    fix: DeleteFix,
    requestId: String,
    deleteAgain: (String) -> Unit,
    retrySame: (String) -> Unit
): (List<String>) -> Unit = { ids ->
    when (fix) {
        DeleteFix.DELETE_AGAIN_FRESH -> ids.forEach(deleteAgain)
        DeleteFix.DELETE_AGAIN_SAME -> retrySame(requestId)
    }
}

/** Why Delete is greyed out for a row; null when it is offered. */
internal fun deleteBlockText(block: DeleteBlock): String? = when (block) {
    DeleteBlock.REFRESH_FIRST -> "Refresh the list first"
    DeleteBlock.TURN_RUNNING -> "Wait for the reply first"
    DeleteBlock.UNAVAILABLE -> "Delete isn't available right now"
    DeleteBlock.NONE -> null
}

private val FAILED_DELETE = setOf(
    MetadataStatus.STALE_SNAPSHOT,
    MetadataStatus.UNAVAILABLE,
    MetadataStatus.BUSY,
    MetadataStatus.REFUSED,
    MetadataStatus.UNKNOWN,
    MetadataStatus.TRANSIENT,
    MetadataStatus.EXPIRED
)

/** Delete intents of this profile that did not go through (the banner's count, with the deletes never sent). */
internal fun failedDeleteCount(intents: List<MetadataIntent>): Int =
    intents.count { it.delete && it.status in FAILED_DELETE }

internal data class OrphanIntents(val deletes: List<MetadataIntent>, val edits: List<MetadataIntent>) {
    override fun toString(): String = "OrphanIntents(${deletes.size} deletes, ${edits.size} edits)"
}

/**
 * Intents whose conversation is not in the loaded list (beyond the page, filtered out, or gone). They still hold one
 * of the phone's intent slots, so they are shown at the end of the list. While something [maybeInFlight], a PENDING
 * delete without a row is that delete (the controller hides its row) and stays hidden.
 */
internal fun orphanIntents(
    intents: List<MetadataIntent>,
    listedIds: Set<String>,
    maybeInFlight: Boolean
): OrphanIntents {
    val orphans = intents.filter { it.conversationId.value !in listedIds }
    return OrphanIntents(
        orphans.filter { it.delete && (it.status != MetadataStatus.PENDING || !maybeInFlight) },
        orphans.filterNot { it.delete }
    )
}

/** The rows a Delete acts on: chosen, still shown, and deletable right now. */
internal fun deleteTargets(chosen: Set<String>, visible: List<ConversationItem>): List<ConversationItem> =
    visible.filter { it.id in chosen && it.deleteBlock == DeleteBlock.NONE }

/** Select all: the deletable rows loaded right now. */
internal fun selectAll(visible: List<ConversationItem>): Set<String> =
    visible.filter { it.deleteBlock == DeleteBlock.NONE }.mapTo(LinkedHashSet()) { it.id }

internal fun unavailableText(count: Int): String? =
    if (count <= 0) null else "$count conversation views are pending or unavailable."

/** Intent groups (Not confirmed, Other edits) show whenever Relay is on and not stopped or awaiting review. */
internal fun intentGroupsVisible(enabled: Boolean, phase: RelayPhase): Boolean =
    enabled && phase != RelayPhase.STOPPED && phase != RelayPhase.REVIEW_REQUIRED

/** Today's rename and bookmark status wording, word for word. */
internal fun editStatusText(status: MetadataStatus): String = when (status) {
    MetadataStatus.PENDING, MetadataStatus.UNKNOWN -> "Edit unconfirmed; it may have applied."
    MetadataStatus.TRANSIENT -> "Edit is busy or temporarily unavailable."
    MetadataStatus.ACCEPTED -> "Hermes confirmed the edit."
    MetadataStatus.SUPERSEDED -> "Later edit superseded this. Refresh before editing."
    MetadataStatus.RETIRED -> "The conversation was retired."
    MetadataStatus.STALE_SNAPSHOT -> "Stale revision. Refresh; no automatic rebase."
    MetadataStatus.UNAVAILABLE -> "Route unavailable. Stop retrying this edit."
    MetadataStatus.EXPIRED -> "Edit ID spent. Refresh before a new edit."
    MetadataStatus.REFUSED -> "Hermes refused this edit."
    MetadataStatus.BUSY -> "Not deleted: a reply is still running in it. Try again when it's done."
}

/** The core-commit note under a settled rename, as today. */
internal fun coreCommittedText(committed: Boolean): String =
    if (committed) "The core committed the rename." else "No core rename was committed by this outcome."

/** What an edit without a loaded row asked for, so its status line can be told apart. */
internal fun editLabel(intent: MetadataIntent): String = intent.title?.let { "Rename to '$it'" }
    ?: when (intent.bookmarked) {
        true -> "Bookmark"
        false -> "Remove bookmark"
        null -> "Edit"
    }
