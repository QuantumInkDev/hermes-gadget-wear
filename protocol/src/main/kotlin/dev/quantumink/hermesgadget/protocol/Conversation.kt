package dev.quantumink.hermesgadget.protocol

import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.sqrt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

enum class ConversationMode { READY, LISTENING, THINKING, REPLY }

class Prompt(
    val id: String,
    val title: String,
    val text: String,
    val availableAt: Long,
    val expiresAt: Long?
) {
    override fun toString(): String = "Prompt(content=redacted)"
}

class Card(val title: String, val body: String, val expiresAt: Long?) {
    override fun toString(): String = "Card(content=redacted)"
}

class Picture(val width: Int, val height: Int, pixels: ByteArray, val expiresAt: Long?) {
    private val pixels = pixels.copyOf()
    init {
        require(width in 1..320 && height in 1..320 && pixels.size == width * height * 2)
    }

    fun argb(): IntArray = IntArray(width * height) { index ->
        val value = (pixels[index * 2].toInt() and 255) or
            ((pixels[index * 2 + 1].toInt() and 255) shl 8)
        val red = (value ushr 11) and 31
        val green = (value ushr 5) and 63
        val blue = value and 31
        -0x1000000 or ((red * 255 / 31) shl 16) or ((green * 255 / 63) shl 8) or (blue * 255 / 31)
    }

    override fun toString(): String = "Picture(pixels=redacted)"
}

data class ConversationState(
    val mode: ConversationMode = ConversationMode.READY,
    val busy: Boolean = false,
    val reply: String = "",
    val transcript: String = "",
    val status: String = "",
    val notice: String = "",
    val prompt: Prompt? = null,
    val canAnswer: Boolean = false,
    val card: Card? = null,
    val picture: Picture? = null,
    val level: Float = 0f,
    val microphoneFormat: String = "pcm16",
    val speakerFormat: String = "pcm16",
    val replyRevision: ReplyRevision = ReplyRevision(),
    val replyChanging: Boolean = false,
    /**
     * True while the reply, card or picture on screen are still the previous turn's: set when a turn starts with
     * them held, cleared when this turn's first reply text, card or picture arrives, or when nothing is held anymore.
     * Presentation only; the watch ignores it.
     */
    val replyCarriedOver: Boolean = false
) {
    override fun toString(): String = "ConversationState(mode=" + mode + ", content=redacted)"
}

/** A reply, card or picture is held: what a new turn starts by carrying over. */
private val ConversationState.holdsReplyContent: Boolean
    get() = reply.isNotEmpty() || card != null || picture != null

/** After held content was cleared: still carried over only while something carried over is left. */
private fun ConversationState.carriedIfStillHeld(): ConversationState =
    if (replyCarriedOver && !holdsReplyContent) copy(replyCarriedOver = false) else this

/** Opaque, memory-only presentation revision. Never a server/session/message identity. */
class ReplyRevision internal constructor() {
    override fun toString(): String = "ReplyRevision(local)"
}

sealed interface ConversationEffect {
    data class Send(val message: Message) : ConversationEffect
    data class SendBinary(val frame: BinaryFrame) : ConversationEffect
    data class CaptureStart(val token: String, val format: String = "pcm16") : ConversationEffect
    data object CaptureStop : ConversationEffect
    data class RecordingOutcome(val token: String, val finished: Boolean) : ConversationEffect
    data class PlaybackStart(val rate: Int, val opusHeader: ByteArray? = null) : ConversationEffect
    class PlaybackData(bytes: ByteArray) : ConversationEffect {
        val bytes = bytes.copyOf()
        override fun toString(): String = "PlaybackData(redacted)"
    }
    class ClientSpeak(
        val id: String,
        val text: String,
        val voice: String,
        /** The model the server renders [voice] with, so client speech sounds like server speech. */
        val model: String = ""
    ) : ConversationEffect {
        override fun toString(): String = "ClientSpeak(redacted)"
    }
    data class PetCue(val mode: String) : ConversationEffect
    data object PlaybackFinish : ConversationEffect
    data object PlaybackStop : ConversationEffect
    data class Action(val id: String, val action: WatchAction) : ConversationEffect
    enum class Haptic : ConversationEffect { LISTEN_START, LISTEN_END, REPLY, PROMPT }
}

