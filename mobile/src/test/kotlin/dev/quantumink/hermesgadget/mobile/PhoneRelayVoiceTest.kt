package dev.quantumink.hermesgadget.mobile

import dev.quantumink.hermesgadget.protocol.relay.session.VoiceNotice
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's side of Relay hold-to-talk, as pure seams: when the microphone follows the controller, drafts, and the words shown. */
class PhoneRelayVoiceTest {
    private val id = "01a14d67-a300-7000-82db-24b5d053bde3"

    private fun view(phase: VoicePhase, capture: String? = id) =
        VoiceView(offered = true, phase = phase, capture = capture)

    @Test fun theMicrophoneKeepsRunningWhileItsOwnCaptureStartsOrRecords() {
        for (phase in listOf(VoicePhase.STARTING, VoicePhase.RECORDING)) {
            assertEquals(PhoneRelay.MicFollow.KEEP, PhoneRelay.micFollow(id, true, view(phase)))
            assertEquals(PhoneRelay.MicFollow.KEEP, PhoneRelay.micFollow(id, false, view(phase)))
        }
    }

    @Test fun aViewFromBeforeThePressNeverStopsTheMicrophone() {
        assertEquals(
            PhoneRelay.MicFollow.KEEP,
            PhoneRelay.micFollow(id, false, view(VoicePhase.IDLE, null))
        )
    }

    @Test fun theControllerEndingTheUploadStopsTheMicrophone() {
        // Its own bound reached: the upload is being sent.
        assertEquals(
            PhoneRelay.MicFollow.FINISH,
            PhoneRelay.micFollow(id, true, view(VoicePhase.SENDING))
        )
        // Dropped (binding lost, slow uplink, hidden): nothing is sent.
        assertEquals(
            PhoneRelay.MicFollow.CANCEL,
            PhoneRelay.micFollow(id, true, view(VoicePhase.IDLE, null))
        )
        assertEquals(
            PhoneRelay.MicFollow.CANCEL,
            PhoneRelay.micFollow(id, true, view(VoicePhase.RECORDING, "another"))
        )
    }

    @Test fun aDraftJoinsWhatWasTypedAndIsBounded() {
        assertEquals("hello there", PhoneRelay.mergeDraft("", "hello there"))
        assertEquals("note: hello", PhoneRelay.mergeDraft("note:  ", "hello"))
        assertEquals(8192, PhoneRelay.mergeDraft("x".repeat(8000), "y".repeat(500)).length)
    }

    @Test fun everyVoiceNoticeHasPlainTruthfulWords() {
        for (notice in VoiceNotice.entries) {
            assertEquals(notice.name, notice == VoiceNotice.NONE, voiceNoticeText(notice).isEmpty())
        }
        // Billing is stated as reported: may-be-billed outcomes say so, not-billed ones never claim a charge.
        for (billed in listOf(
            VoiceNotice.FAILED_MAY_BE_BILLED,
            VoiceNotice.UNKNOWN_MAY_BE_BILLED
        )) {
            assertTrue(voiceNoticeText(billed).contains("may have been charged"))
        }
        for (plain in listOf(
            VoiceNotice.TOO_SHORT,
            VoiceNotice.NOT_SENT,
            VoiceNotice.LOST_NOT_BILLED,
            VoiceNotice.FAILED_NOT_BILLED,
            VoiceNotice.UPLINK_SLOW
        )) {
            assertFalse(plain.name, voiceNoticeText(plain).contains("charged"))
        }
        // Nothing that did not send is ever worded as sent.
        assertTrue(voiceNoticeText(VoiceNotice.DRAFT_OFFERED).contains("not sent"))
        for (phase in VoicePhase.entries) assertTrue(voiceStatusText(phase).isNotBlank())
        assertTrue(VOICE_TYPE_INSTEAD.contains("type instead"))
    }
}
