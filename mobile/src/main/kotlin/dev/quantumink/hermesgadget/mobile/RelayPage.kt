package dev.quantumink.hermesgadget.mobile

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.HistoryProblem
import dev.quantumink.hermesgadget.protocol.relay.session.RelayNotice
import dev.quantumink.hermesgadget.protocol.relay.session.RelayReason
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.StoreProblem
import dev.quantumink.hermesgadget.protocol.relay.state.TurnStatus

/** The user's deliberate Relay controls. Nothing here runs by itself; the defaults do nothing. */
internal class RelayActions(
    val enable: (Boolean) -> Unit = {},
    val refresh: () -> Unit = {},
    val more: () -> Unit = {},
    val create: (String) -> Unit = {},
    val discardCreate: () -> Unit = {},
    val select: (String) -> Unit = {},
    val leave: () -> Unit = {},
    val check: (String) -> Unit = {},
    val resend: (String) -> Unit = {},
    val abandon: (String) -> Unit = {},
    val clearSettled: () -> Unit = {},
    val review: () -> Unit = {},
    val reauthorize: () -> Unit = {},
    val retryStorage: () -> Unit = {},
    val searchOnline: (String, Boolean?) -> Unit = { _, _ -> },
    val editMetadata: (String, String?, Boolean?) -> Unit = { _, _, _ -> },
    val retryMetadata: (String) -> Unit = {},
    val abandonMetadata: (String) -> Unit = {},
    /** Permanent (canonical) delete of these conversations; rows whose deleteBlock is not NONE are ignored. */
    val deleteConversations: (List<String>) -> Unit = {},
    /** After a stale answer: a new delete with the refreshed revision and a new request id. */
    val deleteAgain: (String) -> Unit = {},
    /** The user saw that some queued deletes were never sent. */
    val acknowledgeDeletesNotSent: () -> Unit = {},
    val searchRetained: (String) -> Unit = {},
    val openRetained: (String) -> Unit = {},
    val closeRetained: () -> Unit = {},
    val reviewCache: (String?) -> Unit = {},
    val confirmCacheReview: (
        dev.quantumink.hermesgadget.protocol.relay.session.CacheReviewConfirmation
    ) -> Unit = {},
    val cancelCacheReview: () -> Unit = {},
    val retention: (Int) -> Unit = {},
    val listWake: () -> Unit = {},
    val wake: (String) -> Unit = {},
    val clearVoiceNotes: () -> Unit = {},
    /** Stop of Relay reply speech; always sent, whatever the phone plays. */
    val stopSpeech: () -> Unit = {},
    /** The Relay composer's text field (the Relay draft, never the stock one). */
    val draft: (String) -> Unit = {}
) {
    companion object {
        val NONE = RelayActions()

        fun of(model: PhoneConversation) = model.relayActions()
    }
}

internal fun retainedProblemText(problem: HistoryProblem): String = when (problem) {
    HistoryProblem.LOCAL_REVISION, HistoryProblem.STALE_REVIEW ->
        "Retained history changed. Review the current bytes again."
    HistoryProblem.STALE_METADATA, HistoryProblem.METADATA_CONFLICT ->
        "The canonical title or bookmark changed. Refresh before retaining it."
    HistoryProblem.MISSING_ANCHOR, HistoryProblem.SEQUENCE_CONFLICT,
    HistoryProblem.REBUILD_REQUIRED ->
        "Only a fragment is retained. Review a cache-only rebuild before refetching."
    HistoryProblem.CAPACITY -> "Retained history is full. Review local bytes before freeing space."
    HistoryProblem.KEY_UNAVAILABLE ->
        "The history encryption key is unavailable. Bytes are preserved."
    HistoryProblem.UNREADABLE -> "Retained history cannot be read. Bytes are preserved for review."
    HistoryProblem.RECORD_MISSING ->
        "The history record is missing. No empty replacement was made."
    HistoryProblem.UNSUPPORTED, HistoryProblem.LEGACY_UNBOUND ->
        "Older or unsupported retained history needs an explicit review. Bytes are preserved."
    HistoryProblem.STORAGE -> "Retained history storage is unavailable. Removal is not confirmed."
    HistoryProblem.WRITE_UNCERTAIN ->
        "Saving retained history is unconfirmed. Durable progress was not advanced."
    HistoryProblem.INVALID_VALUE -> "Canonical text or metadata could not be retained exactly."
    HistoryProblem.UNBOUND_PROVENANCE -> "This cache has no reviewed server provenance for export."
}

