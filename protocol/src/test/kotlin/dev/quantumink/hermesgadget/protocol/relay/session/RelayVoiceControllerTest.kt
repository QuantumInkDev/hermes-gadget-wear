package dev.quantumink.hermesgadget.protocol.relay.session

import dev.quantumink.hermesgadget.protocol.relay.ReceiptStatus
import dev.quantumink.hermesgadget.protocol.relay.RelayCallResult
import dev.quantumink.hermesgadget.protocol.relay.RelayChannelState
import dev.quantumink.hermesgadget.protocol.relay.RelayRefusal
import dev.quantumink.hermesgadget.protocol.relay.RequestId
import dev.quantumink.hermesgadget.protocol.relay.VoiceSend
import dev.quantumink.hermesgadget.protocol.relay.voice.CaptureLifecycle
import dev.quantumink.hermesgadget.protocol.relay.voice.VoiceVectors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Canonical voice in the phone's Relay controller (plan V5): the production [RelayController] over the real codec, the
 * real capture ledger and turn ledger, and a scripted transport. Every server answer is a CAPTURED result body from
 * `relay-voice-v1/` (registered stack), with only its identifiers readdressed to the ids this client minted; the uplink
 * frames are compared byte for byte with the captured uplink frames.
 */
class RelayVoiceControllerTest {
    private class Spoken : VoiceSpeaker {
        val log = ArrayList<String>()
        val audio = ArrayList<ByteArray>()
        override fun begin(speech: Long) {
            log.add("begin:$speech")
        }
        override fun audio(speech: Long, pcm: ByteArray) {
            log.add("audio:$speech")
            audio.add(pcm)
        }
        override fun end(speech: Long) {
            log.add("end:$speech")
        }
        override fun stop(speech: Long) {
            log.add("stop:$speech")
        }
    }

    private val inputMethods = listOf(
        "relay.voice.info",
        "relay.voice.capture.start",
        "relay.voice.capture.finish",
        "relay.voice.capture.result",
        "relay.voice.capture.discard"
    )
    private val speakMethods = listOf("relay.voice.speak", "relay.voice.speak.stop")

    private fun captured(file: String, id: String): JsonObject =
        VoiceVectors.load(file).first { it.id == id }.result

    /** A captured result with only its identifiers moved to this session's ids (labelled readdressing, nothing else). */
    private fun readdress(result: JsonObject, vararg ids: Pair<String, Any>): JsonObject =
        JsonObject(
            result + ids.map { (name, value) ->
                name to if (value is Int) JsonPrimitive(value) else JsonPrimitive(value.toString())
            }
        )

    /** The 640-byte PCM payload of the captured uplink (`uplink-pcm/stream`, 13 frames, seq 0..12). */
    private val capturedUplink: List<ByteArray> by lazy {
        VoiceVectors.binary("v4-input-uplink-pcm.json").filter {
            it["case"]?.jsonPrimitive?.content == "uplink-pcm/stream" && "raw_hex" in it
        }.map { VoiceVectors.hex(it["raw_hex"]!!.jsonPrimitive.content) }
    }

    private fun pcm(n: Int = 0): ByteArray =
        capturedUplink[n].copyOfRange(5, capturedUplink[n].size)

    private fun voiceReady(
        output: Boolean = false,
        fx: ControllerFixture = ControllerFixture()
    ): ControllerFixture {
        fx.enable()
        fx.connect(
            Dto.info(Dto.ALL_METHODS + inputMethods + if (output) speakMethods else emptyList())
        )
        fx.answer(
            "relay.voice.info",
            if (output) {
                captured("v4-output-info-both.json", "info/ok-input-and-output-server-and-client")
            } else {
                captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
            }
        )
        fx.listAnd(Dto.summary())
        fx.controller.select(Dto.conversation.value)
        fx.run()
        fx.attachTo(Dto.binding(1))
        return fx
    }

    private fun press(fx: ControllerFixture): String {
        var id: String? = null
        fx.controller.voicePress { id = it }
        fx.run()
        return requireNotNull(id) { "press refused: ${fx.ui.voice}" }
    }

    private fun audio(fx: ControllerFixture, capture: String, frames: Int, from: Int = 0) {
        for (n in from until from + frames) fx.controller.voiceAudio(capture, pcm(n % 13))
        fx.run()
    }

    private fun answerStart(fx: ControllerFixture) {
        val start = fx.transport.next("relay.voice.capture.start")
        fx.transport.reply(
            start,
            readdress(
                captured("v4-input-start.json", "start/ok-pcm16"),
                "capture_id" to start.params["capture_id"]!!.jsonPrimitive.content,
                "stream" to start.params["stream"]!!.jsonPrimitive.int
            )
        )
        fx.run()
    }

