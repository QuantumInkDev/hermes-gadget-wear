package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.client.PlaybackStop

/** The line shown when a spoken reply stopped by itself; names the cause so the person knows what to fix. */
internal fun playbackStopText(stop: PlaybackStop): String = when (stop) {
    PlaybackStop.FOCUS_LOST -> "Stopped: another app took the audio."
    PlaybackStop.HEADPHONES -> "Stopped: headphones or Bluetooth disconnected."
    PlaybackStop.FELL_BEHIND -> "Stopped: the phone couldn't keep up."
    PlaybackStop.ERROR -> "Stopped: playback error."
}
