package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.relay.session.TranscriptLine
import dev.quantumink.hermesgadget.protocol.relay.state.TurnStatus
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView
import dev.quantumink.hermesgadget.protocol.relay.HistoryRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadItemsTest {
    private fun turn(
        id: String,
        text: String,
        sentAtMs: Long,
        status: TurnStatus = TurnStatus.SENDING,
        previous: Boolean = false
    ) = TurnView(id, status, text.take(10), 0L, false, false, false, previous, text, sentAtMs)

    private fun user(id: String, text: String, at: Long) = TranscriptLine(id, HistoryRole.USER, text, at)
    private fun agent(id: String, text: String, at: Long) = TranscriptLine(id, HistoryRole.ASSISTANT, text, at)

    private fun outboxes(items: List<ThreadItem>) = items.filterIsInstance<ThreadItem.Outbox>()

    @Test
    fun pendingTurnIsOutboxAtEnd() {
        val items = relayThread(listOf(agent("a", "hi", 1)), listOf(turn("t1", "Hello", 10)))
        val last = items.last() as ThreadItem.Outbox
        assertEquals("Sending…", last.status.text)
    }

    @Test
    fun completedTurnMatchedMarksLineAnswered() {
        val items = relayThread(
            listOf(user("u", "Hello", 20), agent("a", "Hi", 21)),
            listOf(turn("t1", "Hello", 10, TurnStatus.FINISHED_COMPLETED))
        )
        assertTrue(outboxes(items).isEmpty())
        assertTrue((items[0] as ThreadItem.Line).answered)
        assertFalse((items[1] as ThreadItem.Line).answered)
    }

    @Test
    fun completedWithoutMatchStaysOutboxAnswered() {
        val items = relayThread(emptyList(), listOf(turn("t1", "Hello", 10, TurnStatus.FINISHED_COMPLETED)))
        assertEquals("Answered", outboxes(items).single().status.text)
    }

    @Test
    fun sameTextTwiceMatchesEachLineOnce() {
        val turns = listOf(
            turn("t1", "Hello", 10, TurnStatus.FINISHED_COMPLETED),
            turn("t2", "Hello", 30, TurnStatus.FINISHED_COMPLETED)
        )
        val two = relayThread(listOf(user("u1", "Hello", 20), user("u2", "Hello", 40)), turns)
        assertTrue(outboxes(two).isEmpty())
        assertFalse((two[0] as ThreadItem.Line).answered)
        assertTrue((two[1] as ThreadItem.Line).answered)

        val one = relayThread(listOf(user("u2", "Hello", 40)), turns)
        assertEquals("t1", outboxes(one).single().turn.requestId)
    }

    @Test
    fun lineBeforeSentTimeDoesNotMatch() {
        val items = relayThread(
            listOf(user("u", "Hello", 5)),
            listOf(turn("t1", "Hello", 10, TurnStatus.FINISHED_COMPLETED))
        )
        assertEquals(1, outboxes(items).size)
        assertFalse((items[0] as ThreadItem.Line).answered)
    }

    @Test
    fun previousProfileTurnsExcluded() {
        val old = turn("t0", "Old", 1, previous = true)
        val items = relayThread(emptyList(), listOf(old))
        assertTrue(items.isEmpty())
        assertEquals(listOf(old), previousProfileTurns(listOf(old, turn("t1", "New", 2))))
    }

    /** The server may store the text trimmed: the bubble still finds its line instead of staying "sent". */
    @Test
    fun completedTurnMatchesItsLineDespiteSurroundingWhitespace() {
        val items = relayThread(
            listOf(user("u", "Hello there", 20), agent("a", "Hi", 21)),
            listOf(turn("t1", "  Hello there\n", 10, TurnStatus.FINISHED_COMPLETED))
        )
        assertTrue(outboxes(items).isEmpty())
        assertTrue((items[0] as ThreadItem.Line).answered)
        val stored = relayThread(
            listOf(user("u", " Hello there ", 20)),
            listOf(turn("t1", "Hello there", 10, TurnStatus.FINISHED_COMPLETED))
        )
        assertTrue(outboxes(stored).isEmpty())
        // Different words inside still never match.
        val other = relayThread(
            listOf(user("u", "Hello  there", 20)),
            listOf(turn("t1", "Hello there", 10, TurnStatus.FINISHED_COMPLETED))
        )
        assertEquals(1, outboxes(other).size)
    }
}