/** One ordered event stream. All deadlines are monotonic milliseconds. No Android or disk state. */
class Conversation(
    private val availableActions: Set<String> = WatchActions.names,
    previousReply: String = "",
    supportsOpus: Boolean = false,
    private val microphoneFormats: Set<String> = if (supportsOpus) {
        setOf(
            "opus",
            "pcm16"
        )
    } else {
        setOf("pcm16")
    },
    private val speakerFormats: Set<String> = if (supportsOpus) {
        setOf(
            "opus",
            "pcm16"
        )
    } else {
        setOf("pcm16")
    },
    private val diagnostics: ConnectionDiagnostics = ConnectionDiagnostics()
) {
    val busy: Boolean
        get() = upload != null || turn != null || state.mode == ConversationMode.THINKING ||
            state.prompt != null
    var state = ConversationState(reply = previousReply.take(32768))
        private set
    private var paired = false
    private var microphoneFormat = "pcm16"
    private var speakerFormat = "pcm16"
    private var turn: String? = null
    private val retiredTurns = linkedSetOf<String>()
    private var retiredHistoryTruncated = false
    private var inputCounter = 0L
    private var upload: Upload? = null
    private var playback: Stream? = null
    private var image: ImageTransfer? = null
    private var noticeExpiresAt: Long? = null
    private val answered = linkedSetOf<String>()
    private val actionsSeen = linkedSetOf<String>()
    private val actionsPending = linkedMapOf<String, Long>()

    private class Upload(
        val token: String,
        val stream: Int,
        val started: Long,
        val format: String
    ) {
        var sequence = 0
        var bytes = 0
        var meterAt = 0L
        var headerSent = false
    }
    private class Stream(val id: Int, var sequence: Int = 0, val format: String = "pcm16")
    private class ImageTransfer(
        val stream: Stream,
        val width: Int,
        val height: Int,
        val expiresAt: Long?
    ) {
        val bytes = ByteArrayOutputStream(width * height * 2)
        val length: Int get() = width * height * 2
    }

    fun setPaired(value: Boolean, now: Long = 0): List<ConversationEffect> {
        paired = value
        return if (value) emptyList() else disconnected(now)
    }

    fun disconnected(now: Long = 0): List<ConversationEffect> {
        diagnostics.request(RequestStage.FAILED, now)
        diagnostics.audio(false, now, interrupted = true)
        val recording = upload?.token
        paired = false
        retireTurn(now)
        upload = null
        playback = null
        image = null
        actionsPending.clear()
        state = state.copy(
            replyRevision = ReplyRevision(),
            replyChanging = false,
            mode = if (state.reply.isEmpty()) ConversationMode.READY else ConversationMode.REPLY,
            status = "",
            prompt = null,
            canAnswer = false,
            card = null,
            picture = null,
            level = 0f
        ).carriedIfStillHeld()
        return listOf(ConversationEffect.CaptureStop, ConversationEffect.PlaybackStop) +
            recording?.let { listOf(ConversationEffect.RecordingOutcome(it, false)) }.orEmpty()
    }

    fun receive(message: Message, now: Long): List<ConversationEffect> {
        if (!paired) return emptyList()
        return try {
            when (message.type) {
                "turn.start" -> {
                    val id = text(message, "turn", 128)
                    if (id == turn || id in retiredTurns) return emptyList()
                    if (turn != id) retireTurn(now)
                    turn = id
                    state = state.copy(
                        replyRevision = ReplyRevision(),
                        replyChanging = true,
                        replyCarriedOver = state.replyCarriedOver || state.holdsReplyContent
                    )
                    if (upload == null && retiredHistoryTruncated) {
                        diagnostics.uncertainTurn(now)
                    } else if (upload == null) {
                        if (diagnostics.requestActive) {
                            diagnostics.request(RequestStage.WAITING, now)
                        } else {
                            diagnostics.startRequest(
                                RequestStage.WAITING,
                                now,
                                DiagnosticObservation.TRANSITION
                            )
                        }
                        diagnostics.observedTurn(now)
                    }
                    if (upload == null) {
                        state =
                            state.copy(
                                mode = ConversationMode.THINKING,
                                status = "",
                                transcript = ""
                            )
                    }
                    emptyList()
                }
                "reply.delta", "reply" -> {
                    if (!matchesTurn(message) || upload != null) return emptyList()
                    val reply = text(message, "text", 32768)
                    if (message.boolean("interim") == true) {
                        if (diagnosticTurn(message)) diagnostics.progress(now)
                        state = state.copy(status = reply)
                        emptyList()
                    } else {
                        if (diagnosticTurn(message)) {
                            diagnostics.request(RequestStage.RECEIVING, now)
                        }
                        state = state.copy(
                            reply = reply,
                            mode = ConversationMode.REPLY,
                            replyRevision = ReplyRevision(),
                            replyChanging = message.type == "reply.delta",
                            replyCarriedOver = false
                        )
                        if (message.type ==
                            "reply"
                        ) {
                            listOf(ConversationEffect.Haptic.REPLY)
                        } else {
                            emptyList()
                        }
                    }
                }
                "turn.end" -> {
                    if (message.string("turn") == null || !matchesTurn(message)) return emptyList()
                    val failed = message.string("outcome") == "failure"
                    if (!retiredHistoryTruncated) {
                        diagnostics.request(
                            when (message.string("outcome")) {
                                "failure" -> RequestStage.FAILED
                                "cancelled" -> RequestStage.CANCELLED
                                else -> RequestStage.COMPLETE
                            },
                            now
                        )
                    }
                    retireTurn(now)
                    if (upload == null) {
                        state = state.copy(
                            replyChanging = false,
                            mode = if (state.reply.isEmpty()) {
                                ConversationMode.READY
                            } else {
                                ConversationMode.REPLY
                            },
                            status = ""
                        )
                    }
                    if (failed) notice("The turn failed.", now)
                    listOf(ConversationEffect.PetCue(if (failed) "failed" else "jumping"))
                }
                "transcript", "status" -> {
                    if (!matchesTurn(message)) return emptyList()
                    if (upload == null) {
                        val value = text(message, "text", 8192)
                        if (diagnostics.requestActive && !retiredHistoryTruncated) {
                            if (message.type ==
                                "transcript"
                            ) {
                                diagnostics.request(RequestStage.TRANSCRIBED, now)
                            } else {
                                diagnostics.progress(now)
                            }
                        }
                        state =
                            if (message.type ==
                                "transcript"
                            ) {
                                state.copy(transcript = value)
                            } else {
                                state.copy(status = value)
                            }
                    }
                    emptyList()
                }
                "notice" -> {
                    notice(text(message, "text", 4096), now, deadline(message, now, 8.0, false))
                    emptyList()
                }
                "prompt" -> if (matchesTurn(message)) showPrompt(message, now) else emptyList()
                "prompt.close" -> {
                    message.string("id")?.let { remember(answered, it) }
                    if (state.prompt?.id ==
                        message.string("id")
                    ) {
                        state = state.copy(prompt = null, canAnswer = false)
                    }
                    emptyList()
                }
                "display" -> {
                    state = state.copy(
                        card = Card(
                            text(message, "title", 256),
                            text(message, "body", 8192),
                            deadline(message, now, 15.0, true)
                        ),
                        replyCarriedOver = false
                    )
                    emptyList()
                }
                "image.start" -> {
                    image = null
                    val width = message.int("width")
                    val height = message.int("height")
                    require(width != null && width in 1..320 && height != null && height in 1..320)
                    require(message.string("format") == "rgb565")
                    image =
                        ImageTransfer(
                            Stream(stream(message)),
                            width,
                            height,
                            deadline(message, now, 30.0, true)
                        )
                    emptyList()
                }
                "image.end" -> {
                    val transfer = image ?: return emptyList()
                    if (message.int("stream") != transfer.stream.id) return emptyList()
                    image = null
                    if (transfer.bytes.size() == transfer.length) {
                        state = state.copy(
                            picture = Picture(
                                transfer.width,
                                transfer.height,
                                transfer.bytes.toByteArray(),
                                transfer.expiresAt
                            ),
                            card = null,
                            replyCarriedOver = false
                        )
                    } else {
                        notice("Image interrupted.", now)
                    }
                    emptyList()
                }
                "audio.start" -> {
                    if (!matchesTurn(message)) return emptyList()
                    playback = null
                    val format = message.string("format") ?: "pcm16"
                    require(message.int("rate") == 16000 && format == speakerFormat)
                    val header = if (format == "opus") {
                        require(message.int("frame_ms") == 20)
                        val encoded = requireNotNull(message.string("opus_header"))
                        require(encoded.length <= 88)
                        OpusConfiguration.header(Base64.getDecoder().decode(encoded))
                    } else {
                        null
                    }
                    if (!matchesTurn(message) || upload != null || state.prompt != null) {
                        listOf(ConversationEffect.PlaybackStop)
                    } else {
                        playback = Stream(stream(message), format = format)
                        if (diagnosticTurn(message)) {
                            diagnostics.request(RequestStage.RECEIVING, now)
                            diagnostics.audio(true, now)
                        }
                        listOf(ConversationEffect.PlaybackStart(16000, header))
                    }
                }
                "audio.end", "audio.abort" -> {
                    if (!matchesTurn(message)) return emptyList()
                    if (playback?.id != message.int("stream")) return emptyList()
                    playback = null
                    diagnostics.audio(false, now, interrupted = message.type == "audio.abort")
                    if (message.type ==
                        "audio.end"
                    ) {
                        listOf(ConversationEffect.PlaybackFinish)
                    } else {
                        listOf(ConversationEffect.PlaybackStop)
                    }
                }
                "action" -> action(message, now)
                else -> emptyList()
            }
        } catch (_: IllegalArgumentException) {
            notice("Unsupported or malformed server message.", now)
            if (message.type ==
                "audio.start"
            ) {
                diagnostics.audio(false, now, interrupted = true)
                listOf(ConversationEffect.PlaybackStop)
            } else {
                emptyList()
            }
        }
    }

    fun binary(frame: BinaryFrame, now: Long): List<ConversationEffect> {
        if (!paired) return emptyList()
        val payload = frame.payload
        if (frame.channel == BinaryFrame.AUDIO) {
            val output = playback ?: return emptyList()
            if (frame.stream != output.id) return emptyList()
            if (frame.sequence != output.sequence || payload.isEmpty() || payload.size > 32000 ||
                (output.format == "pcm16" && payload.size % 2 != 0) ||
                (
                    output.format == "opus" &&
                        runCatching { OpusConfiguration.require20ms(payload) }.isFailure
                    )
            ) {
                playback = null
                diagnostics.audio(false, now, interrupted = true)
                notice("Audio interrupted.", now)
                return listOf(ConversationEffect.PlaybackStop)
            }
            output.sequence = (output.sequence + 1) and 65535
            return listOf(ConversationEffect.PlaybackData(payload))
        }
        if (frame.channel == BinaryFrame.IMAGE) {
            val transfer = image ?: return emptyList()
            if (frame.stream != transfer.stream.id) return emptyList()
            if (frame.sequence != transfer.stream.sequence ||
                transfer.bytes.size() + payload.size > transfer.length
            ) {
                image = null
                notice("Image interrupted.", now)
            } else {
                transfer.bytes.write(payload)
                transfer.stream.sequence = (transfer.stream.sequence + 1) and 65535
            }
        }
        return emptyList()
    }

    fun sendText(value: String, now: Long): List<ConversationEffect> {
        if (!canInput()) return emptyList()
        val text = value.trim()
        if (text.isEmpty() || text.toByteArray().size > 8192) {
            notice("Enter a shorter message.", now)
            return emptyList()
        }
        val effects = cancelUpload("replaced") + listOf(ConversationEffect.PlaybackStop)
        retireTurn(now)
        startDiagnosticRequest(RequestStage.WAITING, now)
        playback = null
        state = state.copy(
            mode = ConversationMode.THINKING,
            status = "",
            transcript = "",
            replyRevision = ReplyRevision(),
            replyChanging = true,
            replyCarriedOver = state.holdsReplyContent
        )
        return effects +
            listOf(
                send("cancel"),
                send("text") {
                    put("id", "t" + ++inputCounter)
                    put("text", text)
                }
            )
    }

    fun startRecording(now: Long): List<ConversationEffect> {
        if (!canInput() || upload != null) return emptyList()
        val token = "a" + ++inputCounter
        val stream = (inputCounter % 250 + 1).toInt()
        upload = Upload(token, stream, now, microphoneFormat)
        playback = null
        retireTurn(now)
        startDiagnosticRequest(RequestStage.RECORDING, now)
        state =
            state.copy(
                mode = ConversationMode.LISTENING,
                level = 0f,
                status = "",
                transcript = "",
                replyRevision = ReplyRevision(),
                replyChanging = true,
                replyCarriedOver = state.holdsReplyContent
            )
        return listOf(
            ConversationEffect.PlaybackStop,
            send("cancel"),
            send("audio.start") {
                put("id", token)
                put("stream", stream)
                put("rate", 16000)
                put("format", microphoneFormat)
                if (microphoneFormat == "opus") put("frame_ms", 20)
                put("mode", "hold")
            },
            ConversationEffect.CaptureStart(token, microphoneFormat),
            ConversationEffect.Haptic.LISTEN_START
        )
    }

    fun capture(token: String, bytes: ByteArray, now: Long): List<ConversationEffect> {
        val input = upload ?: return emptyList()
        if (input.token != token || input.format != "pcm16") return emptyList()
        if (bytes.size !in 2..640 ||
            bytes.size % 2 != 0
        ) {
            return cancelRecording(now, "Microphone interrupted.")
        }
        if (input.bytes + bytes.size > 16000 * 2 * 60) return finishRecording(now)
        diagnostics.request(RequestStage.UPLOADING, now)
        input.bytes += bytes.size
        if (now - input.meterAt >= 100) {
            input.meterAt = now
            state = state.copy(level = pcmLevel(bytes))
        }
        val frame = BinaryFrame(BinaryFrame.AUDIO, input.stream, input.sequence++, bytes)
        return listOf(ConversationEffect.SendBinary(frame))
    }

    fun selectAudio(message: Message) {
        val choices = message.field("audio") as? JsonObject
        val audio = choices?.let { Message.create("audio", it) }
        require(message.field("audio") == null || choices != null)
        microphoneFormat = Protocol.selectedAudioFormat(audio?.string("mic"), microphoneFormats)
        speakerFormat = Protocol.selectedAudioFormat(audio?.string("speaker"), speakerFormats)
        state = state.copy(microphoneFormat = microphoneFormat, speakerFormat = speakerFormat)
    }

    fun codecHeader(token: String, header: ByteArray, now: Long): List<ConversationEffect> {
        val input = upload ?: return emptyList()
        if (input.token != token || input.format != "opus" || input.headerSent) return emptyList()
        if (runCatching {
                OpusConfiguration.header(header)
            }.isFailure
        ) {
            return cancelRecording(now, "Microphone codec failed.")
        }
        input.headerSent = true
        return listOf(
            send("audio.codec") {
                put("stream", input.stream)
                put("opus_header", Base64.getEncoder().encodeToString(header))
            }
        )
    }

    fun captureOpus(token: String, packet: ByteArray, now: Long): List<ConversationEffect> {
        val input = upload ?: return emptyList()
        if (input.token != token || input.format != "opus") return emptyList()
        if (!input.headerSent ||
            runCatching { OpusConfiguration.require20ms(packet) }.isFailure
        ) {
            return cancelRecording(now, "Microphone codec failed.")
        }
        if (input.bytes + 640 > 16000 * 2 * 60) return finishRecording(now)
        diagnostics.request(RequestStage.UPLOADING, now)
        input.bytes += 640
        return listOf(
            ConversationEffect.SendBinary(
                BinaryFrame(BinaryFrame.AUDIO, input.stream, input.sequence++, packet)
            )
        )
    }

    fun captureLevel(token: String, pcm: ByteArray, now: Long) {
        val input = upload ?: return
        if (input.token == token && pcm.size <= 640 && now - input.meterAt >= 100) {
            input.meterAt = now
            state = state.copy(level = pcmLevel(pcm))
        }
    }

    fun finishRecording(now: Long, token: String? = null): List<ConversationEffect> {
        val input = upload ?: return emptyList()
        if (token != null && input.token != token) return emptyList()
        if (input.bytes < 8000) return cancelRecording(now, "Recording too short.")
        upload = null
        diagnostics.request(RequestStage.WAITING, now)
        state = state.copy(mode = ConversationMode.THINKING, level = 0f)
        return listOf(
            ConversationEffect.CaptureStop,
            send("audio.end") {
                put("id", input.token)
                put("stream", input.stream)
                put(
                    "duration_ms",
                    input.bytes / 32
                )
            },
            ConversationEffect.RecordingOutcome(input.token, true),
            ConversationEffect.Haptic.LISTEN_END
        )
    }

    fun cancelRecording(
        now: Long,
        reason: String = "Recording discarded."
    ): List<ConversationEffect> {
        if (upload == null) return emptyList()
        diagnostics.request(RequestStage.CANCELLED, now)
        val effects = cancelUpload("cancelled")
        state = state.copy(
            mode = ConversationMode.READY,
            level = 0f,
            replyRevision = ReplyRevision(),
            replyChanging = false
        )
        notice(reason, now)
        return effects + ConversationEffect.Haptic.LISTEN_END
    }

    fun captureFailed(token: String, now: Long, reason: String): List<ConversationEffect> =
        if (upload?.token == token) cancelRecording(now, reason) else emptyList()

    fun cancel(now: Long, newSession: Boolean = false): List<ConversationEffect> {
        if (!canInput()) return emptyList()
        val effects = cancelRecording(now)
        diagnostics.request(RequestStage.CANCELLED, now)
        diagnostics.audio(false, now, interrupted = true)
        retireTurn(now)
        playback = null
        state = state.copy(
            mode = ConversationMode.READY,
            status = "",
            replyRevision = ReplyRevision(),
            replyChanging = false
        )
        return effects +
            listOf(
                ConversationEffect.PlaybackStop,
                send(if (newSession) "session.new" else "cancel")
            ) + if (newSession) listOf(ConversationEffect.PetCue("waving")) else emptyList()
    }

    fun answer(id: String, yes: Boolean, now: Long): List<ConversationEffect> {
        val prompt = state.prompt ?: return emptyList()
        if (!paired || prompt.id != id || id in answered || now < prompt.availableAt ||
            (prompt.expiresAt != null && now >= prompt.expiresAt)
        ) {
            return emptyList()
        }
        remember(answered, id)
        state = state.copy(prompt = null, canAnswer = false)
        return listOf(
            send("prompt.reply") {
                put("id", id)
                put("answer", if (yes) "yes" else "no")
            }
        )
    }

    fun actionResult(
        id: String,
        result: JsonObject?,
        error: String? = null
    ): List<ConversationEffect> {
        if (actionsPending.remove(id) == null || !paired) return emptyList()
        return listOf(actionReply(id, result, error))
    }

    fun dismissDisplay() {
        state = state.copy(card = null, picture = null).carriedIfStillHeld()
    }

    fun report(text: String, now: Long) {
        notice(text, now)
    }

    fun tick(now: Long): List<ConversationEffect> {
        val effects = mutableListOf<ConversationEffect>()
        val prompt = state.prompt
        if (prompt != null) {
            state = if (prompt.expiresAt != null && now >= prompt.expiresAt) {
                remember(answered, prompt.id)
                state.copy(prompt = null, canAnswer = false)
            } else {
                state.copy(canAnswer = now >= prompt.availableAt)
            }
        }
        if (noticeExpiresAt?.let { now >= it } == true) {
            state = state.copy(notice = "")
            noticeExpiresAt = null
        }
        if (state.card?.expiresAt?.let { now >= it } == true) state = state.copy(card = null).carriedIfStillHeld()
        if (state.picture?.expiresAt?.let { now >= it } == true) {
            state = state.copy(picture = null).carriedIfStillHeld()
        }
        if (image?.expiresAt?.let { now >= it } == true) image = null
        if (upload?.let { now - it.started >= 60000 } == true) effects += finishRecording(now)
        for (id in actionsPending.filterValues { now >= it }.keys.toList()) {
            actionsPending.remove(id)
            effects += actionReply(id, null, "Device action timed out.")
        }
        return effects
    }

    private fun showPrompt(message: Message, now: Long): List<ConversationEffect> {
        val id = text(message, "id", 128)
        if (id in answered || state.prompt?.id == id) return emptyList()
        val title = text(message, "title", 256)
        val body = text(message, "text", 8192)
        val expiry = deadline(message, now, null, false)
        if (!retiredHistoryTruncated) diagnostics.progress(now, DiagnosticObservation.PROMPT)
        diagnostics.audio(false, now, interrupted = true)
        if (upload != null) diagnostics.request(RequestStage.CANCELLED, now)
        val effects =
            cancelUpload("prompt") +
                listOf(ConversationEffect.PlaybackStop, ConversationEffect.Haptic.PROMPT)
        playback = null
        state = state.copy(
            prompt = Prompt(id, title, body, now + 600, expiry),
            canAnswer = false,
            level = 0f,
            mode = if (state.mode ==
                ConversationMode.LISTENING
            ) {
                ConversationMode.READY
            } else {
                state.mode
            }
        )
        return effects
    }

    private fun action(message: Message, now: Long): List<ConversationEffect> {
        val id = text(message, "id", 128)
        if (id in actionsSeen) return emptyList()
        remember(actionsSeen, id)
        return try {
            val name = text(message, "name", 64)
            require(name in availableActions) { "Device action is unavailable." }
            val args =
                message.field("args") as? JsonObject
                    ?: throw IllegalArgumentException("Expected action parameters.")
            val action = WatchActions.validate(name, args)
            require(actionsPending.size < 8) { "Too many pending device actions." }
            actionsPending[id] = now + 5000
            listOf(ConversationEffect.Action(id, action))
        } catch (failure: IllegalArgumentException) {
            listOf(actionReply(id, null, failure.message ?: "Invalid action."))
        }
    }

    private fun actionReply(id: String, result: JsonObject?, error: String?) =
        send("action.result") {
            put("id", id)
            put("ok", result != null)
            if (result !=
                null
            ) {
                put("result", result)
            } else {
                put("error", error ?: "Device action failed.")
            }
        }

    private fun cancelUpload(reason: String): List<ConversationEffect> {
        val input = upload ?: return emptyList()
        upload = null
        return listOf(
            ConversationEffect.CaptureStop,
            send("audio.cancel") {
                put("id", input.token)
                put("stream", input.stream)
                put("reason", reason)
            },
            ConversationEffect.RecordingOutcome(input.token, false)
        )
    }

    fun acceptsSpeech(message: Message): Boolean =
        paired && upload == null && state.prompt == null && matchesTurn(message)

    private fun retireTurn(now: Long) {
        turn?.let {
            if (it !in retiredTurns && retiredTurns.size == 128) {
                retiredHistoryTruncated = true
                retiredTurns.remove(retiredTurns.first())
            }
            retiredTurns.add(it)
        }
        turn = null
        // History loss applies even while an otherwise normal local capture remains active.
        if (retiredHistoryTruncated && diagnostics.requestActive) diagnostics.uncertainTurn(now)
    }

    private fun startDiagnosticRequest(stage: RequestStage, now: Long) {
        diagnostics.startRequest(stage, now)
        if (retiredHistoryTruncated) diagnostics.uncertainTurn(now)
    }

    private fun diagnosticTurn(message: Message): Boolean =
        !retiredHistoryTruncated && turn != null && matchesTurn(message)

    private fun canInput(): Boolean = paired && state.prompt == null
    private fun matchesTurn(message: Message): Boolean =
        message.string("turn")?.let { it == turn } ?: true
    private fun send(
        type: String,
        fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}
    ) = ConversationEffect.Send(Message.create(type, buildJsonObject(fields)))
    private fun text(message: Message, key: String, max: Int): String {
        val value = message.string(key)
        require(
            value != null && value.length <= max &&
                (key !in setOf("id", "turn") || value.isNotBlank())
        )
        return value
    }
    private fun stream(message: Message): Int =
        requireNotNull(message.int("stream")).also { require(it in 0..255) }
    private fun notice(text: String, now: Long, expiry: Long? = now + 8000) {
        state = state.copy(notice = text)
        noticeExpiresAt = expiry
    }
    private fun remember(set: MutableSet<String>, id: String) {
        set += id
        if (set.size > 128) set.remove(set.first())
    }
    private fun deadline(
        message: Message,
        now: Long,
        default: Double?,
        persistent: Boolean
    ): Long? {
        val field = message.field("ttl_s")
        val seconds = if (field ==
            null
        ) {
            default
        } else {
            (field as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        }
        if (field == null && seconds == null) return null
        require(seconds != null && seconds.isFinite() && seconds in 0.0..3600.0)
        return if (persistent && seconds == 0.0) null else now + (seconds * 1000).toLong()
    }
}

fun pcmLevel(bytes: ByteArray): Float {
    if (bytes.isEmpty() || bytes.size % 2 != 0) return 0f
    var squares = 0.0
    for (index in bytes.indices step 2) {
        val sample = ((bytes[index].toInt() and 255) or (bytes[index + 1].toInt() shl 8))
            .toShort().toDouble()
        squares += sample * sample
    }
    return (sqrt(squares / (bytes.size / 2)) / 8192).toFloat().coerceIn(0f, 1f)
}
