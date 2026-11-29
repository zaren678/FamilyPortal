package com.johnanderson.familyportal

import com.johnanderson.familyportal.ha.HomeAssistantEntity
import com.johnanderson.familyportal.ha.MediaPlayerVolume
import com.johnanderson.familyportal.ha.volume
import com.johnanderson.familyportal.ha.watchVolume
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class VolumeMonitorTest {
    @Test
    fun reportsChangesWhileOnButNotTheVolumeItTurnsOnWith() = runTest {
        val changes = watchVolume(
            entityId = RECEIVER,
            accessToken = { "token" },
            entities = connections(
                flow {
                    emit(receiver(0.40))
                    // Something else changed, like the input.
                    emit(receiver(0.40, source = "Blu-ray"))
                    emit(receiver(0.405))
                    emit(receiver(0.405, muted = true))
                    emit(HomeAssistantEntity("off"))
                    emit(receiver(0.30))
                    emit(receiver(0.31))
                    awaitCancellation()
                },
            ),
        ).take(3).toList()

        assertEquals(
            listOf(
                MediaPlayerVolume(0.405, muted = false),
                MediaPlayerVolume(0.405, muted = true),
                MediaPlayerVolume(0.31, muted = false),
            ),
            changes,
        )
    }

    @Test
    fun reconnectingDoesNotReportTheVolumeOnConnecting() = runTest {
        val changes = watchVolume(
            entityId = RECEIVER,
            accessToken = { "token" },
            entities = connections(
                flow {
                    emit(receiver(0.40))
                    emit(receiver(0.41))
                    throw IOException("dropped")
                },
                // Changed while disconnected: too late to be worth showing.
                flow {
                    emit(receiver(0.50))
                    emit(receiver(0.51))
                    awaitCancellation()
                },
            ),
        ).take(2).toList()

        assertEquals(listOf(MediaPlayerVolume(0.41, false), MediaPlayerVolume(0.51, false)), changes)
    }

    @Test
    fun volumeOnlyWhileThePlayerIsOnAndReportsOne() {
        assertEquals(MediaPlayerVolume(0.4, muted = false), receiver(0.4).volume())
        assertEquals(MediaPlayerVolume(0.4, muted = true), receiver(0.4, muted = true).volume())
        assertEquals(MediaPlayerVolume(1.0, muted = false), receiver(1.2).volume())
        assertEquals(MediaPlayerVolume(0.1, muted = false), receiver(0.1, state = "idle").volume())
        assertNull(receiver(0.4, state = "off").volume())
        assertNull(receiver(0.4, state = "unavailable").volume())
        assertNull(HomeAssistantEntity(null).volume())
        assertNull(HomeAssistantEntity("on", buildJsonObject { put("source", "Shield") }).volume())
    }

    private fun receiver(level: Double, muted: Boolean = false, state: String = "on", source: String = "Shield") =
        HomeAssistantEntity(
            state,
            buildJsonObject {
                put("volume_level", level)
                put("is_volume_muted", muted)
                put("source", source)
            },
        )

    private fun connections(vararg flows: Flow<HomeAssistantEntity>): (String) -> Flow<HomeAssistantEntity> {
        val remaining = ArrayDeque(flows.toList())
        return { remaining.removeFirst() }
    }

    private companion object {
        const val RECEIVER = "media_player.media_room_denon_avr_s730h"
    }
}
