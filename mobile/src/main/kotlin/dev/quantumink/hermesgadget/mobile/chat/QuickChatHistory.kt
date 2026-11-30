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
     * [turn] without what it only carried over from the turns before it ([earlier], oldest first).
     *
     * A new stock turn clears the transcript but keeps the previous reply, card and picture on screen until its own
     * arrive. It also starts a new reply revision at once (`Conversation.sendText`, `startRecording`, `turn.start`),
     * so the revision alone cannot tell a carried-over reply from a new one. Object identity can: a carried-over value
     * is the very object the earlier turn held (state copies pass it along), while every reply, card and picture the
     * server sends is a new object, even when its text is the same. So a genuine "OK" after "OK" is kept.
     */
    fun fresh(earlier: List<ConversationState>, turn: ConversationState): ConversationState {
        val last = earlier.lastOrNull() ?: return turn
        val shownReply = earlier.lastOrNull { it.reply.isNotEmpty() }
        val carriedReply = turn.reply.isNotEmpty() && (
            turn.replyRevision === last.replyRevision ||
                (shownReply != null && turn.reply === shownReply.reply)
            )
        val carriedTranscript = turn.transcript.isNotEmpty() && turn.transcript === last.transcript
        val carriedCard = turn.card != null && turn.card === earlier.lastOrNull { it.card != null }?.card
        val carriedPicture = turn.picture != null &&
            turn.picture === earlier.lastOrNull { it.picture != null }?.picture
        if (!carriedReply && !carriedTranscript && !carriedCard && !carriedPicture) return turn
        return turn.copy(
            transcript = if (carriedTranscript) "" else turn.transcript,
            reply = if (carriedReply) "" else turn.reply,
            card = if (carriedCard) null else turn.card,
            picture = if (carriedPicture) null else turn.picture
        )
    }

    /**
     * Appends [current] as a finished turn (never answerable), capped to [MAX_TURNS], pictures on the newest few only.
     * What [current] only carried over from the turn before (see [fresh]) is not archived again: after a failed or
     * cancelled turn, your unanswered message is kept without the earlier reply attached.
     */
    fun archive(history: List<ConversationState>, current: ConversationState): List<ConversationState> {
        if (current.transcript.isBlank() && current.reply.isBlank()) return history
        if (history.lastOrNull()?.let { sameExchange(it, current) } == true) return history
        val kept = fresh(history, current)
        if (kept.transcript.isBlank() && kept.reply.isBlank()) return history
        if (history.lastOrNull()?.let { sameExchange(it, kept) } == true) return history
        val turns = (history + kept.copy(prompt = null, canAnswer = false)).takeLast(MAX_TURNS)
        val firstWithPicture = turns.size - PICTURES_KEPT
        return turns.mapIndexed { index, turn ->
            if (index < firstWithPicture && turn.picture != null) turn.copy(picture = null) else turn
        }
    }
}
