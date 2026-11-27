package dev.quantumink.hermesgadget.protocol.relay.session

/**
 * Canonical voice in the selected Relay conversation (design §3.1, plan V5): what the phone shows of it. Everything here is
 * content-free except [VoiceDraft.text], which is the user's own transcript held in memory only.
 */
enum class VoicePhase {
    /** Nothing in progress. */
    IDLE,

    /** Pressed: the `recording` record is durable and `capture.start` is in flight. The microphone already runs. */
    STARTING,

    /** The server accepted the capture; audio streams on channel 5. */
    RECORDING,

    /** Released: `finishing` is durable and `capture.finish` is in flight. */
    SENDING,

    /** Sealed: the server transcribes; the client reads the receipt. */
    TRANSCRIBING
}

/** One plain line about the last voice action. The UI chooses the words; none of these is ever worded as success it is not. */
enum class VoiceNotice {
    NONE,

    /** Recording below the server's minimum; nothing was sent. */
    TOO_SHORT,

    /** The recording ended before it was sealed (binding, connection or authority changed): nothing was transcribed or billed. */
    NOT_SENT,

    /** The server had no sealed record of it: nothing was transcribed or billed. */
    LOST_NOT_BILLED,

    /** The server heard no words. */
    EMPTY,

    /** The transcript was longer than one message may be; nothing was sent. */
    TRANSCRIPT_TOO_LONG,

    /** Transcription failed before anything was sent to the speech provider. */
    FAILED_NOT_BILLED,

    /** Transcription failed after the provider may have been called. */
    FAILED_MAY_BE_BILLED,

    /** The outcome is unknown (server restart); the provider may have been called. Nothing is retried. */
    UNKNOWN_MAY_BE_BILLED,

    /** The transcript is in the message box, not sent: the spoken intent no longer held (hidden, reconnected, too late). */
    DRAFT_OFFERED,

    /** Server voice capacity or rate is exhausted right now. */
    BUSY,

    /** The connection could not keep up with the recording; it was discarded and the connection kept. */
    UPLINK_SLOW,

    /** The local voice record limit is reached until older records are resolved or cleared. */
    PENDING_REVIEW,

    /** The stored Relay state is full of other pending items (turns, deliveries, history): nothing was recorded. */
    PENDING_ITEMS,

    /** The transcript has not arrived after every receipt read; nothing was sent yet and the next attach reads it again. */
    RESULT_DELAYED,

    /** The microphone failed or permission is missing. */
    MIC_FAILED,

    /** The local store refused the write that had to come first: nothing was sent. */
    STORAGE,

    /** A reply could not be spoken (provider or speech failure); the text is on screen. */
    SPEECH_FAILED,

    /** Speech stopped part way (connection, authority or stream problem). */
    SPEECH_INTERRUPTED
}

/** A transcript given back as an unsent, editable draft. Memory only; never persisted or printed. */
class VoiceDraft(val id: String, val text: String) {
    override fun toString(): String = "VoiceDraft($id, redacted)"
}

data class VoiceView(
    /** `relay.info` lists canonical voice input for this connection: the composer shows a microphone. */
    val offered: Boolean = false,
    /** Hold-to-talk may start now (voice negotiated on this socket generation, selected, bound, nothing pending). */
    val available: Boolean = false,
    val phase: VoicePhase = VoicePhase.IDLE,
    /** The live capture's id while [phase] is not [VoicePhase.IDLE]: the microphone owner checks it on every callback. */
    val capture: String? = null,
    val notice: VoiceNotice = VoiceNotice.NONE,
    /** Changes whenever [notice] is set again, so the same notice twice is still shown twice. */
    val noticeSerial: Long = 0,
    val draft: VoiceDraft? = null,
    /** Server speech of a reply is playing (or about to). */
    val speaking: Boolean = false,
    /** The number of ended voice records with a billing note that block a new press until cleared or 24 h pass. */
    val heldNotes: Int = 0
) {
    override fun toString(): String =
        "VoiceView($phase, offered=$offered, available=$available, redacted)"
}

/**
 * The phone's output for Relay server speech (16 kHz mono PCM16). Called on the controller thread: implementations post
 * and return. [speech] is the local speech generation; a callback for any other generation must be ignored.
 */
interface VoiceSpeaker {
    fun begin(speech: Long)
    fun audio(speech: Long, pcm: ByteArray)
    fun end(speech: Long)
    fun stop(speech: Long)
}
