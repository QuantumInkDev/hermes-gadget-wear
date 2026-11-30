package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.ConversationState

/**
 * The stock Quick chat's earlier turns for this visit. Memory only: callers hold the list in view state and drop it on
 * hide, new session and profile change. Nothing here is written to disk or logged.
 */
internal object QuickChatHistory {
    const val MAX_TURNS = 30
    const val PICTURES_KEPT = 5

    /**
     * True when [a] and [b] are the same exchange: same reply and reply revision (the revision compares by identity),
     * and transcripts that are equal or where one is still blank (a typed message is echoed into the archive only).
     * Prompt, answerability and picture are ignored because archiving clears or strips them. The thread UI uses
     * `sameExchange(visitTurns.last(), current)` to skip drawing the live exchange when it is already archived.
     */
    fun sameExchange(a: ConversationState, b: ConversationState): Boolean =
        (a.transcript == b.transcript || a.transcript.isBlank() || b.transcript.isBlank()) &&
            a.reply == b.reply && a.replyRevision === b.replyRevision

    /**
     * [turn] without the reply, card and picture it only carried over from the exchange before it
     * (`ConversationState.replyCarriedOver`: a new stock turn keeps them on screen until its own arrive). Always
     * dropped: the exchange they belong to is archived when the new turn starts ([observe], [archiveLive]).
     */
    fun ownContent(turn: ConversationState): ConversationState =
        if (turn.replyCarriedOver) {
            turn.copy(reply = "", card = null, picture = null, replyCarriedOver = false)
        } else {
            turn
        }

    /**
     * Appends [current] as a finished turn (never answerable), capped to [MAX_TURNS], pictures on the newest few only.
     * What [current] only carried over from the turn before (see [ownContent]) is not archived again: after a failed
     * or cancelled turn, your unanswered message is kept without the earlier reply attached.
     */
    fun archive(history: List<ConversationState>, current: ConversationState): List<ConversationState> {
        if (current.transcript.isBlank() && current.reply.isBlank()) return history
        if (history.lastOrNull()?.let { sameExchange(it, current) } == true) return history
        val kept = ownContent(current)
        if (kept.transcript.isBlank() && kept.reply.isBlank()) return history
        if (history.lastOrNull()?.let { sameExchange(it, kept) } == true) return history
        val turns = (history + kept.copy(prompt = null, canAnswer = false)).takeLast(MAX_TURNS)
        val firstWithPicture = turns.size - PICTURES_KEPT
        return turns.mapIndexed { index, turn ->
            if (index < firstWithPicture && turn.picture != null) turn.copy(picture = null) else turn
        }
    }

    /**
     * Archives [live] with its typed message ([typedEcho]) filled in when the server never echoed words. Skipped when
     * [live] is already the last archived turn, so the typed text of a later message is never put on an earlier reply.
     */
    fun archiveLive(history: List<ConversationState>, live: ConversationState, typedEcho: String): List<ConversationState> {
        if (history.lastOrNull()?.let { sameExchange(it, live) } == true) return history
        return archive(history, live.copy(transcript = live.transcript.ifBlank { typedEcho }))
    }

    /** What the phone keeps for a visit besides the live exchange: archived turns and the typed message just sent. */
    data class Visit(val turns: List<ConversationState> = emptyList(), val typedEcho: String = "", val echoFresh: Boolean = false)

    /**
     * Applies a connection update. When a new turn starts (the reply is now carried over, or the words were cleared),
     * the exchange held until now is archived, whoever started the turn. A typed echo set by this phone's own send stays
     * for the new turn; one left over from an earlier exchange is dropped. Words from the server replace the echo.
     */
    fun observe(visit: Visit, before: ConversationState, after: ConversationState): Visit {
        var next = visit
        val newTurn = (after.replyCarriedOver && !before.replyCarriedOver) ||
            (before.transcript.isNotBlank() && after.transcript.isBlank())
        if (newTurn) {
            next = next.copy(turns = archiveLive(next.turns, before, next.typedEcho))
            next = if (next.echoFresh) next.copy(echoFresh = false) else next.copy(typedEcho = "")
        }
        if (after.transcript.isNotBlank()) next = next.copy(typedEcho = "", echoFresh = false)
        return next
    }
}
