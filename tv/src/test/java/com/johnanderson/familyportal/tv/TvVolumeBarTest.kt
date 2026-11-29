package com.johnanderson.familyportal.tv

import com.johnanderson.familyportal.core.AppSettings
import com.johnanderson.familyportal.ha.MediaPlayerVolume
import com.johnanderson.familyportal.tv.overlay.volumeBarConfigured
import com.johnanderson.familyportal.tv.overlay.volumeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvVolumeBarTest {
    @Test
    fun showsTheNumberTheReceiverOrSpeakerShows() {
        // Denon's 0-98 scale, in half steps.
        assertEquals("40", volumeLabel(MediaPlayerVolume(0.40, muted = false)))
        assertEquals("45.5", volumeLabel(MediaPlayerVolume(0.455, muted = false)))
        assertEquals("98", volumeLabel(MediaPlayerVolume(0.98, muted = false)))
        assertEquals("0", volumeLabel(MediaPlayerVolume(0.0, muted = false)))
        // Sonos's 0-100, which floating point doesn't always hit exactly.
        assertEquals("29", volumeLabel(MediaPlayerVolume(0.29, muted = false)))
        assertEquals("100", volumeLabel(MediaPlayerVolume(1.0, muted = false)))
        assertEquals("Muted", volumeLabel(MediaPlayerVolume(0.4, muted = true)))
    }

    @Test
    fun needsHomeAssistantAndAMediaPlayer() {
        val settings = AppSettings(homeAssistantUrl = "http://ha:8123", volumeEntityId = "media_player.denon")
        assertTrue(volumeBarConfigured(settings))
        assertFalse(volumeBarConfigured(settings.copy(volumeEntityId = "")))
        assertFalse(volumeBarConfigured(settings.copy(homeAssistantUrl = "")))
    }
}
