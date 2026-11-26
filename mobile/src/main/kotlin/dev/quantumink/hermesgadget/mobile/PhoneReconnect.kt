package dev.quantumink.hermesgadget.mobile

import dev.quantumink.hermesgadget.protocol.ConnectionStatus

/**
 * What a phone chat does while it is not connected. The chat closes its socket whenever it leaves the screen, so without
 * this the microphone sat disabled, with no message, until Connect was tapped again; the watch reconnects on its own.
 */
internal object PhoneReconnect {
    /**
     * Opening (or returning to) a chat reconnects it only when this phone already has an identity for that endpoint: it
     * paired, or asked to, through Connect before. A new endpoint still waits for Connect, so review alone never enrolls,
     * and the local-network permission prompt stays with the Connect control.
     */
    fun onOpen(known: Boolean, active: Boolean, status: ConnectionStatus, networkPermitted: Boolean): Boolean =
        known && active && status == ConnectionStatus.OFFLINE && networkPermitted

    /** A press on the microphone of a chat that is offline or failed connects it; that press itself records nothing. */
    fun micConnects(visible: Boolean, status: ConnectionStatus): Boolean =
        visible && (status == ConnectionStatus.OFFLINE || status == ConnectionStatus.ERROR)

    fun micHint(recording: Boolean, status: ConnectionStatus, connectable: Boolean = true): String = when {
        recording -> "Slide left to cancel · release to send"
        status == ConnectionStatus.PAIRED -> "Hold to talk · slide left to cancel"
        status == ConnectionStatus.OFFLINE || status == ConnectionStatus.ERROR ->
            if (connectable) "Offline · tap the mic to connect" else "Offline"
        status == ConnectionStatus.PAIRING -> "Waiting for pairing approval"
        status == ConnectionStatus.RETRYING -> "Reconnecting…"
        else -> "Connecting…"
    }
}

/** Who a reply is from: the profile's own name (its label, else its catalog name), never a generic "Hermes" when known. */
internal fun speakerName(label: String?, catalogName: String?): String =
    label?.takeIf { it.isNotBlank() } ?: catalogName?.takeIf { it.isNotBlank() } ?: "Hermes"
