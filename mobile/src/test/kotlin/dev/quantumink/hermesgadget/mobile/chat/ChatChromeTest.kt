package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.protocol.ConnectionState
import dev.quantumink.hermesgadget.protocol.ConnectionStatus
import dev.quantumink.hermesgadget.protocol.ConversationState
import dev.quantumink.hermesgadget.protocol.Endpoint
import dev.quantumink.hermesgadget.protocol.EndpointProfile
import dev.quantumink.hermesgadget.protocol.relay.session.ConversationItem
import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.TurnView
import dev.quantumink.hermesgadget.protocol.relay.state.TurnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChromeTest {
    private val tls = EndpointProfile(Endpoint.parse("wss://box.example.test/gadget"), "Example box", "token")
    private val plain = EndpointProfile(
        Endpoint.parse("ws://192.168.1.5:8080", privateNetwork = true, cleartextAccepted = true),
        "Example box",
        "token"
    )

    private fun state(
        status: ConnectionStatus = ConnectionStatus.PAIRED,
        phase: RelayPhase = RelayPhase.READY,
        profile: EndpointProfile = tls,
        relay: RelayUiState = RelayUiState(phase = phase),
        conversation: ConversationState = ConversationState(),
        speaking: Boolean = false
    ) = PhoneConversationState(
        profile = profile,
        connection = ConnectionState(status = status, conversation = conversation),
        relay = relay,
        speaking = speaking
    )

    private fun turn(
        status: TurnStatus,
        check: Boolean = true,
        resend: Boolean = true,
        abandon: Boolean = true,
        previous: Boolean = false
    ) = TurnView("req-1", status, "Hello", 0L, check, resend, abandon, previous)

    @Test
    fun profileChangedBeatsOffline() {
        val banner = chatBanner(state(ConnectionStatus.OFFLINE, RelayPhase.REVIEW_REQUIRED))!!
        assertEquals(BannerKind.PROFILE_CHANGED, banner.kind)
        assertEquals(BannerAction.REVIEW, banner.action)
    }

    @Test
    fun offlineOnTlsOffersConnect() {
        val banner = chatBanner(state(ConnectionStatus.OFFLINE))!!
        assertEquals(BannerKind.OFFLINE, banner.kind)
        assertEquals(BannerAction.CONNECT, banner.action)
    }

    @Test
    fun offlineWithoutTlsHasNoActionAndExplains() {
        val banner = chatBanner(state(ConnectionStatus.ERROR, profile = plain))!!
        assertNull(banner.action)
        assertEquals("Phone conversations require a wss endpoint.", banner.text)
    }

    @Test
    fun readyHasNoBanner() {
        assertNull(chatBanner(state()))
    }

    @Test
    fun stoppedOffersAllowAgain() {
        val banner = chatBanner(state(phase = RelayPhase.STOPPED))!!
        assertEquals(BannerKind.ACCESS_REMOVED, banner.kind)
        assertEquals(BannerAction.ALLOW_AGAIN, banner.action)
    }

    @Test
    fun unsavedOffersSaveAgain() {
        val banner = chatBanner(state(relay = RelayUiState(phase = RelayPhase.READY, unsaved = true)))!!
        assertEquals(BannerKind.UNSAVED, banner.kind)
        assertEquals(BannerAction.SAVE_AGAIN, banner.action)
    }

    @Test
    fun refreshOwedIsOneBannerBelowUnsavedThatRetriesTheRefresh() {
        val selected = ConversationItem("c1", "Dentist reschedule", 0L, true)
        val owed = RelayUiState(phase = RelayPhase.SELECTED, selected = selected, refreshOwed = true)
        val banner = chatBanner(state(relay = owed))!!
        assertEquals(BannerKind.REFRESH, banner.kind)
        assertEquals(BannerAction.REFRESH, banner.action)
        assertEquals("This conversation view still needs a refresh.", banner.text)
        assertEquals(BannerKind.UNSAVED, chatBanner(state(relay = owed.copy(unsaved = true)))!!.kind)
        // A refresh already in flight, or no open conversation, owes nothing to retry.
        assertNull(chatBanner(state(relay = owed.copy(busy = true))))
        assertNull(chatBanner(state(relay = owed.copy(selected = null))))
        // It outranks the plain notices it would otherwise sit beside.
        val s = state(relay = owed).let { it.copy(connection = it.connection.copy(error = "Link dropped")) }
        assertEquals(BannerKind.REFRESH, chatBanner(s)!!.kind)
    }

    @Test
    fun noticeFallsBackToConnectionError() {
        val s = state().let { it.copy(error = "", connection = it.connection.copy(error = "Link dropped")) }
        val banner = chatBanner(s)!!
        assertEquals(BannerKind.NOTICE, banner.kind)
        assertEquals("Link dropped", banner.text)
    }

    @Test
    fun oneFailedDeleteIsNotABannerTwoAre() {
        assertNull(chatBanner(state(), failedDeletes = 1))
        val banner = chatBanner(state(), failedDeletes = 2)!!
        assertEquals("2 conversations weren't deleted", banner.text)
        assertEquals(BannerAction.SHOW, banner.action)
    }

    @Test
    fun oneDeleteNeverSentIsABanner() {
        val banner = chatBanner(state(relay = RelayUiState(phase = RelayPhase.READY, deletesNotSent = 1)))!!
        assertEquals(BannerKind.DELETE_FAILED, banner.kind)
        assertEquals("1 conversation wasn't deleted", banner.text)
        assertEquals(BannerAction.SHOW, banner.action)
    }

    @Test
    fun failedAndNeverSentDeletesAddUp() {
        val relay = RelayUiState(phase = RelayPhase.READY, deletesNotSent = 2)
        assertEquals("3 conversations weren't deleted", chatBanner(state(relay = relay), failedDeletes = 1)!!.text)
    }

    @Test
    fun speakingBeatsTitle() {
        val relay = RelayUiState(
            phase = RelayPhase.SELECTED,
            selected = ConversationItem("c1", "Dentist reschedule", 0L, true)
        )
        assertEquals("Speaking…", chatStatusLine(state(relay = relay, speaking = true)))
    }

    @Test
    fun promptWaitingSaysNeedsYourOk() {
        val prompt = dev.quantumink.hermesgadget.protocol.Prompt("p", "Ada", "Allow?", 0L, null)
        val s = state(conversation = ConversationState(prompt = prompt, canAnswer = true))
        assertEquals("Needs your OK", chatStatusLine(s))
    }

    @Test
    fun idleSavedShowsTitle() {
        val relay = RelayUiState(
            phase = RelayPhase.SELECTED,
            selected = ConversationItem("c1", "Dentist reschedule", 0L, true)
        )
        assertEquals("Dentist reschedule", chatStatusLine(state(relay = relay)))
    }

    @Test
    fun idleQuickChat() {
        assertEquals("Quick chat", chatStatusLine(state()))
    }

    @Test
    fun offlineAndConnectingLines() {
        assertEquals("Offline", chatStatusLine(state(ConnectionStatus.OFFLINE)))
        assertEquals("Connecting…", chatStatusLine(state(ConnectionStatus.CONNECTING)))
    }

    @Test
    fun uncertainWithAllFlags() {
        assertEquals(
            BubbleStatus("Not confirmed", listOf(TurnAction.CHECK, TurnAction.SEND_AGAIN, TurnAction.STOP_TRACKING)),
            bubbleStatus(turn(TurnStatus.UNCERTAIN))
        )
    }

    @Test
    fun uncertainWithNoFlags() {
        val status = bubbleStatus(turn(TurnStatus.UNCERTAIN, check = false, resend = false, abandon = false))
        assertEquals("Not confirmed", status.text)
        assertTrue(status.actions.isEmpty())
    }

    @Test
    fun completedIsAnswered() {
        assertEquals(BubbleStatus("Answered", emptyList()), bubbleStatus(turn(TurnStatus.FINISHED_COMPLETED)))
    }

    @Test
    fun previousProfileClears() {
        assertEquals(
            BubbleStatus("From an earlier profile", listOf(TurnAction.CLEAR)),
            bubbleStatus(turn(TurnStatus.RUNNING, previous = true))
        )
    }

    @Test
    fun unknownOutcomeAndRefusedFollowRuling() {
        assertEquals(
            BubbleStatus("Finished, outcome unknown", listOf(TurnAction.CHECK, TurnAction.STOP_TRACKING)),
            bubbleStatus(turn(TurnStatus.TERMINAL_UNKNOWN_OUTCOME))
        )
        assertEquals(BubbleStatus("Refused", listOf(TurnAction.SEND_AGAIN)), bubbleStatus(turn(TurnStatus.REFUSED)))
    }

    @Test
    fun everyTurnStatusHasText() {
        TurnStatus.entries.forEach {
            assertNotNull(it.name, bubbleStatus(turn(it)).text.takeIf { t -> t.isNotBlank() })
        }
    }

    @Test
    fun `status opens the sheet from the connection, not from the rendered text`() {
        val titled = state(
            relay = RelayUiState(
                phase = RelayPhase.SELECTED,
                selected = ConversationItem("c1", "Offline", 0L, true)
            )
        )
        assertEquals("Offline", chatStatusLine(titled))
        assertTrue(!statusOpensSheet(titled))
        assertTrue(statusOpensSheet(state(status = ConnectionStatus.OFFLINE)))
        assertTrue(statusOpensSheet(state(status = ConnectionStatus.ERROR)))
        assertTrue(statusOpensSheet(state(status = ConnectionStatus.CONNECTING)))
    }
}
