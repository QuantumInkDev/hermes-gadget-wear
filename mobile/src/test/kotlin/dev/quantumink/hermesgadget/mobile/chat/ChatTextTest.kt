package dev.quantumink.hermesgadget.mobile.chat

import dev.quantumink.hermesgadget.client.PlaybackStop
import org.junit.Test
import org.junit.Assert.assertEquals

class ChatTextTest {
    @Test
    fun playbackStopTextNamesEachReason() {
        assertEquals("Stopped: another app took the audio.", playbackStopText(PlaybackStop.FOCUS_LOST))
        assertEquals("Stopped: headphones or Bluetooth disconnected.", playbackStopText(PlaybackStop.HEADPHONES))
        assertEquals("Stopped: the phone couldn't keep up.", playbackStopText(PlaybackStop.FELL_BEHIND))
        assertEquals("Stopped: playback error.", playbackStopText(PlaybackStop.ERROR))
    }
}
