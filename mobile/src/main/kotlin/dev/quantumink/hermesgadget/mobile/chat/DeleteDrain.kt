package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.protocol.relay.session.RelayPhase
import dev.quantumink.hermesgadget.protocol.relay.session.RelayUiState
import dev.quantumink.hermesgadget.protocol.relay.session.VoicePhase

/** The longest the phone connection stays open after leaving the chat, for deletes still being sent. */
internal const val DELETE_GRACE_MS = 15_000L

/** The Relay phases in which a queued delete can still go out on this connection. */
private val DELETES_PROCEED = setOf(RelayPhase.READY, RelayPhase.SELECTED, RelayPhase.ATTACHING)

/**
 * Leaving the chat (Profiles, the lock button, the app going to the background) normally closes the phone connection at
 * once. When deletes the user already committed are still being sent, only the socket stays, until that work is done or
 * [graceMs] has passed, whichever comes first. Pure: the owner feeds it the controller's delete work and closes the
 * connection when [shouldClose] says so. Not thread-safe; the owner calls it under its own lock.
 */
internal class DeleteDrain(private val clock: () -> Long, private val graceMs: Long = DELETE_GRACE_MS) {
    private var startedAt: Long? = null

    val draining: Boolean get() = startedAt != null

    /** The chat was left with delete work: the close waits. Leaving again during a drain never extends its grace. */
    fun begin() {
        if (startedAt == null) startedAt = clock()
    }

    /** The same chat is shown again (or the connection closed): nothing waits any more. */
    fun cancel() {
        startedAt = null
    }

    /** True when a drain is under way and its work is done or its grace has passed. Never true once cancelled. */
    fun shouldClose(deleteWorkPending: Boolean): Boolean {
        val started = startedAt ?: return false
        return !deleteWorkPending || clock() - started >= graceMs
    }
}

/** Delete work this connection can still finish: queued or in flight, on a Relay channel that is up. */
internal fun deletesCanFinish(ui: RelayUiState): Boolean = ui.deleteWorkPending && ui.phase in DELETES_PROCEED

/**
 * Whether leaving keeps the connection for deletes. [committed]: an Undo batch was just committed (the controller has
 * not counted it yet). [ui] is the last view the chat showed. The socket must carry Relay, and no microphone may be in
 * use: [recording] for the stock chat or a Relay press, the controller's voice phase for canonical voice. Otherwise the
 * connection closes at once, exactly as before.
 */
internal fun drainOnLeave(committed: Boolean, ui: RelayUiState, relaySocket: Boolean, recording: Boolean): Boolean =
    relaySocket && !recording && ui.voice.phase == VoicePhase.IDLE && ui.phase in DELETES_PROCEED &&
        (committed || ui.deleteWorkPending)

/** What the stock connection observer does with a new state: only a visible chat writes anything. */
internal enum class StockObservation { WRITE, HOLD, IGNORE }

/** Visible: [WRITE]. Draining after leaving: [HOLD] (kept aside, written nowhere). Otherwise [IGNORE]. */
internal fun stockObservation(live: Boolean, draining: Boolean): StockObservation = when {
    live -> StockObservation.WRITE
    draining -> StockObservation.HOLD
    else -> StockObservation.IGNORE
}
