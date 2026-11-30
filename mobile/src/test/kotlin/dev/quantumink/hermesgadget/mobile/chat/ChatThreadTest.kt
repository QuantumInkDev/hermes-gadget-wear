package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.client.PlaybackStop
import dev.quantumink.hermesgadget.protocol.Card
import dev.quantumink.hermesgadget.protocol.ConversationMode
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Picture
import dev.quantumink.hermesgadget.protocol.Prompt
import dev.quantumink.hermesgadget.protocol.relay.HistoryRole
import dev.quantumink.hermesgadget.protocol.relay.session.RetainedMessage
import dev.quantumink.hermesgadget.protocol.relay.session.RetainedRole
import dev.quantumink.hermesgadget.protocol.relay.session.TranscriptLine
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView
import dev.quantumink.hermesgadget.protocol.relay.state.TurnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatThreadTest {
    private fun exchange(n: Int) = ConversationState(transcript = "question $n", reply = "answer $n")

    private fun kinds(rows: List<ThreadRow>) = rows.map {
        when (it) {
            is ThreadRow.Mine -> "you:" + it.text
            is ThreadRow.QuickReply -> "bot:" + if (it.showText) it.state.reply else ""
            is ThreadRow.SavedReply -> "bot:" + it.line.text
            is ThreadRow.CopyReply -> "bot:" + it.text
            is ThreadRow.Working -> "working"
            is ThreadRow.Approval -> "approval"
            is ThreadRow.Pairing -> "pairing"
        }
    }

    @Test fun quickChatShowsArchivedTurnsThenTheLiveExchange() {
        val rows = quickChatRows(listOf(exchange(1), exchange(2)), exchange(3))
        assertEquals(
            listOf("you:question 1", "bot:answer 1", "you:question 2", "bot:answer 2", "you:question 3", "bot:answer 3"),
            kinds(rows)
        )
        assertTrue((rows.last() as ThreadRow.QuickReply).live)
        assertFalse((rows[1] as ThreadRow.QuickReply).live)
    }

    @Test fun liveExchangeAlreadyArchivedIsNotDrawnTwice() {
        // A rejected send archives the exchange but leaves the live state unchanged.
        val live = exchange(1)
        val archived = QuickChatHistory.archive(emptyList(), live)
        assertEquals(listOf("you:question 1", "bot:answer 1"), kinds(quickChatRows(archived, live)))
    }

    @Test fun carriedOverReplyIsNotRepeatedAndWorkingStandsInItsPlace() {
        val script = StockScript()
        script.send("Ready?")
        val visit = QuickChatHistory.archive(emptyList(), script.answer("Ready?", "OK"))
        // A typed send: the old "OK" stays in the state with a new revision until the answer arrives.
        val thinking = script.send("Still there?")
        assertEquals("OK", thinking.reply)
        assertTrue(thinking.replyCarriedOver)
        assertEquals(listOf("you:Ready?", "bot:OK", "working"), kinds(quickChatRows(visit, thinking)))
        val answered = script.answer("Still there?", "Yes")
        assertEquals(
            listOf("you:Ready?", "bot:OK", "you:Still there?", "bot:Yes"),
            kinds(quickChatRows(visit, answered))
        )
    }

    @Test fun genuineRepeatedReplyIsShownTwice() {
        val script = StockScript()
        script.send("Ready?")
        val visit = QuickChatHistory.archive(emptyList(), script.answer("Ready?", "OK"))
        script.send("Still there?")
        val repeated = script.answer("Still there?", "OK")
        assertEquals(
            listOf("you:Ready?", "bot:OK", "you:Still there?", "bot:OK"),
            kinds(quickChatRows(visit, repeated))
        )
    }

    @Test fun failedTurnShowsYourMessageWithoutTheOldReply() {
        val script = StockScript()
        script.send("Ready?")
        var visit = QuickChatHistory.archive(emptyList(), script.answer("Ready?", "OK"))
        script.send("Still there?")
        val failed = script.fail("Still there?")
        assertEquals(listOf("you:Ready?", "bot:OK", "you:Still there?"), kinds(quickChatRows(visit, failed)))
        // The next send archives it without the old reply, and the next turn still does not repeat it.
        visit = QuickChatHistory.archive(visit, failed)
        val next = script.send("Hello?")
        assertEquals(listOf("you:Ready?", "bot:OK", "you:Still there?", "working"), kinds(quickChatRows(visit, next)))
    }

    @Test fun carriedOverFlagHidesTheLiveReplyButNotYourWords() {
        val first = exchange(1)
        val visit = QuickChatHistory.archive(emptyList(), first)
        val echoed = first.copy(transcript = "question 2", replyCarriedOver = true)
        assertEquals(listOf("you:question 1", "bot:answer 1", "you:question 2"), kinds(quickChatRows(visit, echoed)))
    }

    @Test fun carriedOverCardAndPictureAreNotRedrawn() {
        val card = Card("Draft", "Body", null)
        val picture = Picture(1, 1, ByteArray(2), null)
        val visit = QuickChatHistory.archive(emptyList(), exchange(1).copy(card = card, picture = picture))
        val working = ConversationState(
            mode = ConversationMode.THINKING,
            busy = true,
            reply = "answer 1",
            card = card,
            picture = picture,
            replyCarriedOver = true
        )
        val live = quickChatRows(visit, working)
        assertEquals(listOf("you:question 1", "bot:answer 1", "working"), kinds(live))
        val fresh = Card("Next", "Body", null)
        val arrived = working.copy(card = fresh, picture = null, replyCarriedOver = false, reply = "answer 2")
        assertEquals(fresh, quickChatRows(visit, arrived).filterIsInstance<ThreadRow.QuickReply>().last().card)
    }

    @Test fun firstTurnWorkingShowsTheWorkingBubbleButListeningDoesNot() {
        val script = StockScript()
        assertEquals(listOf("working"), kinds(quickChatRows(emptyList(), script.send("Ready?"))))
        val listening = ConversationState(mode = ConversationMode.LISTENING, busy = true)
        assertTrue(quickChatRows(emptyList(), listening).isEmpty())
    }

    @Test fun liveExchangeKeepsItsKeyWhenArchived() {
        val live = exchange(1)
        val before = quickChatRows(emptyList(), live).map { it.key }
        val after = quickChatRows(QuickChatHistory.archive(emptyList(), live), ConversationState()).map { it.key }
        assertEquals(before, after)
    }

    @Test fun typedMessageShowsAsYourBubbleBeforeAnyTranscript() {
        val script = StockScript()
        val working = script.send("Ada's question")
        assertEquals("", working.transcript)
        val rows = quickChatRows(emptyList(), working, "Ada's question")
        assertEquals(listOf("Ada's question"), rows.filterIsInstance<ThreadRow.Mine>().map { it.text })
        assertTrue(rows.last() is ThreadRow.Working)
    }

    @Test fun emptyQuickChatHasNoRows() {
        assertTrue(quickChatRows(emptyList(), ConversationState()).isEmpty())
    }

    private fun turn(id: String, text: String, preview: String = text, status: TurnStatus = TurnStatus.SENDING) =
        TurnView(id, status, preview, 0L, false, false, false, false, text, 10L)

    @Test fun savedThreadMapsLinesAndOutbox() {
        val items = listOf(
            ThreadItem.Line(TranscriptLine("u1", HistoryRole.USER, "Hello", 1), answered = true),
            ThreadItem.Line(TranscriptLine("a1", HistoryRole.ASSISTANT, "Hi there", 2)),
            ThreadItem.Outbox(turn("r1", "Move it to Friday"), BubbleStatus("Sending…", emptyList()))
        )
        val rows = savedRows(items)
        assertEquals(listOf("you:Hello", "bot:Hi there", "you:Move it to Friday"), kinds(rows))
        assertTrue((rows[0] as ThreadRow.Mine).answered)
        assertEquals("Sending…", (rows[2] as ThreadRow.Mine).status?.text)
        assertEquals(listOf("line-u1", "line-a1", "turn-r1"), rows.map { it.key })
    }

    @Test fun outboxWithoutTextFallsBackToPreviewThenRemoved() {
        val status = BubbleStatus("Not sent", emptyList())
        val rows = savedRows(
            listOf(
                ThreadItem.Outbox(turn("r1", "", preview = "Short preview"), status),
                ThreadItem.Outbox(turn("r2", "", preview = ""), status)
            )
        )
        assertEquals(listOf("you:Short preview", "you:(removed)"), kinds(rows))
    }

    @Test fun phoneCopyIsMineAndCopyReplies() {
        val rows = phoneCopyRows(
            listOf(
                RetainedMessage("m1", RetainedRole.USER, "Question", 1),
                RetainedMessage("m2", RetainedRole.ASSISTANT, "Answer", 2)
            )
        )
        assertEquals(listOf("you:Question", "bot:Answer"), kinds(rows))
    }

    @Test fun repeatedKeysAreMadeUnique() {
        val rows = uniqueKeys(
            savedRows(
                listOf(
                    ThreadItem.Line(TranscriptLine("same", HistoryRole.USER, "One", 1)),
                    ThreadItem.Line(TranscriptLine("same", HistoryRole.ASSISTANT, "Two", 2)),
                    ThreadItem.Line(TranscriptLine("same", HistoryRole.USER, "Three", 3))
                )
            )
        )
        assertEquals(3, rows.map { it.key }.toSet().size)
        assertEquals("line-same", rows[0].key)
        assertEquals(listOf("you:One", "bot:Two", "you:Three"), kinds(rows))
    }

    @Test fun signatureChangesWithNewOrGrowingContentOnly() {
        val base = quickChatRows(emptyList(), exchange(1))
        val same = quickChatRows(emptyList(), exchange(1).copy(level = .5f))
        assertEquals(threadSignature(base), threadSignature(same))
        val growing = quickChatRows(emptyList(), exchange(1).copy(reply = "answer 1, and more"))
        assertNotEquals(threadSignature(base), threadSignature(growing))
        val asking = base + ThreadRow.Approval(Prompt("p1", "Send?", "Send the email?", 0L, null), false)
        assertNotEquals(threadSignature(base), threadSignature(asking))
        assertEquals("", threadSignature(emptyList()))
    }

    @Test fun outboxStatusChangeIsNewContent() {
        val sending = savedRows(listOf(ThreadItem.Outbox(turn("r1", "Hi"), BubbleStatus("Sending…", emptyList()))))
        val answered = savedRows(listOf(ThreadItem.Outbox(turn("r1", "Hi"), BubbleStatus("Answered", emptyList()))))
        assertNotEquals(threadSignature(sending), threadSignature(answered))
    }

    @Test fun taskCountUsesTodaysWords() {
        assertEquals("Working: 2, needs input elsewhere: 1", taskCountText(2, 1))
        assertEquals("Working: 0, needs input elsewhere: 3", taskCountText(0, 3))
        assertEquals("Working: 1, needs input elsewhere: 0", taskCountText(1, null))
        assertNull(taskCountText(0, 0))
        assertNull(taskCountText(null, 4))
    }

    @Test fun playbackStopLineShowsForSixSeconds() {
        assertEquals(playbackStopText(PlaybackStop.HEADPHONES), playbackStopLine(PlaybackStop.HEADPHONES, 1_000, 1_000))
        assertEquals(playbackStopText(PlaybackStop.FOCUS_LOST), playbackStopLine(PlaybackStop.FOCUS_LOST, 1_000, 6_999))
        assertNull(playbackStopLine(PlaybackStop.FOCUS_LOST, 1_000, 7_000))
        assertNull(playbackStopLine(null, 1_000, 1_000))
        // A clock that went backwards never shows a stale reason.
        assertNull(playbackStopLine(PlaybackStop.ERROR, 5_000, 4_000))
    }
}
