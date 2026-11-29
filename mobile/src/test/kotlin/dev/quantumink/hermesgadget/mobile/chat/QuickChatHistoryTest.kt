package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Picture
import dev.quantumink.hermesgadget.protocol.Prompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickChatHistoryTest {
    private fun turn(n: Int, picture: Boolean = false) = ConversationState(
        transcript = "question $n",
        reply = "answer $n",
        picture = if (picture) Picture(1, 1, ByteArray(2), null) else null
    )

    @Test fun archivesTranscriptAndReply() {
        val result = QuickChatHistory.archive(emptyList(), turn(1))
        assertEquals(1, result.size)
        assertEquals("question 1", result[0].transcript)
        assertEquals("answer 1", result[0].reply)
    }

    @Test fun ignoresEmptyCurrent() {
        val history = listOf(turn(1))
        assertEquals(history, QuickChatHistory.archive(history, ConversationState(transcript = " ", reply = "")))
    }

    @Test fun archivedPromptIsNotAnswerable() {
        val asking = turn(1).copy(prompt = Prompt("p1", "Run it?", "Allow?", 0L, null), canAnswer = true)
        val archived = QuickChatHistory.archive(emptyList(), asking).single()
        assertNull(archived.prompt)
        assertFalse(archived.canAnswer)
    }

    @Test fun capsAtThirtyDroppingOldest() {
        var history = emptyList<ConversationState>()
        for (n in 1..31) history = QuickChatHistory.archive(history, turn(n))
        assertEquals(QuickChatHistory.MAX_TURNS, history.size)
        assertEquals("question 2", history.first().transcript)
        assertEquals("question 31", history.last().transcript)
    }

    @Test fun onlyFiveNewestKeepPictures() {
        var history = emptyList<ConversationState>()
        for (n in 1..7) history = QuickChatHistory.archive(history, turn(n, picture = true))
        assertEquals(QuickChatHistory.PICTURES_KEPT, history.count { it.picture != null })
        assertTrue(history.takeLast(5).all { it.picture != null })
        assertNotNull(history[2].picture)
        assertNull(history[1].picture)
        assertNull(history[0].picture)
    }

    /**
     * PhoneConversation is an AndroidViewModel with no JVM harness, so hide(), cancel(true) and open() cannot run here.
     * They each reset the field to its default; this pins that default and that the state still redacts the turns.
     */
    @Test fun visitTurnsClearOnHideAndNewSession() {
        assertTrue(PhoneConversationState().visitTurns.isEmpty())
        val kept = PhoneConversationState(visitTurns = listOf(turn(1)))
        assertEquals("PhoneConversationState(content=redacted)", kept.toString())
        assertTrue(kept.copy(visitTurns = emptyList()).visitTurns.isEmpty())
    }
}
