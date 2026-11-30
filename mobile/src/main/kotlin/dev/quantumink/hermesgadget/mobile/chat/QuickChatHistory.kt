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
     * True when [a] and [b] are the same exchange: equal transcript, reply and reply revision (the revision compares by
     * identity). Prompt, answerability and picture are ignored because archiving clears or strips them. The thread UI
     * uses `sameExchange(visitTurns.last(), current)` to skip drawing the live exchange when it is already archived.
     */
    fun sameExchange(a: ConversationState, b: ConversationState): Boolean =
        a.transcript == b.transcript && a.reply == b.reply && a.replyRevision === b.replyRevision

    /**
     * [turn] without the reply, card and picture it only carried over from the exchange before it
     * (`ConversationState.replyCarriedOver`: a new stock turn keeps them on screen until its own arrive). They are
     * dropped only when that earlier exchange is in [earlier], so nothing that was never archived is lost.
     */
    fun ownContent(earlier: List<ConversationState>, turn: ConversationState): ConversationState =
        if (turn.replyCarriedOver && earlier.isNotEmpty()) {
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
        val kept = ownContent(history, current)
        if (kept.transcript.isBlank() && kept.reply.isBlank()) return history
        if (history.lastOrNull()?.let { sameExchange(it, kept) } == true) return history
        val turns = (history + kept.copy(prompt = null, canAnswer = false)).takeLast(MAX_TURNS)
        val firstWithPicture = turns.size - PICTURES_KEPT
        return turns.mapIndexed { index, turn ->
            if (index < firstWithPicture && turn.picture != null) turn.copy(picture = null) else turn
        }
    }
}
