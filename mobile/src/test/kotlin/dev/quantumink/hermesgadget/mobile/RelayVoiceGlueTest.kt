package dev.quantumink.hermesgadget.mobile

import dev.quantumink.hermesgadget.client.Cue
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceNotice
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's glue between the microphone, the speaker and the Relay controller, driven in the order the main thread
 * sees it: the controller posts every view it publishes, and the press answer after the press's own STARTING view.
 */
class RelayVoiceGlueTest {
    private val id = "01a14d67-a300-7000-82db-24b5d053bde3"

    private class Mic : RelayHold.Port {
        val log = ArrayList<String>()
        var records = true
        override fun startMic(recording: RelayHold.Recording, id: String) {
            log.add("mic:start:$id")
        }
        override fun stopMic() {
            log.add("mic:stop")
        }
        override fun finishMic(): Boolean {
            log.add("mic:finish")
            return records
        }
        override fun cue(cue: Cue) {
            log.add("cue:$cue")
        }
        override fun cancel(id: String, why: VoiceNotice) {
            log.add("cancel:$why")
        }
        override fun started() {
            log.add("started")
        }
        override fun ended() {
            log.add("ended")
        }
    }

    private fun view(phase: VoicePhase, capture: String? = id, notice: VoiceNotice = VoiceNotice.NONE) =
        VoiceView(offered = true, phase = phase, capture = capture, notice = notice)

    /** Press: the STARTING view (posted inside the press) reaches the main thread first, then the answer. */
    private fun pressed(mic: Mic): Pair<RelayHold, RelayHold.Recording> {
        val hold = RelayHold(mic)
        val recording = hold.press(1)!!
        hold.follow(view(VoicePhase.STARTING))
        hold.answered(recording, id, live = true)
        return hold to recording
    }

    @Test fun aRefusedStartStopsTheMicrophoneAndPlaysTheCancelCue() {
        val mic = Mic()
        val (hold, _) = pressed(mic)
        assertEquals(listOf("mic:start:$id"), mic.log)
        // The server answers `busy` (or rate_limited, or the start times out): the next view is IDLE without the capture.
        hold.follow(view(VoicePhase.IDLE, null, VoiceNotice.BUSY))
        assertEquals(listOf("mic:start:$id", "mic:stop", "cue:CANCEL", "ended"), mic.log)
        assertNull(hold.current)
        // Nothing is left that a release could send.
        assertFalse(hold.release())
    }

    @Test fun theMicrophoneKeepsRecordingWhileItsCaptureStartsOrRecords() {
        val mic = Mic()
        val (hold, recording) = pressed(mic)
        hold.follow(view(VoicePhase.STARTING))
        hold.follow(view(VoicePhase.RECORDING))
        hold.micStarted(recording, live = true)
        assertEquals(listOf("mic:start:$id", "started", "cue:START"), mic.log)
        assertEquals(recording, hold.current)
    }

    @Test fun theControllerEndingTheUploadAtItsBoundFinishesTheMicrophone() {
        val mic = Mic()
        val (hold, _) = pressed(mic)
        hold.follow(view(VoicePhase.SENDING))
        assertEquals(listOf("mic:start:$id", "mic:stop", "cue:FINISH", "ended"), mic.log)
    }

    @Test fun releaseSendsAndAReleaseBeforeTheAnswerCancelsAsTooShort() {
        val mic = Mic()
        val (hold, _) = pressed(mic)
        assertTrue(hold.release())
        assertEquals(listOf("mic:start:$id", "mic:finish", "cue:FINISH", "ended"), mic.log)

        val early = Mic()
        val second = RelayHold(early)
        val recording = second.press(1)!!
        assertTrue(second.release())
        second.answered(recording, id, live = true)
        assertEquals(listOf("ended", "cancel:TOO_SHORT", "ended"), early.log)
        assertNull(second.current)
    }

    @Test fun aStaleOrCancelledPressIsCancelledAndNeverOpensTheMicrophone() {
        val mic = Mic()
        val hold = RelayHold(mic)
        val recording = hold.press(1)!!
        assertTrue(hold.cancel())
        hold.answered(recording, id, live = true)
        assertEquals(listOf("mic:stop", "ended", "cancel:NONE"), mic.log)

        val hidden = Mic()
        val other = RelayHold(hidden)
        val again = other.press(1)!!
        other.answered(again, id, live = false)
        assertEquals(listOf("cancel:NONE"), hidden.log)
    }

    @Test fun aPressNoSessionTookEndsTheAttemptSoTheNextPressWorks() {
        val mic = Mic()
        val hold = RelayHold(mic)
        val recording = hold.press(1)!!
        assertNull(hold.press(1))
        hold.abandon(recording)
        assertEquals(listOf("ended"), mic.log)
        assertTrue(hold.press(2) != null)
    }

    @Test fun aMicrophoneFailureCancelsWithItsNotice() {
        val mic = Mic()
        val (hold, recording) = pressed(mic)
        hold.micFailed(recording)
        assertEquals(
            listOf("mic:start:$id", "mic:stop", "cancel:MIC_FAILED", "cue:CANCEL", "ended"),
            mic.log
        )
    }