    private fun answerCapture(fx: ControllerFixture, method: String, file: String, id: String) {
        val call = fx.transport.next(method)
        fx.transport.reply(
            call,
            readdress(
                captured(file, id),
                "capture_id" to call.params["capture_id"]!!.jsonPrimitive.content,
                "conversation_id" to Dto.conversation.value
            )
        )
        fx.run()
    }

    /** Press, 13 captured frames, release, `finish` answered `queued`: the receipt read is outstanding. */
    private fun recordAndSeal(fx: ControllerFixture): String {
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 13)
        fx.controller.voiceRelease(capture)
        fx.run()
        answerCapture(
            fx,
            "relay.voice.capture.finish",
            "v4-input-uplink-pcm.json",
            "uplink-pcm/finish-ok-queued"
        )
        return capture
    }

    private fun sends(fx: ControllerFixture) = fx.log.filter {
        it.startsWith("send:") ||
            it == "commit"
    }

    @Test fun withoutVoiceMethodsNothingVoiceIsAskedAndTheMicrophoneStaysOff() {
        val fx = ControllerFixture()
        fx.enable()
        fx.connect()
        fx.listAnd(Dto.summary())
        fx.controller.select(Dto.conversation.value)
        fx.run()
        fx.attachTo(Dto.binding(1))
        assertTrue(fx.transport.methods().none { it.startsWith("relay.voice") })
        assertEquals(0, fx.transport.voiceOpens)
        assertFalse(fx.ui.voice.offered)
        assertFalse(fx.ui.micAvailable)
        fx.log.clear()
        var answer: String? = "unset"
        fx.controller.voicePress { answer = it }
        fx.run()
        assertNull(answer)
        assertTrue(sends(fx).isEmpty())
        // The typed composer is exactly as before.
        assertTrue(fx.ui.canSend)
    }

    @Test fun voiceInfoWithoutInputKeepsTheTypedOnlyState() {
        val fx = ControllerFixture()
        fx.enable()
        fx.connect(Dto.info(Dto.ALL_METHODS + inputMethods))
        fx.answer(
            "relay.voice.info",
            captured("v4-output-info-output-only.json", "info/ok-output-only-input-null")
        )
        fx.listAnd(Dto.summary())
        fx.controller.select(Dto.conversation.value)
        fx.run()
        fx.attachTo(Dto.binding(1))
        assertFalse(fx.ui.voice.offered)
        assertFalse(fx.ui.micAvailable)
        assertEquals(0, fx.transport.voiceOpens)
    }

    @Test fun holdSpeakAndReleaseSendsTheTranscriptAsExactlyOneTurnStoredFirst() {
        val fx = voiceReady()
        assertTrue(fx.ui.voice.offered)
        assertTrue(fx.ui.micAvailable)
        assertEquals(1, fx.transport.voiceOpens)
        fx.log.clear()
        val capture = press(fx)
        // Persist-before-start: the `recording` record is durable before `capture.start` is written.
        assertEquals(listOf("commit", "send:relay.voice.capture.start"), sends(fx))
        val record = fx.store.reread().snapshot.captures.records.single()
        assertEquals(capture, record.captureId)
        assertEquals(CaptureLifecycle.RECORDING.name, record.state)
        assertEquals(VoicePhase.STARTING, fx.ui.voice.phase)
        // Frames before the server accepted the capture wait locally (the server would drop them).
        audio(fx, capture, 3)
        assertTrue(fx.transport.voiceFrames.isEmpty())
        answerStart(fx)
        assertEquals(VoicePhase.RECORDING, fx.ui.voice.phase)
        assertEquals(3, fx.transport.voiceFrames.size)
        audio(fx, capture, 10, from = 3)
        assertEquals(13, fx.transport.voiceFrames.size)
        // Byte for byte the captured uplink (channel 5, kind 0x02, seq 0..12), apart from the stream this client chose.
        val stream = fx.frames(
            "relay.voice.capture.start"
        ).single().params["stream"]!!.jsonPrimitive.int
        for ((n, frame) in fx.transport.voiceFrames.withIndex()) {
            val expected = capturedUplink[n].copyOf().also { it[1] = stream.toByte() }
            assertArrayEquals("frame $n", expected, frame)
        }
        fx.log.clear()
        fx.controller.voiceRelease(capture)
        fx.run()
        // Persist-before-finish, with the upload's own counts (13 frames, 8,320 bytes = 260 ms).
        assertEquals(listOf("commit", "send:relay.voice.capture.finish"), sends(fx))
        val finish = fx.frames("relay.voice.capture.finish").single()
        assertEquals(13, finish.params["frames"]!!.jsonPrimitive.int)
        assertEquals(260, finish.params["duration_ms"]!!.jsonPrimitive.int)
        assertEquals(
            CaptureLifecycle.FINISHING.name,
            fx.store.reread().snapshot.captures.records.single().state
        )
        answerCapture(
            fx,
            "relay.voice.capture.finish",
            "v4-input-uplink-pcm.json",
            "uplink-pcm/finish-ok-queued"
        )
        assertEquals(VoicePhase.TRANSCRIBING, fx.ui.voice.phase)
        val poll = fx.transport.next("relay.voice.capture.result")
        assertEquals(10_000, poll.params["wait_ms"]!!.jsonPrimitive.int)
        fx.log.clear()
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        // ONE write holds the prepared turn and the capture link; only then is the turn written, then the server copy erased.
        assertEquals(
            listOf("commit", "send:relay.turn.submit", "send:relay.voice.capture.discard"),
            sends(fx)
        )
        val submit = fx.frames("relay.turn.submit").single()
        assertEquals("SECRET-TRANSCRIPT-4f1c9e", submit.params["text"]!!.jsonPrimitive.content)
        val stored = fx.store.reread().snapshot
        val turn = stored.ledger.turns.single()
        assertTrue(turn.sent)
        assertEquals("SECRET-TRANSCRIPT-4f1c9e", turn.text)
        val link = stored.captures.records.single()
        assertEquals(CaptureLifecycle.ADMITTING.name, link.state)
        assertEquals(turn.requestId, link.linkedRequest)
        // The user sees their words as their own message; the microphone waits for the answer, like stock.
        assertEquals("SECRET-TRANSCRIPT-4f1c9e", fx.ui.turns.single().preview)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertFalse(fx.ui.micAvailable)
        val requestId = RequestId.of(turn.requestId)!!
        fx.transport.reply(
            submit,
            Dto.receipt(requestId, ReceiptStatus.TERMINAL, "completed", 1).toWire()
        )
        fx.run()
        // The settled turn ends its capture; the plain record is forgotten and the microphone is free again.
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertTrue(fx.ui.micAvailable)
        assertEquals(1, fx.frames("relay.turn.submit").size)
        assertEquals(1, fx.frames("relay.voice.capture.finish").size)
        // Input only: no speech was asked.
        assertTrue(fx.frames("relay.voice.speak").isEmpty())
    }

    @Test fun aLostReceiptIsReadAgainAndNeverTranscribedOrSubmittedTwice() {
        val fx = voiceReady()
        recordAndSeal(fx)
        fx.transport.timeout(fx.transport.next("relay.voice.capture.result"))
        fx.advanceTime(10_000)
        val again = fx.frames("relay.voice.capture.result")
        assertEquals(2, again.size)
        assertEquals(again[0].params["capture_id"], again[1].params["capture_id"])
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        assertEquals(1, fx.frames("relay.turn.submit").size)
        assertEquals(1, fx.frames("relay.voice.capture.finish").size)
        assertEquals(1, fx.frames("relay.voice.capture.start").size)
    }

    @Test fun aFinishThatNeverLeftIsWrittenAgainUnchangedNotReadAsLost() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 13)
        fx.controller.voiceRelease(capture)
        fx.run()
        val first = fx.transport.next("relay.voice.capture.finish")
        first.answered = true
        first.deliver(RelayCallResult.Refused(RelayRefusal.TOO_MANY_OUTSTANDING))
        fx.run()
        assertTrue(fx.frames("relay.voice.capture.result").isEmpty())
        fx.advanceTime(5_000)
        val second = fx.transport.next("relay.voice.capture.finish")
        assertEquals(first.params, second.params)
        answerCapture(
            fx,
            "relay.voice.capture.finish",
            "v4-input-uplink-pcm.json",
            "uplink-pcm/finish-ok-queued"
        )
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        assertEquals(1, fx.frames("relay.turn.submit").size)
        assertEquals(1, fx.frames("relay.voice.capture.start").size)
    }

    @Test fun aRefusedReceiptReadStopsQuietlyAndTheNextAttachReadsAgain() {
        val fx = voiceReady()
        recordAndSeal(fx)
        fx.answerError("relay.voice.capture.result", "invalid_request")
        fx.advanceTime(60_000)
        assertEquals(1, fx.frames("relay.voice.capture.result").size)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertEquals(VoiceNotice.NONE, fx.ui.voice.notice)
        // The record still waits (nothing was claimed lost) and is read again after the next attach.
        assertEquals(
            CaptureLifecycle.AWAITING_RESULT.name,
            fx.store.reread().snapshot.captures.records.single().state
        )
        fx.disconnect()
        fx.connect(Dto.info(Dto.ALL_METHODS + inputMethods))
        fx.answer(
            "relay.voice.info",
            captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
        )
        fx.listAnd(Dto.summary())
        fx.attachTo(Dto.binding(2))
        assertEquals(2, fx.frames("relay.voice.capture.result").size)
    }

    @Test fun aTranscriptAfterAReconnectIsAnUnsentDraftNotATurn() {
        val fx = voiceReady()
        recordAndSeal(fx)
        fx.disconnect()
        fx.connect(Dto.info(Dto.ALL_METHODS + inputMethods))
        fx.answer(
            "relay.voice.info",
            captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
        )
        fx.listAnd(Dto.summary())
        fx.attachTo(Dto.binding(2))
        fx.log.clear()
        // The new binding reads the receipt; the spoken intent did not survive the reconnect.
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        assertTrue(fx.frames("relay.turn.submit").isEmpty())
        assertEquals("SECRET-TRANSCRIPT-4f1c9e", fx.ui.voice.draft?.text)
        assertEquals(VoiceNotice.DRAFT_OFFERED, fx.ui.voice.notice)
        assertEquals(listOf("commit", "send:relay.voice.capture.discard"), sends(fx))
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        val draft = fx.ui.voice.draft!!
        fx.controller.voiceDraftTaken(draft.id)
        fx.run()
        assertNull(fx.ui.voice.draft)
    }

    @Test fun afterProcessLossTheReceiptIsReadAndOnlyADraftIsOffered() {
        val first = voiceReady()
        recordAndSeal(first)
        // A new process over the same encrypted record: no intent survives, nothing is finished or submitted again.
        val fx = ControllerFixture(store = first.store)
        fx.prepare()
        fx.connect(Dto.info(Dto.ALL_METHODS + inputMethods))
        fx.answer(
            "relay.voice.info",
            captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
        )
        fx.listAnd(Dto.summary())
        fx.controller.select(Dto.conversation.value)
        fx.run()
        fx.attachTo(Dto.binding(3))
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        assertTrue(fx.frames("relay.turn.submit").isEmpty())
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertTrue(fx.frames("relay.voice.capture.start").isEmpty())
        assertEquals("SECRET-TRANSCRIPT-4f1c9e", fx.ui.voice.draft?.text)
    }

    @Test fun aRestoredRecordingHasNoAudioAndIsLostOnlyOnAVoiceSocket() {
        val fx = ControllerFixture()
        val seeded = Seeds.withCaptureHistoryAndDelivery(fx.identity)
        fx.store.bytes = (SnapshotCodec.encode(seeded) as EncodeResult.Encoded).bytes
        fx.store.initialised = true
        fx.store.sequence = 1
        fx.prepare()
        assertEquals(1, fx.store.reread().snapshot.captures.records.size)
        voiceReady(fx = fx)
        // The restored `recording` record cannot be finished (its audio was never saved): it is lost, not billed, forgotten.
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertTrue(fx.frames("relay.voice.capture.result").isEmpty())
        assertTrue(fx.ui.micAvailable)
    }

    @Test fun aRecordingBelowTheMinimumIsDiscardedAndNeverFinished() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 5)
        fx.controller.voiceRelease(capture)
        fx.run()
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertEquals(VoiceNotice.TOO_SHORT, fx.ui.voice.notice)
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertTrue(fx.ui.micAvailable)
    }

    @Test fun cancelBeforeTheServerAnsweredDiscardsOnceItHasAndSendsNothingElse() {
        val fx = voiceReady()
        val capture = press(fx)
        audio(fx, capture, 4)
        fx.controller.voiceCancel(capture)
        fx.run()
        assertTrue(fx.frames("relay.voice.capture.discard").isEmpty())
        answerStart(fx)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertTrue(fx.transport.voiceFrames.isEmpty())
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
    }

    @Test fun aSlowUplinkDiscardsTheCaptureAndKeepsTheConnection() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        fx.transport.voiceAnswer = VoiceSend.BACKPRESSURE
        audio(fx, capture, 2)
        assertEquals(VoiceNotice.UPLINK_SLOW, fx.ui.voice.notice)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertEquals(RelayPhase.SELECTED, fx.ui.phase)
        // Later frames of the ended capture are ignored.
        fx.transport.voiceAnswer = VoiceSend.SENT
        audio(fx, capture, 2)
        assertTrue(fx.transport.voiceFrames.isEmpty())
    }

    @Test fun hidingWhileRecordingLosesTheAudioWithoutFinishing() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 13)
        fx.controller.hide()
        fx.run()
        fx.controller.voiceRelease(capture)
        fx.run()
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertNull(fx.transport.voiceSink)
    }

    @Test fun emptyUnknownAndLostOutcomesAreTruthfulAndNeverSubmitted() {
        val fx = voiceReady()
        recordAndSeal(fx)
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-empty"
        )
        assertEquals(VoiceNotice.EMPTY, fx.ui.voice.notice)
        assertEquals(0, fx.ui.voice.heldNotes)

        recordAndSeal(fx)
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-unknown"
        )
        assertEquals(VoiceNotice.UNKNOWN_MAY_BE_BILLED, fx.ui.voice.notice)
        // An unknown outcome may have been billed: its note is kept until the user clears it (or 24 h pass).
        assertEquals(1, fx.ui.voice.heldNotes)
        fx.controller.clearVoiceNotes()
        fx.run()
        assertEquals(0, fx.ui.voice.heldNotes)

        recordAndSeal(fx)
        fx.answerError("relay.voice.capture.result", "not_found")
        assertEquals(VoiceNotice.LOST_NOT_BILLED, fx.ui.voice.notice)

        assertTrue(fx.frames("relay.turn.submit").isEmpty())
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertTrue(fx.ui.micAvailable)
    }

    @Test fun aVoiceTurnIsSpokenOnceInServerModeAndATypedTurnIsNot() {
        val fx = voiceReady(output = true)
        val spoken = Spoken()
        fx.controller.voiceSpeaker(spoken)
        fx.run()
        // A typed turn settles: nothing is spoken.
        fx.controller.send("typed")
        fx.run()
        val typed = fx.frames("relay.turn.submit").single()
        fx.transport.reply(
            typed,
            Dto.receipt(
                RequestId.of(typed.params["request_id"]!!.jsonPrimitive.content)!!,
                ReceiptStatus.TERMINAL,
                "completed",
                1
            ).toWire()
        )
        fx.run()
        assertTrue(fx.frames("relay.voice.speak").isEmpty())

        recordAndSeal(fx)
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        val submit = fx.frames("relay.turn.submit").last()
        val request = submit.params["request_id"]!!.jsonPrimitive.content
        fx.transport.reply(
            submit,
            Dto.receipt(RequestId.of(request)!!, ReceiptStatus.TERMINAL, "completed", 1).toWire()
        )
        fx.run()
        val speak = fx.transport.next("relay.voice.speak")
        assertEquals("live", speak.params["mode"]!!.jsonPrimitive.content)
        assertEquals(request, speak.params["request_id"]!!.jsonPrimitive.content)
        assertEquals("server", speak.params["output"]!!.jsonPrimitive.content)
        assertEquals("pcm16", speak.params["format"]!!.jsonPrimitive.content)
        assertEquals("full", speak.params["style"]!!.jsonPrimitive.content)
        fx.transport.reply(
            speak,
            readdress(
                captured("v4-output-speak-live.json", "speak/ok-live-server-pcm-preparing"),
                "speech_id" to speak.params["speech_id"]!!.jsonPrimitive.content
            )
        )
        fx.run()
        assertTrue(fx.ui.voice.speaking)
        // The captured downlink (stream 1: five PCM frames and END) plays in order and ends.
        for (frame in downlink()) fx.transport.downlink(frame)
        fx.run()
        val g = spoken.log.first().substringAfter("begin:")
        assertEquals(
            listOf("begin:$g") + List(5) { "audio:$g" } + "end:$g",
            spoken.log
        )
        assertEquals(1280, spoken.audio.first().size)
        assertFalse(fx.ui.voice.speaking)
        assertEquals(1, fx.frames("relay.voice.speak").size)
    }

    @Test fun stopInvalidatesTheOutputFirstThenTellsTheServerAndLaterFramesAreDropped() {
        val fx = voiceReady(output = true)
        val spoken = Spoken()
        fx.controller.voiceSpeaker(spoken)
        speakingVoiceTurn(fx)
        val frames = downlink()
        fx.transport.downlink(frames[0])
        fx.run()
        fx.log.clear()
        fx.controller.voiceStopSpeech()
        fx.run()
        assertEquals("stop:" + spoken.log.first().substringAfter("begin:"), spoken.log.last())
        assertEquals(listOf("send:relay.voice.speak.stop"), sends(fx))
        for (frame in frames.drop(1)) fx.transport.downlink(frame)
        fx.run()
        assertEquals(1, spoken.audio.size)
        assertFalse(fx.ui.voice.speaking)
    }

    @Test fun aReplyThatIsNotVisibleYetIsAskedAgainWithTheSameSpeechId() {
        val fx = voiceReady(output = true)
        fx.controller.voiceSpeaker(Spoken())
        fx.run()
        settleVoiceTurn(fx)
        val first = fx.transport.next("relay.voice.speak")
        fx.transport.fail(first, "temporarily_unavailable")
        fx.run()
        fx.advanceTime(5_000)
        val second = fx.transport.next("relay.voice.speak")
        assertEquals(first.params, second.params)
    }

    @Test fun aNewPressStopsSpeechFirst() {
        val fx = voiceReady(output = true)
        val spoken = Spoken()
        fx.controller.voiceSpeaker(spoken)
        speakingVoiceTurn(fx)
        fx.log.clear()
        press(fx)
        assertEquals("stop:" + spoken.log.first().substringAfter("begin:"), spoken.log.last())
        assertEquals(
            listOf("send:relay.voice.speak.stop", "commit", "send:relay.voice.capture.start"),
            sends(fx)
        )
    }

    @Test fun channelFiveFramesOfAnEndedSocketGenerationNeverPlay() {
        val fx = voiceReady(output = true)
        val spoken = Spoken()
        fx.controller.voiceSpeaker(spoken)
        speakingVoiceTurn(fx)
        val sink = fx.transport.voiceSink!!
        fx.controller.onChannel(RelayChannelState.Closed, fx.transport.generation)
        fx.run()
        for (frame in downlink()) sink(frame)
        fx.run()
        assertTrue(spoken.audio.isEmpty())
        assertEquals("stop:" + spoken.log.first().substringAfter("begin:"), spoken.log.last())
    }

    // -- review fixes (0.2.7-beta) -----------------------------------------------------------------------------

    /** Press, start accepted, 13 frames, release: `finish` is outstanding. */
    private fun recordAndRelease(fx: ControllerFixture): String {
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 13)
        fx.controller.voiceRelease(capture)
        fx.run()
        return capture
    }

    @Test fun aFinishAnsweredNotNowIsWrittenAgainUnchangedAndNeverReportedLost() {
        for (code in listOf("busy", "temporarily_unavailable", "rate_limited")) {
            val fx = voiceReady()
            recordAndRelease(fx)
            val first = fx.transport.next("relay.voice.capture.finish")
            fx.transport.fail(first, code)
            fx.run()
            // The server still holds the live capture: no receipt read (it would find no row and say "lost").
            assertTrue(code, fx.frames("relay.voice.capture.result").isEmpty())
            assertEquals(code, VoicePhase.SENDING, fx.ui.voice.phase)
            assertEquals(code, VoiceNotice.NONE, fx.ui.voice.notice)
            fx.advanceTime(5_000)
            val second = fx.transport.next("relay.voice.capture.finish")
            assertEquals(code, first.params, second.params)
            answerCapture(
                fx,
                "relay.voice.capture.finish",
                "v4-input-uplink-pcm.json",
                "uplink-pcm/finish-ok-queued"
            )
            answerCapture(
                fx,
                "relay.voice.capture.result",
                "v4-input-result-terminal.json",
                "result/ok-ok"
            )
            assertEquals(code, 1, fx.frames("relay.turn.submit").size)
            assertEquals(code, 1, fx.frames("relay.voice.capture.start").size)
        }
    }

    @Test fun aFinishThatStaysBusyIsSettledByOneReceiptReadAndTheServerCaptureIsDiscarded() {
        val fx = voiceReady()
        recordAndRelease(fx)
        // The first write and five bounded retries (2, 4, 8, 16, 30 s: about the capture's 70 s deadline).
        repeat(6) { n ->
            fx.transport.fail(fx.transport.next("relay.voice.capture.finish"), "busy")
            fx.run()
            if (n < 5) {
                assertTrue(fx.frames("relay.voice.capture.result").isEmpty())
                fx.advanceTime(30_000)
            }
        }
        assertEquals(6, fx.frames("relay.voice.capture.finish").size)
        // Then ONE receipt read settles it: no row means nothing was sealed or billed.
        fx.answerError("relay.voice.capture.result", "not_found")
        assertEquals(VoiceNotice.LOST_NOT_BILLED, fx.ui.voice.notice)
        // The capture the server may still hold is dropped, so the next press is not answered `busy` until it expires.
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertTrue(fx.transport.fenced.isEmpty())
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        assertTrue(fx.ui.micAvailable)
        assertTrue(fx.frames("relay.turn.submit").isEmpty())
    }

    @Test fun aReceiptReadThatFindsNoRowDiscardsWhatTheServerMayStillHold() {
        val fx = voiceReady()
        recordAndSeal(fx)
        fx.answerError("relay.voice.capture.result", "not_found")
        assertEquals(VoiceNotice.LOST_NOT_BILLED, fx.ui.voice.notice)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
    }

    @Test fun aProfileChangeWhileTranscribingResetsVoiceAndTheMicrophoneWorksAfterTheReview() {
        val fx = voiceReady()
        recordAndSeal(fx)
        assertEquals(VoicePhase.TRANSCRIBING, fx.ui.voice.phase)
        // Another call learns that the profile changed while the receipt read is outstanding.
        fx.advanceTime(10_000)
        fx.answerError("relay.events.read", "profile_changed")
        assertEquals(RelayPhase.REVIEW_REQUIRED, fx.ui.phase)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertNull(fx.ui.voice.capture)
        // Nothing was claimed: the record still waits for its receipt.
        assertEquals(
            CaptureLifecycle.AWAITING_RESULT.name,
            fx.store.reread().snapshot.captures.records.single().state
        )
        // The review: the changed profile is negotiated again and accepted; voice is asked again on this socket.
        fx.ready(Dto.info(Dto.ALL_METHODS + inputMethods, profile = Dto.otherProfile))
        fx.controller.acceptReview()
        fx.run()
        fx.answer(
            "relay.voice.info",
            captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
        )
        fx.listAnd(Dto.summary())
        fx.controller.select(Dto.conversation.value)
        fx.run()
        fx.attachTo(Dto.binding(2))
        assertEquals(RelayPhase.SELECTED, fx.ui.phase)
        assertTrue(fx.ui.micAvailable)
        press(fx)
        assertEquals(VoicePhase.STARTING, fx.ui.voice.phase)
    }

    @Test fun aProfileChangeWhileRecordingStopsItUnsentAndSendsNothingToTheChangedProfile() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 5)
        fx.advanceTime(10_000)
        fx.answerError("relay.events.read", "profile_changed")
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertEquals(VoiceNotice.NOT_SENT, fx.ui.voice.notice)
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
        val frames = fx.transport.voiceFrames.size
        audio(fx, capture, 5, from = 5)
        fx.controller.voiceRelease(capture)
        fx.run()
        assertEquals(frames, fx.transport.voiceFrames.size)
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        assertTrue(fx.frames("relay.voice.capture.discard").isEmpty())
    }

    @Test fun leavingWhileRecordingDiscardsAfterTheFenceSoTheDiscardIsWritten() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 5)
        val fences = fx.transport.fences
        fx.controller.leave()
        fx.run()
        assertTrue(fx.transport.fences > fences)
        assertEquals(listOf<String>(), fx.transport.fenced)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertTrue(fx.store.reread().snapshot.captures.records.isEmpty())
    }

    @Test fun selectingAnotherConversationWhileRecordingDiscardsAfterTheAttachFence() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 5)
        fx.controller.select(Dto.otherConversation.value)
        fx.run()
        assertEquals(listOf<String>(), fx.transport.fenced)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertEquals(1, fx.transport.open("relay.conversation.attach").size)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
    }

    @Test fun aDeletedConversationWhileRecordingDiscardsAfterTheFence() {
        val fx = voiceReady()
        val capture = press(fx)
        answerStart(fx)
        audio(fx, capture, 5)
        fx.advanceTime(10_000)
        val binding = Dto.binding(1)
        fx.answer(
            "relay.events.read",
            Dto.events(
                binding,
                Dto.event(
                    1,
                    binding,
                    dev.quantumink.hermesgadget.protocol.relay.EventPayload.ConversationChanged(
                        dev.quantumink.hermesgadget.protocol.relay.ConversationSummary(
                            Dto.conversation,
                            null,
                            2,
                            false,
                            Dto.SERVER_TIME,
                            false
                        ),
                        true
                    )
                )
            ).toWire()
        )
        assertEquals(listOf<String>(), fx.transport.fenced)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertNull(fx.ui.selected)
    }

    @Test fun leavingWhileSpeakingWritesTheSpeechStop() {
        val fx = voiceReady(output = true)
        val spoken = Spoken()
        fx.controller.voiceSpeaker(spoken)
        speakingVoiceTurn(fx)
        fx.controller.leave()
        fx.run()
        assertEquals(listOf<String>(), fx.transport.fenced)
        assertEquals(1, fx.frames("relay.voice.speak.stop").size)
        assertFalse(fx.ui.voice.speaking)
        assertEquals("stop:" + spoken.log.first().substringAfter("begin:"), spoken.log.last())
    }

    @Test fun reconnectingIntoTheSelectedConversationOffersVoiceAgain() {
        val fx = voiceReady()
        fx.disconnect()
        fx.connect(Dto.info(Dto.ALL_METHODS + inputMethods))
        // `relay.voice.info` is written after the attach's fence, not refused by it.
        assertFalse("relay.voice.info" in fx.transport.fenced)
        fx.answer(
            "relay.voice.info",
            captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
        )
        fx.listAnd(Dto.summary())
        fx.attachTo(Dto.binding(2))
        assertEquals(2, fx.transport.voiceOpens)
        assertTrue(fx.ui.voice.offered)
        assertTrue(fx.ui.micAvailable)
    }

    @Test fun voiceInfoRefusedByALaterFenceIsAskedAgain() {
        val fx = ControllerFixture()
        fx.enable()
        fx.connect(Dto.info(Dto.ALL_METHODS + inputMethods))
        val first = fx.transport.next("relay.voice.info")
        first.answered = true
        first.deliver(RelayCallResult.Refused(RelayRefusal.SCOPE_REPLACED))
        fx.run()
        fx.answer(
            "relay.voice.info",
            captured("v4-input-info.json", "info/ok-input-pcm-only-output-null")
        )
        assertEquals(2, fx.frames("relay.voice.info").size)
        assertEquals(1, fx.transport.voiceOpens)
    }

    @Test fun aSecondHeldBeforeStartIsPacedOutAndFinishFollowsTheLastHeldFrame() {
        val fx = voiceReady()
        val capture = press(fx)
        // 1.2 s recorded before the server accepted the capture: 60 frames of 645 bytes, above the 32,000-byte bound at once.
        audio(fx, capture, 60)
        assertTrue(fx.transport.voiceFrames.isEmpty())
        repeat(50) { fx.transport.voiceAnswers.addLast(VoiceSend.SENT) }
        fx.transport.voiceAnswers.addLast(VoiceSend.BACKPRESSURE)
        answerStart(fx)
        assertEquals(50, fx.transport.voiceFrames.size)
        assertEquals(VoicePhase.RECORDING, fx.ui.voice.phase)
        assertEquals(VoiceNotice.NONE, fx.ui.voice.notice)
        // Live frames queue behind the backlog; a release waits for its last frame before `finish`.
        audio(fx, capture, 2, from = 60)
        fx.controller.voiceRelease(capture)
        fx.run()
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
        fx.advanceTime(20)
        assertEquals(62, fx.transport.voiceFrames.size)
        val seqs = fx.transport.voiceFrames.map {
            (it[2].toInt() and 255) or ((it[3].toInt() and 255) shl 8)
        }
        assertEquals((0 until 62).toList(), seqs)
        val finish = fx.transport.next("relay.voice.capture.finish")
        assertEquals(62, finish.params["frames"]!!.jsonPrimitive.int)
        assertTrue(fx.frames("relay.voice.capture.discard").isEmpty())
    }

    @Test fun aBacklogThatNeverDrainsEndsAsSlowAfterItsBound() {
        val fx = voiceReady()
        val capture = press(fx)
        audio(fx, capture, 5)
        fx.transport.voiceAnswer = VoiceSend.BACKPRESSURE
        answerStart(fx)
        assertEquals(VoiceNotice.NONE, fx.ui.voice.notice)
        fx.advanceTime(2_000)
        assertEquals(VoicePhase.RECORDING, fx.ui.voice.phase)
        fx.advanceTime(1_100)
        assertEquals(VoiceNotice.UPLINK_SLOW, fx.ui.voice.notice)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertEquals(1, fx.frames("relay.voice.capture.discard").size)
        assertTrue(fx.frames("relay.voice.capture.finish").isEmpty())
    }

    @Test fun receiptReadsThatNeverSettleEndWithANoticeAndTheRecordKeepsWaiting() {
        val fx = voiceReady()
        recordAndSeal(fx)
        var reads = 0
        while (fx.transport.open("relay.voice.capture.result").isNotEmpty() && reads < 40) {
            fx.transport.timeout(fx.transport.next("relay.voice.capture.result"))
            fx.run()
            fx.advanceTime(30_000)
            reads++
        }
        assertEquals(30, reads)
        assertEquals(VoiceNotice.RESULT_DELAYED, fx.ui.voice.notice)
        assertEquals(VoicePhase.IDLE, fx.ui.voice.phase)
        assertEquals(
            CaptureLifecycle.AWAITING_RESULT.name,
            fx.store.reread().snapshot.captures.records.single().state
        )
        assertTrue(fx.frames("relay.voice.capture.discard").isEmpty())
    }

    @Test fun walkingModeChangedWhileConnectedAppliesToTheNextReply() {
        val fx = voiceReady(output = true)
        var walking = false
        fx.controller.voiceSpeaker(Spoken()) { walking }
        fx.run()
        walking = true
        settleVoiceTurn(fx)
        val speak = fx.transport.next("relay.voice.speak")
        assertEquals("concise", speak.params["style"]!!.jsonPrimitive.content)
    }

    private fun settleVoiceTurn(fx: ControllerFixture) {
        recordAndSeal(fx)
        answerCapture(
            fx,
            "relay.voice.capture.result",
            "v4-input-result-terminal.json",
            "result/ok-ok"
        )
        val submit = fx.frames("relay.turn.submit").last()
        fx.transport.reply(
            submit,
            Dto.receipt(
                RequestId.of(submit.params["request_id"]!!.jsonPrimitive.content)!!,
                ReceiptStatus.TERMINAL,
                "completed",
                1
            ).toWire()
        )
        fx.run()
    }

    private fun speakingVoiceTurn(fx: ControllerFixture) {
        settleVoiceTurn(fx)
        val speak = fx.transport.next("relay.voice.speak")
        fx.transport.reply(
            speak,
            readdress(
                captured("v4-output-speak-live.json", "speak/ok-live-server-pcm-preparing"),
                "speech_id" to speak.params["speech_id"]!!.jsonPrimitive.content
            )
        )
        fx.run()
        assertTrue(fx.ui.voice.speaking)
    }

    private fun downlink(): List<ByteArray> {
        val entry = VoiceVectors.binary("v4-output-speak-live.json").single()
        val frames = entry["frames"] as kotlinx.serialization.json.JsonArray
        return frames.map {
            VoiceVectors.hex((it as JsonObject)["raw_hex"]!!.jsonPrimitive.content)
        }.also { assertNotNull(it.firstOrNull()) }
    }
}
