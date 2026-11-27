package dev.quantumink.hermesgadget.protocol.relay

import dev.quantumink.hermesgadget.protocol.relay.session.Dto
import dev.quantumink.hermesgadget.protocol.relay.voice.VoiceVectors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The voice binary seam of the REAL [dev.quantumink.hermesgadget.protocol.DirectConnection] over the in-memory socket
 * fixture: channel 5 reaches only the sink opened for its socket generation, never the stock conversation, and a full
 * uplink queue is backpressure, not a socket failure (design §4.1 layer 4, §7.3).
 */
class RelayVoiceSocketTest {
    private val downlink: List<ByteArray> by lazy {
        val frames = VoiceVectors.binary("v4-output-speak-live.json").single()["frames"] as
            kotlinx.serialization.json.JsonArray
        frames.map {
            VoiceVectors.hex(
                (it as kotlinx.serialization.json.JsonObject)["raw_hex"]!!.jsonPrimitive.content
            )
        }
    }

    private fun ready(h: RelayConnectionHarness): RelaySocketFixture.Peer {
        h.connection.connect()
        h.awaitState<RelayChannelState.LoadingInfo>()
        val peer = h.fixture.latest
        val info = peer.nextRequest()
        peer.reply(info["id"]!!.jsonPrimitive.content, Dto.info().toWire())
        h.awaitState<RelayChannelState.Ready>()
        h.awaitConnected()
        return peer
    }

    /** Waits until the connection's serial queue ran everything queued before (a stock text round trip). */
    private fun drain(h: RelayConnectionHarness) {
        h.connection.text("").get(5, TimeUnit.SECONDS)
    }

    @Test(timeout = 60000)
    fun channelFiveReachesOnlyTheOpenSinkOfItsGenerationAndNeverTheStockConversation() {
        RelayConnectionHarness(RelaySocketFixture()).use { h ->
            val peer = ready(h)
            val before = h.connectionStates.last().conversation
            // Not opened yet: the frame is dropped and counted, nothing else changes.
            peer.deliverBinary(downlink[0])
            drain(h)
            assertEquals(1L, h.connection.droppedVoiceFrames)
            val received = LinkedBlockingQueue<ByteArray>()
            val generation = h.transport.generation
            assertTrue(h.transport.openVoice(generation) { received.add(it) })
            for (frame in downlink) peer.deliverBinary(frame)
            drain(h)
            assertEquals(downlink.size, received.size)
            for (frame in downlink) assertArrayEquals(frame, received.poll())
            val after = h.connectionStates.last().conversation
            assertEquals(before.mode, after.mode)
            assertEquals(before.reply, after.reply)
            // A stale generation cannot open the sink.
            assertFalse(h.transport.openVoice(generation + 1) { })
            h.transport.closeVoice()
            peer.deliverBinary(downlink[0])
            drain(h)
            assertNull(received.poll())
            assertEquals(2L, h.connection.droppedVoiceFrames)
        }
    }

    @Test(timeout = 60000)
    fun uplinkFramesAreWrittenOnTheirGenerationAndAFullQueueIsBackpressureNotFailure() {
        RelayConnectionHarness(RelaySocketFixture()).use { h ->
            val peer = ready(h)
            val generation = h.transport.generation
            val frame = byteArrayOf(5, 1, 0, 0, 2, 0, 0)
            // Before the sink is open nothing is written.
            assertEquals(VoiceSend.CLOSED, h.transport.sendVoice(generation, frame))
            assertTrue(h.transport.openVoice(generation) { })
            assertEquals(VoiceSend.SENT, h.transport.sendVoice(generation, frame))
            assertArrayEquals(frame, peer.binary.single())
            peer.queued = 32_001
            assertEquals(VoiceSend.BACKPRESSURE, h.transport.sendVoice(generation, frame))
            assertEquals(1, peer.binary.size)
            assertFalse(peer.cancelled)
            peer.queued = 0
            assertEquals(VoiceSend.CLOSED, h.transport.sendVoice(generation + 1, frame))
            // The socket generation ends: the sink is withdrawn with it.
            peer.serverClose()
            h.awaitState<RelayChannelState.Closed>()
            assertEquals(VoiceSend.CLOSED, h.transport.sendVoice(generation, frame))
        }
    }

    @Test(timeout = 60000)
    fun aConnectionWithoutRelayRoutesChannelFiveExactlyAsBeforeAndHasNoVoice() {
        RelayConnectionHarness(RelaySocketFixture(relayMember = null), optIn = false).use { h ->
            h.connection.connect()
            h.awaitConnected()
            val peer = h.fixture.latest
            peer.deliverBinary(downlink[0])
            drain(h)
            assertNull(h.connection.relayTransport)
            // The stock parser ignores an unknown channel as it always did; the voice counter is not even consulted.
            assertEquals(0L, h.connection.droppedVoiceFrames)
        }
    }
}