internal fun relayNoticeText(notice: RelayNotice): String = when (notice) {
    RelayNotice.NONE -> ""
    RelayNotice.STORAGE_FULL_PENDING_ITEMS ->
        "This phone can't save more: too many messages, edits or deletes are pending or unconfirmed. " +
            "Finish or stop tracking some, then try again."
    RelayNotice.STORAGE_WRITE_FAILED ->
        "Relay could not save its state. The requested change was refused."
    RelayNotice.STORAGE_UNCERTAIN ->
        "Relay could not confirm that its state was saved. The requested change was refused."
    RelayNotice.OBSERVATION_UNSAVED ->
        "The server response is visible but could not be saved. " +
            "Requests may already have reached the server."
    RelayNotice.OBSERVATION_UNCERTAIN ->
        "The server response is visible; saving is unconfirmed. " +
            "Requests may already have reached the server."
    RelayNotice.SEND_REFUSED_STORAGE ->
        "This message was not sent because Relay state is not saved yet."
    RelayNotice.CLOCK_UNAVAILABLE -> "The server clock is not available yet."
    RelayNotice.LEDGER_FULL -> "Too many messages are tracked. Clear finished ones to continue."
    RelayNotice.TURN_REFUSED -> "That message cannot be sent."
    RelayNotice.CONVERSATION_NOT_CONTINUABLE ->
        "This conversation cannot be continued from the phone."
    RelayNotice.CREATE_PENDING ->
        "A new conversation is still being created. It will not be created twice."
    RelayNotice.CREATE_REFUSED -> "The server refused to create the conversation."
    RelayNotice.CREATE_EXPIRED ->
        "The new conversation could not be confirmed in time. Discard it and try again."
    RelayNotice.CREATE_FAILED ->
        "The new conversation could not be created. Discard it and try again."
    RelayNotice.NAME_INVALID -> "That name is not valid."
    RelayNotice.BUSY_TRY_AGAIN -> "The server is busy. Retrying."
    RelayNotice.RECONNECTING -> "Reconnecting."
    RelayNotice.SNAPSHOT_INCOMPLETE -> "The task snapshot is incomplete. Refresh to try again."
    RelayNotice.HISTORY_INCOMPLETE -> "Only part of this conversation's history is shown."
    RelayNotice.PROMPT_ELSEWHERE -> "Hermes is waiting for an answer on another device."
    RelayNotice.PERMISSION_DENIED ->
        "This phone no longer has access. Sending is stopped; " +
            "saved content removal is being checked."
    RelayNotice.PROFILE_CHANGED -> "The server or profile changed. Review it before continuing."
    RelayNotice.SERVER_ERROR -> "The server could not do that."
    RelayNotice.ANOMALY -> "The server answered something unexpected. Nothing was changed."
    RelayNotice.LINK_FAILED -> "The connection to Relay failed. Try again."
    RelayNotice.CONVERSATION_DELETED -> "This conversation no longer exists."
    RelayNotice.VOICE_UNAVAILABLE -> "Voice is not available in a Relay conversation yet."
}

internal fun relayStoppedText(relay: RelayUiState): String = if (relay.contentEvictionPending) {
    "Relay access was removed. Sending is stopped. Saved Relay content still needs removal."
} else {
    "Relay access was removed. Sending is stopped. Saved Relay content was removed."
}

internal fun relayReasonText(reason: RelayReason): String = when (reason) {
    RelayReason.NONE -> ""
    RelayReason.NOT_OFFERED ->
        "This server does not offer Relay conversations. The normal chat still works."
    RelayReason.MALFORMED_WELCOME ->
        "The server's Relay answer was not understood. Relay is off for this connection."
    RelayReason.NOT_PAIRED -> "Approve this phone on the box first, then reconnect."
    RelayReason.MISSING_METHODS ->
        "This server's Relay grant does not allow conversations from the phone."
    RelayReason.NO_SERVER_TIME -> "This Relay grant has no conversation access."
    RelayReason.INFO_FAILED -> "Relay could not be set up with this server."
    RelayReason.ACCESS_DENIED -> "The server does not give this phone Relay access."
    RelayReason.CLOCK_UNAVAILABLE -> "The server clock could not be read."
    RelayReason.TLS_REQUIRED -> "Relay conversations require a wss endpoint."
    RelayReason.TOO_MANY_ENROLLMENTS -> "This phone already uses saved conversations with 16 profiles."
}

