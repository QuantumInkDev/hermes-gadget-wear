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

    @Test fun archivingSameExchangeTwiceKeepsOne() {
        val current = turn(1)
        val once = QuickChatHistory.archive(emptyList(), current)
        assertEquals(1, QuickChatHistory.archive(once, current).size)
    }

    @Test fun sameExchangeIgnoresPromptAndPicture() {
        val live = turn(1, picture = true).copy(
            prompt = Prompt("p1", "Run it?", "Allow?", 0L, null),
            canAnswer = true
        )
        val archived = QuickChatHistory.archive(emptyList(), live).single().copy(picture = null)
        assertTrue(QuickChatHistory.sameExchange(archived, live))
        assertEquals(1, QuickChatHistory.archive(listOf(archived), live).size)
    }

    @Test fun newReplyRevisionIsADifferentExchange() {
        val first = turn(1)
        val retried = turn(1) // same text, but a fresh ConversationState carries a new revision
        assertFalse(QuickChatHistory.sameExchange(first, retried))
        assertEquals(2, QuickChatHistory.archive(QuickChatHistory.archive(emptyList(), first), retried).size)
    }

    @Test fun carriedOverReplyIsNotArchivedTwice() {
        val first = turn(1)
        val history = QuickChatHistory.archive(emptyList(), first)
        // New words, but the reply on screen is still the earlier exchange's.
        val unanswered = first.copy(transcript = "question 2", replyCarriedOver = true)
        val kept = QuickChatHistory.archive(history, unanswered)
        assertEquals(2, kept.size)
        assertEquals("question 2", kept.last().transcript)
        assertEquals("", kept.last().reply)
        assertNull(kept.last().card)
        assertNull(kept.last().picture)
    }

    @Test fun identicalTextNewRevisionKeepsBothReplies() {
        // Two separately received "OK"s: equal text, different revisions (a fresh state is a new revision).
        val first = ConversationState(transcript = "Ready?", reply = "OK")
        val second = ConversationState(transcript = "Still there?", reply = "OK")
        val history = QuickChatHistory.archive(QuickChatHistory.archive(emptyList(), first), second)
        assertEquals(listOf("OK", "OK"), history.map { it.reply })
    }

    @Test fun failedTurnKeepsYourMessageWithoutTheEarlierReply() {
        val script = StockScript()
        var history = QuickChatHistory.archive(emptyList(), script.state)
        script.send("Ready?")
        history = QuickChatHistory.archive(history, script.answer("Ready?", "OK"))
        script.send("Still there?")
        // The turn fails: the old "OK" stays on screen, marked as carried over.
        val failed = script.fail("Still there?")
        assertEquals("OK", failed.reply)
        assertTrue(failed.replyCarriedOver)
        history = QuickChatHistory.archive(history, failed)
        assertEquals(listOf("Ready?", "Still there?"), history.map { it.transcript })
        assertEquals(listOf("OK", ""), history.map { it.reply })
    }

    @Test fun genuineRepeatedReplyFromTheServerIsKept() {
        val script = StockScript()
        script.send("Ready?")
        var history = QuickChatHistory.archive(emptyList(), script.answer("Ready?", "OK"))
        script.send("Still there?")
        history = QuickChatHistory.archive(history, script.answer("Still there?", "OK"))
        assertEquals(listOf("OK", "OK"), history.map { it.reply })
    }

    @Test fun carriedOverContentIsAlwaysBlanked() {
        // R12: the flag alone decides; the exchange it belongs to is archived when the turn starts.
        val held = ConversationState(reply = "Earlier", replyCarriedOver = true, transcript = "Next?")
        val own = QuickChatHistory.ownContent(held)
        assertEquals("", own.reply)
        assertFalse(own.replyCarriedOver)
        assertEquals("Next?", own.transcript)
    }

    /** Applies a connection update the way the phone does, from the state before it. */
    private fun observe(visit: QuickChatHistory.Visit, before: ConversationState, after: ConversationState) =
        QuickChatHistory.observe(visit, before, after)

    @Test fun serverStartedTurnArchivesTheExchangeItReplaces() {
        val script = StockScript()
        script.send("Q1")
        var before = script.answer("Q1", "A1")
        var visit = QuickChatHistory.Visit()
        script.send("Q2")
        // The phone archived Q1/A1 at send time; the live exchange is then Q2/A2.
        visit = visit.copy(turns = QuickChatHistory.archive(emptyList(), before))
        before = script.answer("Q2", "A2")
        val after = script.serverTurn()
        visit = observe(visit, before, after)
        assertEquals(listOf("Q1", "Q2"), visit.turns.map { it.transcript })
        assertEquals(listOf("A1", "A2"), visit.turns.map { it.reply })
        // Later archives store the new turn's own content, not a blank carried over from A2.
        val next = QuickChatHistory.archive(visit.turns, script.answer("Q3", "A3"))
        assertEquals(listOf("A1", "A2", "A3"), next.map { it.reply })
    }

    @Test fun phoneStartedSendDoesNotArchiveTwice() {
        val script = StockScript()
        script.send("Q1")
        val before = script.answer("Q1", "A1")
        val archived = QuickChatHistory.archiveLive(emptyList(), before, "")
        val visit = observe(QuickChatHistory.Visit(archived), before, script.send("Q2"))
        assertEquals(1, visit.turns.size)
    }

    @Test fun hideMidFlightDoesNotDrawTheOldReplyUnderTheNewQuestion() {
        val script = StockScript()
        script.send("Q1")
        script.answer("Q1", "A1")
        val working = script.send("Q2")
        assertTrue(working.replyCarriedOver)
        // hide() cleared the visit; the live state still carries A1.
        val rows = quickChatRows(emptyList(), working, "Q2")
        assertTrue(rows.none { it is ThreadRow.QuickReply })
        assertEquals(listOf("Q2"), rows.filterIsInstance<ThreadRow.Mine>().map { it.text })
        assertTrue(rows.last() is ThreadRow.Working)
    }

    @Test fun typedEchoArchivedWithItsReply() {
        val script = StockScript()
        val typed = script.send("Ada's question")
        val answered = script.answer("", "Here you go")
        assertEquals("", answered.transcript)
        val turns = QuickChatHistory.archiveLive(emptyList(), answered, "Ada's question")
        assertEquals("Ada's question", turns.single().transcript)
        assertEquals("Here you go", turns.single().reply)
        assertEquals("", typed.transcript)
    }

    @Test fun voiceTranscriptReplacesTypedEcho() {
        val script = StockScript()
        script.send("typed words")
        val working = script.state
        val visit = QuickChatHistory.Visit(typedEcho = "typed words", echoFresh = true)
        val heard = script.answer("spoken words", "OK")
        val next = observe(visit, working, heard)
        assertEquals("", next.typedEcho)
        assertEquals("spoken words", quickChatRows(emptyList(), heard, next.typedEcho).filterIsInstance<ThreadRow.Mine>().single().text)
    }

    @Test fun freshEchoSurvivesItsTurnStartButAStaleOneDoesNot() {
        val script = StockScript()
        script.send("Q1")
        val before = script.answer("", "A1")
        val fresh = observe(QuickChatHistory.Visit(typedEcho = "Q2", echoFresh = true), before, script.send("Q2"))
        assertEquals("Q2", fresh.typedEcho)
        assertFalse(fresh.echoFresh)
        script.answer("", "A2")
        val stale = observe(fresh, script.state, script.serverTurn())
        assertEquals("", stale.typedEcho)
    }

    @Test fun cancelledTurnWithNoWordsArchivesNothing() {
        val script = StockScript()
        script.send("Ready?")
        val history = QuickChatHistory.archive(emptyList(), script.answer("Ready?", "OK"))
        script.send("Never mind")
        // No echo, no reply: only the carried-over "OK" is left, and it is already archived.
        assertEquals(history, QuickChatHistory.archive(history, script.fail()))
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
        assertEquals("PhoneConversationState(content=redacted)", PhoneConversationState(typedEcho = "Ada").toString())
        assertEquals("", PhoneConversationState().typedEcho)
    }
}