    // -- speech -------------------------------------------------------------------------------------------------

    private class Speaker : RelaySpeechOwner.Port {
        val log = ArrayList<String>()
        override fun start() {
            log.add("start")
        }
        override fun offer(pcm: ByteArray) {
            log.add("offer:${pcm.size}")
        }
        override fun finish() {
            log.add("finish")
        }
        override fun stop() {
            log.add("stop")
        }
        override fun decline(speech: Long) {
            log.add("decline:$speech")
        }
    }

    @Test fun aReplyThePhoneDoesNotPlayIsDeclinedSoTheControllerStopsSpeaking() {
        val speaker = Speaker()
        val owner = RelaySpeechOwner(speaker)
        // A recording is live (or the session was hidden) when the reply starts: the controller must hear about it.
        owner.begin(7, playable = false)
        assertEquals(listOf("decline:7"), speaker.log)
        assertNull(owner.speech)
        owner.audio(7, ByteArray(4), live = true)
        assertEquals(listOf("decline:7"), speaker.log)
    }

    @Test fun onlyTheOwningSpeechPlaysAndAPhoneStopReleasesItOnce() {
        val speaker = Speaker()
        val owner = RelaySpeechOwner(speaker)
        owner.begin(8, playable = true)
        owner.audio(8, ByteArray(4), live = true)
        owner.audio(7, ByteArray(2), live = true)
        owner.audio(8, ByteArray(6), live = false)
        owner.end(8, live = true)
        assertEquals(listOf("start", "offer:4", "finish"), speaker.log)
        assertEquals(8L, owner.released())
        assertNull(owner.released())
        // The controller's own stop of a released or older generation changes nothing.
        owner.stop(8)
        assertEquals(listOf("start", "offer:4", "finish"), speaker.log)
        owner.begin(9, playable = true)
        owner.stop(9)
        assertEquals(listOf("start", "offer:4", "finish", "start", "stop"), speaker.log)
        assertNull(owner.speech)
    }

    // -- the Relay draft ------------------------------------------------------------------------------------

    private val item = ConversationItem("3ff4ef74-af70-4efc-a3d4-e797b98a4dea", "Plan", 1, true)
    private val other = ConversationItem("150a3e5a-3f41-48b5-85b6-b63879fa6274", "Other", 1, true)

    private fun selected(conversation: ConversationItem?) = RelayUiState(
        enabled = true,
        phase = if (conversation == null) RelayPhase.READY else RelayPhase.SELECTED,
        selected = conversation,
        canSend = conversation != null
    )

    @Test fun aTranscriptStaysInTheRelayDraftAndIsNeverSentToTheStockChat() {
        val draft = RelayDraft()
        draft.follow(item.id)
        draft.transcript("SECRET-TRANSCRIPT words")
        val inside = PhoneConversationState(relay = selected(item), draft = "", relayDraft = draft.text)
        assertEquals("SECRET-TRANSCRIPT words", PhoneRelay.sendable(inside))
        // After a leave the stock composer is back: Send there sends only the stock draft, never the transcript.
        draft.follow(null)
        val left = inside.copy(relay = selected(null), draft = "stock words")
        assertEquals("stock words", PhoneRelay.sendable(left))
        val empty = left.copy(draft = "")
        assertEquals("", PhoneRelay.sendable(empty))
        // The Relay draft waits for its own conversation and is shown there again.
        assertEquals("SECRET-TRANSCRIPT words", draft.text)
        draft.follow(item.id)
        assertEquals("SECRET-TRANSCRIPT words", draft.text)
    }

    @Test fun anotherSelectedConversationDropsTheRelayDraft() {
        val draft = RelayDraft()
        draft.edit("typed before the attach finished")
        draft.follow(item.id)
        assertEquals("typed before the attach finished", draft.text)
        draft.transcript("and spoken")
        draft.follow(other.id)
        assertEquals("", draft.text)
        assertEquals(other.id, draft.conversation)
    }

    @Test fun aSentRelayDraftClearsUnlessItWasEditedMeanwhile() {
        val draft = RelayDraft()
        draft.edit("hello")
        draft.sent("hello")
        assertEquals("", draft.text)
        draft.edit("hello again")
        draft.sent("hello")
        assertEquals("hello again", draft.text)
        draft.edit("x".repeat(9000))
        assertEquals(RelayDraft.MAX, draft.text.length)
    }

    @Test fun pendingItemsAndDelayedResultsAreWordedForWhatTheyAre() {
        assertTrue(voiceNoticeText(VoiceNotice.PENDING_ITEMS).contains("pending items"))
        assertFalse(voiceNoticeText(VoiceNotice.PENDING_ITEMS).contains("voice notes"))
        assertTrue(voiceNoticeText(VoiceNotice.PENDING_REVIEW).contains("voice notes"))
        assertTrue(voiceNoticeText(VoiceNotice.RESULT_DELAYED).contains("Nothing was sent"))
    }
}
