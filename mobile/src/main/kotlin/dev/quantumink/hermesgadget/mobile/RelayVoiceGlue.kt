package dev.quantumink.hermesgadget.mobile

import dev.quantumink.hermesgadget.client.Cue
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceNotice
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceView

/**
 * The phone's microphone side of one Relay hold-to-talk (design §11 "Hold"): the controller owns the capture, this owns
 * the microphone and the cues and follows the controller's voice view. Pure and single-threaded: [PhoneConversation]
 * calls it on the main thread under its own lock, so it is tested without Android.
 */
internal class RelayHold(private val port: Port) {
    interface Port {
        /** Opens the microphone for [id]; its frames go to the controller. */
        fun startMic(recording: Recording, id: String)

        fun stopMic()

        /** Lets the microphone deliver its last frame; false when it never recorded anything (too short). */
        fun finishMic(): Boolean

        fun cue(cue: Cue)

        /** Tells the controller that [id] ends unsent (its server copy is dropped). */
        fun cancel(id: String, why: VoiceNotice)

        /** The microphone delivers frames: the composer's timer starts. */
        fun started()

        /** The press attempt ended: the composer's gesture resets. */
        fun ended()
    }

    class Recording(val version: Long) {
        /** The capture id once the controller accepted the press. */
        @Volatile var capture: String? = null
        var released = false
        var cancelled = false

        /**
         * Set when the controller's answer arrives. Every view the controller posts after that answer is newer than the press
         * (the STARTING view of the press itself was posted before it), so from then on a view without this capture live
         * ends the microphone: a refused `capture.start` must not leave it recording.
         */
        var seen = false
    }

    var current: Recording? = null
        private set

    /** A new press; null while one is still live. */
    fun press(version: Long): Recording? {
        if (current != null) return null
        return Recording(version).also { current = it }
    }

    /** The press never reached a controller (no current session): nothing is waited for. */
    fun abandon(recording: Recording) {
        if (current !== recording) return
        current = null
        port.ended()
    }

    /** The controller answered the press: [id] is the capture, or null when nothing started. [live]: same visible session. */
    fun answered(recording: Recording, id: String?, live: Boolean) {
        if (id == null) {
            if (current === recording) {
                current = null
                port.ended()
            }
            return
        }
        if (current !== recording || !live || recording.cancelled) return port.cancel(id, VoiceNotice.NONE)
        recording.capture = id
        recording.seen = true
        if (recording.released) {
            // Let go before the press was even accepted: nothing to send.
            current = null
            port.cancel(id, VoiceNotice.TOO_SHORT)
            port.ended()
            return
        }
        port.startMic(recording, id)
    }

    /** The microphone runs. */
    fun micStarted(recording: Recording, live: Boolean) {
        if (live && current === recording) {
            port.started()
            port.cue(Cue.START)
        }
    }

    /** The microphone failed. */
    fun micFailed(recording: Recording) {
        if (current === recording) cancel(VoiceNotice.MIC_FAILED)
    }

    /** The user let go. False when no Relay recording is live (the stock path handles it). */
    fun release(): Boolean {
        val recording = current ?: return false
        recording.released = true
        val id = recording.capture
        if (id == null) {
            // Not accepted yet: its answer cancels it.
            port.ended()
            return true
        }
        current = null
        if (port.finishMic()) {
            port.cue(Cue.FINISH)
        } else {
            port.stopMic()
            port.cancel(id, VoiceNotice.TOO_SHORT)
        }
        port.ended()
        return true
    }

    /** Slide-left (or a failure): nothing is sent. False when no Relay recording is live. */
    fun cancel(why: VoiceNotice = VoiceNotice.NONE): Boolean {
        val recording = current ?: return false
        recording.cancelled = true
        current = null
        port.stopMic()
        val id = recording.capture
        if (id != null) {
            port.cancel(id, why)
            port.cue(Cue.CANCEL)
        }
        port.ended()
        return true
    }

    /** The controller's view changed: the microphone follows its own capture. */
    fun follow(voice: VoiceView) {
        val recording = current ?: return
        val id = recording.capture ?: return
        when (PhoneRelay.micFollow(id, recording.seen, voice)) {
            PhoneRelay.MicFollow.KEEP -> Unit
            // The controller ended the upload itself (its length bound) and sends it: stop listening.
            PhoneRelay.MicFollow.FINISH -> end(Cue.FINISH)
            // Refused, lost or dropped by the controller (busy, binding moved, slow uplink): nothing is sent.
            PhoneRelay.MicFollow.CANCEL -> end(Cue.CANCEL)
        }
    }

    /** The screen is hidden: the owner stops the microphone itself; later answers find nothing live. */
    fun drop() {
        current?.cancelled = true
        current = null
    }

    private fun end(cue: Cue) {
        current = null
        port.stopMic()
        port.cue(cue)
        port.ended()
    }
}

/**
 * Which Relay speech generation owns the phone's playback. The controller marks a reply as speaking before the phone
 * plays it, so a reply the phone does not play (hidden meanwhile, or a recording is live) is declined back to the
 * controller: otherwise its "speaking" state, the Stop control and the server's stream would outlive the playback.
 */
internal class RelaySpeechOwner(private val port: Port) {
    interface Port {
        /** Stops whatever plays and starts 16 kHz playback for Relay speech. */
        fun start()

        fun offer(pcm: ByteArray)

        fun finish()

        fun stop()

        /** Tells the controller that [speech] is not played (`voiceStopSpeech(speech)`). */
        fun decline(speech: Long)
    }

    /** The controller's speech generation that owns playback, or null when the stock path does. */
    var speech: Long? = null
        private set

    /** [playable]: the session that asked is still visible and no recording is live. */
    fun begin(speech: Long, playable: Boolean) {
        if (!playable) return port.decline(speech)
        this.speech = null // the playback it replaces is stopped by start(); the controller already moved on
        port.start()
        this.speech = speech
    }

    fun audio(speech: Long, pcm: ByteArray, live: Boolean) {
        if (live && this.speech == speech) port.offer(pcm)
    }

    fun end(speech: Long, live: Boolean) {
        if (live && this.speech == speech) port.finish()
    }

    /** The controller stopped [speech]. */
    fun stop(speech: Long) {
        if (this.speech != speech) return
        this.speech = null
        port.stop()
    }

    /** The phone stopped playback itself (Stop, a new press, hiding): the generation the controller must be told about. */
    fun released(): Long? = speech.also { speech = null }
}

/**
 * The Relay composer's own draft, never the stock chat's: what is typed or spoken in a Relay conversation, including a
 * transcript handed back unsent, can only ever be sent into that conversation. It belongs to one conversation: when a
 * different one is selected it is dropped; while none is shown (leave, reconnect, attach) it waits, invisible to stock.
 */
internal class RelayDraft(text: String = "", conversation: String? = null) {
    var text: String = text.take(MAX)
        private set

    /** The conversation the text belongs to, or null before any. */
    var conversation: String? = conversation
        private set

    /** The selected conversation as the controller shows it; null (none or not yet) keeps the draft. */
    fun follow(selected: String?) {
        if (selected == null || selected == conversation) return
        if (conversation != null) text = ""
        conversation = selected
    }

    fun edit(value: String) {
        text = value.take(MAX)
    }

    /** A transcript given back unsent joins what is already typed (see [PhoneRelay.mergeDraft]). */
    fun transcript(words: String) {
        text = PhoneRelay.mergeDraft(text, words)
    }

    /** [value] was sent: cleared unless it was edited meanwhile. */
    fun sent(value: String) {
        if (text == value) text = ""
    }

    companion object {
        const val MAX = 8192
    }
}
