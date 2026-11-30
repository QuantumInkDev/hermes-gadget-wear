package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteDrainTest {
    private var now = 1_000L
    private val drain = DeleteDrain({ now })

    @Test
    fun closesWhenWorkDone() {
        assertFalse(drain.draining)
        drain.begin()
        assertTrue(drain.draining)
        assertFalse(drain.shouldClose(deleteWorkPending = true))
        now += 2_000
        assertFalse(drain.shouldClose(deleteWorkPending = true))
        assertTrue(drain.shouldClose(deleteWorkPending = false))
    }

    @Test
    fun closesAtGrace() {
        assertEquals(15_000L, DELETE_GRACE_MS)
        drain.begin()
        now += 14_999
        assertFalse(drain.shouldClose(deleteWorkPending = true))
        // Leaving again during the drain never extends it.
        drain.begin()
        now += 1
        assertTrue(drain.shouldClose(deleteWorkPending = true))
    }

    @Test
    fun cancelStopsDrain() {
        drain.begin()
        drain.cancel()
        assertFalse(drain.draining)
        // A late answer or the timer, after the chat came back, closes nothing.
        assertFalse(drain.shouldClose(deleteWorkPending = false))
        now += 60_000
        assertFalse(drain.shouldClose(deleteWorkPending = true))
        // The next leave is a new drain with its own grace.
        drain.begin()
        now += 14_999
        assertFalse(drain.shouldClose(deleteWorkPending = true))
    }

    @Test
    fun noDrainWhenNoWork() {
        drain.begin()
        assertTrue(drain.shouldClose(deleteWorkPending = false))
    }

    private fun relay(
        phase: RelayPhase = RelayPhase.READY,
        pending: Boolean = false,
        voice: VoicePhase = VoicePhase.IDLE
    ) = RelayUiState(phase = phase, deleteWorkPending = pending, voice = VoiceView(phase = voice))

    @Test
    fun leavingKeepsTheConnectionOnlyForDeleteWork() {
        // Nothing to send: the connection closes at once, as before.
        assertFalse(drainOnLeave(false, relay(), relaySocket = true, recording = false))
        // An Undo batch committed on leaving, or deletes still going.
        assertTrue(drainOnLeave(true, relay(), relaySocket = true, recording = false))
        assertTrue(drainOnLeave(false, relay(pending = true), relaySocket = true, recording = false))
        assertTrue(drainOnLeave(true, relay(RelayPhase.SELECTED), relaySocket = true, recording = false))
        // No Relay on this socket, or the channel is not up: nothing could be sent.
        assertFalse(drainOnLeave(true, relay(pending = true), relaySocket = false, recording = false))
        assertFalse(drainOnLeave(true, relay(RelayPhase.CONNECTING, true), relaySocket = true, recording = false))
        assertFalse(drainOnLeave(true, relay(RelayPhase.STOPPED, true), relaySocket = true, recording = false))
        // A microphone in use (stock or Relay) always closes at once.
        assertFalse(drainOnLeave(true, relay(pending = true), relaySocket = true, recording = true))
        for (voice in VoicePhase.entries - VoicePhase.IDLE) {
            assertFalse(
                voice.name,
                drainOnLeave(true, relay(pending = true, voice = voice), relaySocket = true, recording = false)
            )
        }
    }

    @Test
    fun deleteWorkCountsOnlyWhileTheChannelIsUp() {
        for (phase in RelayPhase.entries) {
            val up = phase in setOf(RelayPhase.READY, RelayPhase.SELECTED, RelayPhase.ATTACHING)
            assertEquals(phase.name, up, deletesCanFinish(relay(phase, pending = true)))
            assertFalse(phase.name, deletesCanFinish(relay(phase, pending = false)))
        }
    }

    @Test
    fun drainingObserverWritesNothing() {
        assertEquals(StockObservation.WRITE, stockObservation(live = true, draining = false))
        assertEquals(StockObservation.WRITE, stockObservation(live = true, draining = true))
        assertEquals(StockObservation.HOLD, stockObservation(live = false, draining = true))
        assertEquals(StockObservation.IGNORE, stockObservation(live = false, draining = false))
    }
}
