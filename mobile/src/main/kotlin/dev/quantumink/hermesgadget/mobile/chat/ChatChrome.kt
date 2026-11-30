package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.relayNoticeText
import dev.quantumink.hermesgadget.mobile.relayReasonText
import dev.quantumink.hermesgadget.mobile.relayStorageText
import dev.quantumink.hermesgadget.mobile.relayStoppedText
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.relay.session.RelayNotice
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase
import dev.quantumink.hermesgadget.protocol.relay.state.TurnStatus

/** Banner kinds, in priority order: the first that applies is the one shown. */
internal enum class BannerKind {
    PROFILE_CHANGED,
    ACCESS_REMOVED,
    OFFLINE,
    PAIRING,
    STORAGE,
    UNSAVED,
    REFRESH,
    DELETE_FAILED,
    NOTICE
}

internal enum class BannerAction { REVIEW, ALLOW_AGAIN, CONNECT, CHECK_AGAIN, SAVE_AGAIN, REFRESH, SHOW }

internal data class ChatBanner(val kind: BannerKind, val text: String, val action: BannerAction?) {
    override fun toString(): String = "ChatBanner($kind, redacted)"
}

private const val WSS_REQUIRED = "Phone conversations require a wss endpoint."

/**
 * [failedDeletes] counts this profile's delete intents that did not go through ([failedDeleteCount]). One is only a
 * line under its row; two or more, or any queued delete that was never sent, also take the banner.
 */
internal fun chatBanner(state: PhoneConversationState, failedDeletes: Int = 0): ChatBanner? {
    val relay = state.relay
    val connection = state.connection
    val undeleted = failedDeletes + relay.deletesNotSent
    val offline = connection.status == ConnectionStatus.OFFLINE || connection.status == ConnectionStatus.ERROR
    // Without a profile there is no endpoint to judge, so only a known cleartext endpoint blocks Connect.
    val tls = state.profile?.endpoint?.isTls ?: true
    return when {
        relay.phase == RelayPhase.REVIEW_REQUIRED -> ChatBanner(
            BannerKind.PROFILE_CHANGED,
            relayNoticeText(RelayNotice.PROFILE_CHANGED),
            BannerAction.REVIEW
        )
        relay.phase == RelayPhase.STOPPED ->
            ChatBanner(BannerKind.ACCESS_REMOVED, relayStoppedText(relay), BannerAction.ALLOW_AGAIN)
        offline && tls -> ChatBanner(BannerKind.OFFLINE, "Offline. Can't reach this server.", BannerAction.CONNECT)
        offline -> ChatBanner(BannerKind.OFFLINE, WSS_REQUIRED, null)
        connection.pairingCode.isNotBlank() -> ChatBanner(
            BannerKind.PAIRING,
            "Approve this phone on the box with code ${connection.pairingCode}.",
            null
        )
        relay.phase == RelayPhase.STORAGE_PROBLEM -> ChatBanner(
            BannerKind.STORAGE,
            relay.storage?.let(::relayStorageText) ?: relayReasonText(relay.reason).ifBlank { "Saved state problem." },
            BannerAction.CHECK_AGAIN
        )
        relay.unsaved -> ChatBanner(
            BannerKind.UNSAVED,
            "Changes aren't saved yet. Sending is paused.",
            BannerAction.SAVE_AGAIN
        )
        relay.refreshOwed && !relay.busy && relay.selected != null &&
            (relay.phase == RelayPhase.SELECTED || relay.phase == RelayPhase.ATTACHING) -> ChatBanner(
            BannerKind.REFRESH,
            "This conversation view still needs a refresh.",
            BannerAction.REFRESH
        )
        failedDeletes >= 2 || relay.deletesNotSent >= 1 -> ChatBanner(
            BannerKind.DELETE_FAILED,
            if (undeleted == 1) "1 conversation wasn't deleted" else "$undeleted conversations weren't deleted",
            BannerAction.SHOW
        )
        else -> listOf(
            relayNoticeText(relay.notice),
            state.error,
            connection.error,
            connection.conversation.notice
        ).firstOrNull { it.isNotBlank() }?.let { ChatBanner(BannerKind.NOTICE, it, null) }
    }
}

internal fun chatStatusLine(state: PhoneConversationState): String {
    val relay = state.relay
    val connection = state.connection
    val conversation = connection.conversation
    val listening = state.recordingStartedAt != null ||
        conversation.mode == ConversationMode.LISTENING ||
        relay.voice.phase == VoicePhase.STARTING ||
        relay.voice.phase == VoicePhase.RECORDING
    return when {
        listening -> "Listening…"
        state.preparingSpeech -> "Preparing voice…"
        state.speaking || relay.voice.speaking -> "Speaking…"
        conversation.prompt != null && conversation.canAnswer -> "Needs your OK"
        conversation.busy || relay.busy -> "Working…"
        connection.status == ConnectionStatus.OFFLINE || connection.status == ConnectionStatus.ERROR -> "Offline"
        connection.status != ConnectionStatus.PAIRED -> "Connecting…"
        relay.retainedSelected != null -> "Phone copy · read only"
        relay.selected != null -> relay.selected?.title ?: "Untitled"
        else -> "Quick chat"
    }
}

/** True while the status line is a connection state (derived from the connection, never from rendered text). */
internal fun statusOpensSheet(state: PhoneConversationState): Boolean =
    state.connection.status != ConnectionStatus.PAIRED

internal enum class TurnAction { CHECK, SEND_AGAIN, STOP_TRACKING, CLEAR }

internal data class BubbleStatus(val text: String, val actions: List<TurnAction>)

internal fun bubbleStatus(turn: TurnView): BubbleStatus {
    if (turn.previousProfile) return BubbleStatus("From an earlier profile", listOf(TurnAction.CLEAR))
    val check = TurnAction.CHECK.takeIf { turn.canCheck }
    val again = TurnAction.SEND_AGAIN.takeIf { turn.canResend }
    val stop = TurnAction.STOP_TRACKING.takeIf { turn.canAbandon }
    val (text, actions) = when (turn.status) {
        TurnStatus.NOT_SENT -> "Not sent" to listOf(again)
        TurnStatus.SENDING -> "Sending…" to emptyList()
        TurnStatus.UNCERTAIN -> "Not confirmed" to listOf(check, again, stop)
        TurnStatus.CHECKING -> "Checking…" to emptyList()
        TurnStatus.QUEUED -> "Waiting" to listOf(stop)
        TurnStatus.RUNNING -> "Working…" to listOf(stop)
        TurnStatus.UNKNOWN_ADMITTED -> "Sent, status unknown" to listOf(check, stop)
        TurnStatus.FINISHED_COMPLETED -> "Answered" to emptyList()
        TurnStatus.FINISHED_OTHER -> "Stopped" to emptyList()
        TurnStatus.FAILED -> "Didn't go through" to listOf(again)
        TurnStatus.TERMINAL_UNKNOWN_OUTCOME -> "Finished, outcome unknown" to listOf(check, stop)
        TurnStatus.REFUSED -> "Refused" to listOf(again)
    }
    return BubbleStatus(text, actions.filterNotNull())
}
