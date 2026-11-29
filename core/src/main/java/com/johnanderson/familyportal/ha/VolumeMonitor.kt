package com.johnanderson.familyportal.ha

import android.util.Log
import com.johnanderson.familyportal.core.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** A media player's volume as Home Assistant reports it: [level] from 0 to 1. */
data class MediaPlayerVolume(val level: Double, val muted: Boolean)

/**
 * Watches the media player chosen for the TV's volume bar, such as an AV receiver
 * or soundbar that can't show its own volume over a 4K picture.
 */
class VolumeMonitor(
    private val settingsRepository: SettingsRepository,
    private val authManager: HomeAssistantAuthManager,
    private val client: HomeAssistantClient,
) {
    /** Each change to the chosen media player's volume or mute. Follows settings changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun changes(): Flow<MediaPlayerVolume> =
        settingsRepository.settings
            .map { it.homeAssistantUrl to it.volumeEntityId }
            .distinctUntilChanged()
            .flatMapLatest { (homeAssistantUrl, entityId) ->
                if (homeAssistantUrl.isBlank() || entityId.isBlank()) {
                    emptyFlow()
                } else {
                    watchVolume(entityId, authManager::accessToken) { token ->
                        client.entities(homeAssistantUrl, token, entityId)
                    }
                }
            }
}

private const val TAG = "FamilyPortalVolume"

/**
 * Volume changes of [entityId] for as long as this is collected, reconnecting after
 * any failure. Only changes while the player is on count: not its volume on
 * connecting, and not the volume it reports as it turns on.
 */
internal fun watchVolume(
    entityId: String,
    accessToken: suspend (forceRefresh: Boolean) -> String?,
    entities: (token: String) -> Flow<HomeAssistantEntity>,
): Flow<MediaPlayerVolume> {
    var last: MediaPlayerVolume? = null
    return reconnectingSubscription(TAG, accessToken, entities) { entity, initial ->
        val previous = last
        val volume = entity.volume()
        last = volume
        if (initial) {
            Log.i(TAG, "Watching $entityId: ${entity.state}, $volume")
            null
        } else {
            volume?.takeIf { previous != null && it != previous }
                ?.also { Log.i(TAG, "$entityId: $previous -> $it") }
        }
    }
}

/** The player's volume, or null while it's off, unavailable, or doesn't report one. */
internal fun HomeAssistantEntity.volume(): MediaPlayerVolume? {
    if (state == null || state in INACTIVE_STATES) return null
    val level = (attributes["volume_level"] as? JsonPrimitive)?.doubleOrNull ?: return null
    val muted = (attributes["is_volume_muted"] as? JsonPrimitive)?.booleanOrNull ?: false
    return MediaPlayerVolume(level.coerceIn(0.0, 1.0), muted)
}

private val INACTIVE_STATES = setOf("off", "standby", "unavailable", "unknown")
