package dev.quantumink.hermesgadget.mobile

import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Opening a chat and pressing the microphone while it is not connected, as pure seams. Nothing here opens a socket. */
class PhoneReconnectTest {
    @Test fun aProfileThisPhoneAlreadyKnowsReconnectsWhenItsChatOpens() {
        assertTrue(PhoneReconnect.onOpen(known = true, active = true, ConnectionStatus.OFFLINE, networkPermitted = true))
    }

    @Test fun aNewProfileStillWaitsForConnectSoReviewAloneNeverEnrolls() {
        assertFalse(PhoneReconnect.onOpen(known = false, active = true, ConnectionStatus.OFFLINE, networkPermitted = true))
    }

    @Test fun openingNeverRestartsAConnectionInProgressOrAHiddenChat() {
        for (status in ConnectionStatus.entries - ConnectionStatus.OFFLINE) {
            assertFalse(status.name, PhoneReconnect.onOpen(known = true, active = true, status, networkPermitted = true))
        }
        assertFalse(PhoneReconnect.onOpen(known = true, active = false, ConnectionStatus.OFFLINE, networkPermitted = true))
    }

    @Test fun withoutLocalNetworkPermissionOpeningLeavesItToConnect() {
        // The permission prompt belongs to the Connect control; opening a chat never raises it.
        assertFalse(PhoneReconnect.onOpen(known = true, active = true, ConnectionStatus.OFFLINE, networkPermitted = false))
    }

    @Test fun theMicrophoneConnectsAChatThatIsOfflineOrFailed() {
        assertTrue(PhoneReconnect.micConnects(visible = true, ConnectionStatus.OFFLINE))
        assertTrue(PhoneReconnect.micConnects(visible = true, ConnectionStatus.ERROR))
        for (status in listOf(
            ConnectionStatus.CONNECTING,
            ConnectionStatus.PAIRING,
            ConnectionStatus.PAIRED,
            ConnectionStatus.RETRYING
        )) {
            assertFalse(status.name, PhoneReconnect.micConnects(visible = true, status))
        }
        assertFalse(PhoneReconnect.micConnects(visible = false, ConnectionStatus.OFFLINE))
    }

    @Test fun theHintUnderTheMicrophoneSaysWhyItCannotRecordYet() {
        assertEquals("Hold to talk · slide left to cancel", PhoneReconnect.micHint(false, ConnectionStatus.PAIRED))
        assertEquals("Slide left to cancel · release to send", PhoneReconnect.micHint(true, ConnectionStatus.PAIRED))
        assertEquals("Offline · tap the mic to connect", PhoneReconnect.micHint(false, ConnectionStatus.OFFLINE))
        assertEquals("Offline · tap the mic to connect", PhoneReconnect.micHint(false, ConnectionStatus.ERROR))
        assertEquals("Connecting…", PhoneReconnect.micHint(false, ConnectionStatus.CONNECTING))
        assertEquals("Reconnecting…", PhoneReconnect.micHint(false, ConnectionStatus.RETRYING))
        assertEquals("Waiting for pairing approval", PhoneReconnect.micHint(false, ConnectionStatus.PAIRING))
        // Without a connect action the hint never promises one.
        assertEquals("Offline", PhoneReconnect.micHint(false, ConnectionStatus.OFFLINE, connectable = false))
    }

    @Test fun repliesAreLabeledWithTheBotsNameNotHermes() {
        assertEquals("Akuma, the Critic", speakerName("Akuma, the Critic", "Akuma"))
        assertEquals("Akuma", speakerName(" ", "Akuma"))
        assertEquals("Akuma", speakerName(null, "Akuma"))
        assertEquals("Hermes", speakerName(null, null))
        assertEquals("Hermes", speakerName("", " "))
    }
}