internal fun relayStorageText(problem: StoreProblem): String = when (problem) {
    StoreProblem.KEY_UNAVAILABLE ->
        "The key for Relay's saved state is unavailable. The saved state was kept."
    StoreProblem.STORAGE_UNAVAILABLE ->
        "Relay's saved state cannot be read or written. It was kept."
    StoreProblem.RECORD_MISSING -> "Relay's saved state went missing. Nothing was replaced."
    StoreProblem.CORRUPT -> "Relay's saved state could not be verified. It was kept untouched."
    StoreProblem.UNSUPPORTED_VERSION ->
        "Relay's saved state is from a newer version. It was kept untouched."
    StoreProblem.TOO_LARGE ->
        "Relay's saved state is larger than this version supports. It was kept untouched."
    StoreProblem.UNRESTORABLE ->
        "Relay's saved state cannot be restored by this version. It was kept untouched."
}

internal fun turnStatusText(status: TurnStatus): String = when (status) {
    TurnStatus.NOT_SENT -> "Not sent"
    TurnStatus.SENDING -> "Sending"
    TurnStatus.UNCERTAIN -> "Not confirmed"
    TurnStatus.CHECKING -> "Checking"
    TurnStatus.QUEUED -> "Waiting to run"
    TurnStatus.RUNNING -> "Running"
    TurnStatus.UNKNOWN_ADMITTED -> "Accepted, status unknown"
    TurnStatus.FINISHED_COMPLETED -> "Done"
    TurnStatus.FINISHED_OTHER -> "Ended"
    TurnStatus.FAILED -> "Failed"
    TurnStatus.TERMINAL_UNKNOWN_OUTCOME -> "Ended, outcome unknown"
    TurnStatus.REFUSED -> "Refused by the server"
}

@Composable
internal fun RelayReview(relay: RelayUiState, actions: RelayActions) {
    Text(
        "The server or profile this phone talks to has changed. Nothing is sent until you review it."
    )
    Text("Remembered profile: " + relay.pinnedDigest.orEmpty())
    Text("Profile now: " + (relay.observedDigest ?: "unknown, reconnect to see it"))
    Button(actions.review, enabled = relay.observedDigest != null) { Text("Review and continue") }
    TextButton({ actions.enable(false) }) { Text("Turn off Relay") }
}

/** Rename and Bookmark need the server to allow edits, a continuable row with metadata, and no edit in flight. */
internal fun metadataEditAllowed(item: ConversationItem, relay: RelayUiState): Boolean =
    relay.canEditMetadata && item.canContinue && item.metadataState == null &&
        item.revision >= 1 &&
        relay.metadataIntents.none { it.conversationId.value == item.id }

/**
 * Retention and the cache review with its confirmation: the controls for what this phone keeps. Shown on the profile
 * page.
 */
@Composable
internal fun PhoneCopiesControls(relay: RelayUiState, actions: RelayActions) {
    var days by remember(relay.retentionDays) {
        mutableStateOf(relay.retentionDays?.toString().orEmpty())
    }
    // Starts the cache review for the open retained copy, else for the open conversation.
    TextButton({
        actions.reviewCache(relay.retainedSelected?.id ?: relay.selected?.id)
    }) { Text("Review cache-only erase and rebuild") }
    if (relay.retainedProblem !=
        null
    ) {
        TextButton({
            actions.reviewCache(relay.selected?.id)
        }) { Text("Review affected retained bytes") }
    }
    if (relay.retentionDays != null) {
        OutlinedTextField(days, {
            days = it
        }, Modifier.fillMaxWidth(), label = {
            Text("All phone profiles: retention days (0–365)")
        }, singleLine = true)
        TextButton(
            { days.toIntOrNull()?.let(actions.retention) },
            enabled =
            days.toIntOrNull() in 0..365
        ) { Text("Review retention change") }
    }
    relay.cacheReviewConfirmation?.let { rendered ->
        val review = rendered.review
        Text(
            if (review.allProfiles) {
                "This affects ALL retained profiles on this phone."
            } else {
                "This affects the reviewed namespace and " +
                    "${review.conversationId ?: "all its conversations"}."
            }
        )
        Text(
            "Record version ${review.version ?: "unknown"}, " +
                "revision ${review.revision ?: "unreadable"}, ${review.recordBytes} bytes. " +
                "SHA-256 ${review.recordHash}",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            review.retentionDays?.let {
                "Apply $it days globally (0 clears text and disables retention)."
            }
                ?: (
                    "Erase local bytes; canonical history is unchanged. " +
                        "Rebuild needs authenticated refetch."
                    )
        )
        Row {
            Button({ actions.confirmCacheReview(rendered) }) { Text("Confirm reviewed change") }
            TextButton(actions.cancelCacheReview) { Text("Cancel") }
        }
    }
    if (relay.contentEvictionPending) {
        Text(
            "Local content removal is still pending confirmation.",
            color = MaterialTheme.colorScheme.error
        )
    }
}
