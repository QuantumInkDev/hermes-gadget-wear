package dev.quantumink.hermesgadget.mobile

import android.app.Application
import android.os.SystemClock
import dev.quantumink.hermesgadget.protocol.relay.RelayChannelState
import dev.quantumink.hermesgadget.protocol.relay.RelayOptIn
import dev.quantumink.hermesgadget.protocol.relay.session.RelayController
import dev.quantumink.hermesgadget.protocol.relay.session.RelayTiming
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase
import dev.quantumink.hermesgadget.protocol.relay.session.VoiceView
import dev.quantumink.hermesgadget.protocol.relay.state.SecureRequestIdEntropy

/** Where a typed message or a hold-to-talk press goes. Inside a SELECTED Relay conversation nothing reaches the stock chat. */
internal enum class InputRoute { STOCK, RELAY, UNAVAILABLE }

internal object PhoneRelay {
    /** The production controller: its own encrypted store, the real monotonic clock and a cryptographic id source. */
    fun controller(application: Application, listener: (RelayUiState) -> Unit): RelayController =
        (application as CompanionApplication).inbox.listener(listener)

    private val testSessions = java.util.concurrent.atomic.AtomicLong()
    fun foreground(application: Application, withdraw: () -> Unit = {}): Long =
        (application as? CompanionApplication)?.inbox?.foreground(withdraw)
            ?: testSessions.incrementAndGet()
    fun current(application: Application, id: Long): Boolean =
        (application as? CompanionApplication)?.inbox?.current(id) != false
    fun release(application: Application, id: Long) {
        (application as? CompanionApplication)?.inbox?.release(id)
    }

    /** Typed text: the Relay composer owns it once a Relay conversation is selected; otherwise the stock chat as before. */
    fun typedRoute(relay: RelayUiState): InputRoute = if (relay.retainedSelected != null) {
        InputRoute.UNAVAILABLE
    } else if (relay.relayOwnsComposer) {
        InputRoute.RELAY
    } else {
        InputRoute.STOCK
    }

    /**
     * Hold-to-talk. Stock stays exactly as it was while Relay is off or no Relay conversation is selected. Inside a selected
     * Relay conversation the audio goes ONLY to canonical voice (`relay.voice.capture.*`), and only when this socket negotiated
     * it; otherwise the microphone is unavailable there. It is NEVER routed to the physical-device stock chat, and a stock
     * transcript is never resubmitted.
     */
    fun voiceRoute(relay: RelayUiState): InputRoute = when {
        !relay.relayOwnsComposer -> InputRoute.STOCK
        relay.micAvailable && relay.retainedSelected == null -> InputRoute.RELAY
        else -> InputRoute.UNAVAILABLE
    }

    /** What the microphone does when the controller's voice view changes under a live Relay recording. */
    enum class MicFollow { KEEP, FINISH, CANCEL }

    /**
     * [seen] is true once this recording's own capture was observed in the view; before that an older view (from before the
     * press) changes nothing. The controller may end the upload itself (length bound: FINISH) or drop it (CANCEL).
     */
    fun micFollow(capture: String, seen: Boolean, voice: VoiceView): MicFollow {
        val own = voice.capture == capture
        return when {
            own && voice.phase in LIVE -> MicFollow.KEEP
            !seen -> MicFollow.KEEP
            own && voice.phase in SEALING -> MicFollow.FINISH
            else -> MicFollow.CANCEL
        }
    }

    private val LIVE = setOf(VoicePhase.STARTING, VoicePhase.RECORDING)
    private val SEALING = setOf(VoicePhase.SENDING, VoicePhase.TRANSCRIBING)

    /**
     * The text a Send sends: inside a Relay conversation only the Relay composer's own draft, outside it only the stock
     * draft. A Relay draft (typed or a transcript handed back) is never sent to the stock chat, even after a leave.
     */
    fun sendable(state: PhoneConversationState): String = when (typedRoute(state.relay)) {
        InputRoute.RELAY -> state.relayDraft
        InputRoute.STOCK -> state.draft
        InputRoute.UNAVAILABLE -> ""
    }

    /** A transcript handed back as a draft joins what the user already typed; it is never sent by itself. */
    fun mergeDraft(current: String, transcript: String): String =
        (if (current.isBlank()) transcript else current.trimEnd() + " " + transcript).take(8192)

    /** The Relay opt-in of ONE connection: only when the user turned Relay on for this profile and its state is readable. */
    fun optIn(
        enabled: Boolean,
        nanos: () -> Long = SystemClock::elapsedRealtimeNanos,
        listener: (state: RelayChannelState, generation: Long) -> Unit
    ): RelayOptIn? = if (enabled) {
        RelayOptIn({ state, generation ->
            listener(state, generation)
        }, nanos)
    } else {
        null
    }

    /** True once Relay state was ever written on this phone: only then is an enrolled identity read when the screen opens. */
    fun hasState(application: Application): Boolean =
        java.io.File(application.noBackupFilesDir, EncryptedRelayStore.DIRECTORY).exists()
}
