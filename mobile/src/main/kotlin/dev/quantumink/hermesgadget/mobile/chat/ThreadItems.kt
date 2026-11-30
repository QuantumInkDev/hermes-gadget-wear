package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.relay.HistoryRole
import dev.quantumink.hermesgadget.protocol.relay.session.TranscriptLine
import dev.quantumink.hermesgadget.protocol.relay.state.TurnStatus
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView

/** One row of a saved conversation's thread: a server transcript line, or this phone's own turn still waiting. */
internal sealed interface ThreadItem {
    data class Line(val line: TranscriptLine, val answered: Boolean = false) : ThreadItem
    data class Outbox(val turn: TurnView, val status: BubbleStatus) : ThreadItem
}

/**
 * The thread: every transcript line in order, then an outbox bubble for each of this profile's turns the
 * transcript has not caught up with. A completed turn is matched to the newest unclaimed USER line with the same
 * text (leading and trailing whitespace aside: the server may trim what it stores) created at or after its send
 * time (both are server time); that line, if it is the newest matched, is marked answered.
 */
internal fun relayThread(transcript: List<TranscriptLine>, turns: List<TurnView>): List<ThreadItem> {
    val claimed = HashSet<String>()
    var newestMatch: TranscriptLine? = null
    val outbox = ArrayList<ThreadItem.Outbox>()
    // Newest turn first, so it claims the newest line and an older twin falls to the older line (or stays pending).
    for (turn in turns.filter { !it.previousProfile }.sortedByDescending { it.sentAtMs }) {
        val text = turn.text.trim()
        val match = if (turn.status == TurnStatus.FINISHED_COMPLETED) {
            transcript.filter {
                it.role == HistoryRole.USER && it.text.trim() == text &&
                    it.createdAtMs >= turn.sentAtMs && it.id !in claimed
            }.maxByOrNull { it.createdAtMs }
        } else {
            null
        }
        if (match == null) {
            outbox.add(ThreadItem.Outbox(turn, bubbleStatus(turn)))
        } else {
            claimed.add(match.id)
            if (newestMatch == null || match.createdAtMs >= newestMatch.createdAtMs) newestMatch = match
        }
    }
    val answeredId = newestMatch?.id
    return transcript.map { ThreadItem.Line(it, it.id == answeredId) } + outbox.reversed()
}

/** This conversation's turns from an earlier profile: shown as one "From an earlier profile · Clear" line. */
internal fun previousProfileTurns(turns: List<TurnView>): List<TurnView> = turns.filter { it.previousProfile }
