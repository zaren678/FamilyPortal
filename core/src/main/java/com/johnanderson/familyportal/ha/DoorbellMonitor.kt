package com.johnanderson.familyportal.ha

import android.util.Log
import com.johnanderson.familyportal.camera.CameraRepository
import com.johnanderson.familyportal.core.AppSettings
import com.johnanderson.familyportal.core.SettingsRepository
import com.johnanderson.familyportal.core.previewStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Duration
import java.time.Instant

/**
 * Watches Home Assistant for the configured doorbell sensor. Shared by the Portal's
 * alert service and the TV's popup service.
 */
class DoorbellMonitor(
    private val settingsRepository: SettingsRepository,
    private val authManager: HomeAssistantAuthManager,
    private val client: HomeAssistantClient,
    private val cameraRepository: CameraRepository,
) {
    /** Doorbell sensor transitions with the settings they apply to. Follows settings changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun transitions(): Flow<Pair<AppSettings, DoorbellTransition>> =
        settingsRepository.settings
            .distinctUntilChanged()
            .flatMapLatest { settings ->
                if (settings.homeAssistantUrl.isBlank()) {
                    emptyFlow()
                } else {
                    watchDoorbellSensor(
                        sensorEntityId = settings.doorbellSensorEntityId,
                        accessToken = authManager::accessToken,
                        entityStates = { token ->
                            client.entityStates(settings.homeAssistantUrl, token, settings.doorbellSensorEntityId)
                        },
                    ).map { settings to it }
                }
            }

    /** Keeps the doorbell camera's preview stream warm so alerts show video quickly. Never returns. */
    suspend fun keepDoorbellStreamWarm() {
        settingsRepository.settings.collectLatest { settings ->
            val doorbell = settings.cameras.firstOrNull { it.isDoorbell }
                ?: return@collectLatest
            if (settings.homeAssistantUrl.isBlank()) return@collectLatest
            val alertCamera = doorbell.previewStream()
            while (true) {
                cameraRepository.prewarmHomeAssistantStream(
                    settings.homeAssistantUrl,
                    alertCamera,
                )
                delay(DOORBELL_PREWARM_INTERVAL_MILLIS)
            }
        }
    }

    private companion object {
        const val DOORBELL_PREWARM_INTERVAL_MILLIS = 30_000L
    }
}

private const val TAG = "FamilyPortalDoorbell"

/** Someone who arrived this recently while disconnected still gets an alert on reconnecting. */
private val CATCH_UP_WINDOW: Duration = Duration.ofMinutes(2)

/**
 * Transitions of [sensorEntityId] for as long as this is collected, reconnecting after
 * any failure. Each connection starts with the sensor's current state, so a visit
 * that began during a dropped connection or a restart isn't missed.
 */
internal fun watchDoorbellSensor(
    sensorEntityId: String,
    accessToken: suspend (forceRefresh: Boolean) -> String?,
    entityStates: (token: String) -> Flow<HomeAssistantEntityState>,
    now: () -> Instant = Instant::now,
): Flow<DoorbellTransition> {
    var known: HomeAssistantEntityState? = null
    return reconnectingSubscription(TAG, accessToken, entityStates) { current, initial ->
        val transition = if (initial) {
            catchUpTransition(known, current, now()).also {
                Log.i(TAG, "Watching $sensorEntityId: ${current.state} since ${current.lastChanged}; transition=$it")
            }
        } else {
            doorbellTransition(known?.state, current.state).also {
                Log.i(TAG, "Doorbell sensor ${known?.state} -> ${current.state}; transition=$it")
            }
        }
        known = current
        transition
    }
}

/**
 * What the sensor's state on connecting means, given what it was last time.
 * Someone who arrived within [CATCH_UP_WINDOW] gets an alert; a visit that ended
 * while disconnected lets the alert wind down.
 */
internal fun catchUpTransition(
    known: HomeAssistantEntityState?,
    current: HomeAssistantEntityState,
    now: Instant,
): DoorbellTransition? {
    val wasOn = known?.state == "on"
    val isOn = current.state == "on"
    return when {
        isOn && !wasOn -> DoorbellTransition.START.takeIf {
            current.lastChanged?.let { Duration.between(it, now) <= CATCH_UP_WINDOW } == true
        }
        wasOn && !isOn -> DoorbellTransition.STOP
        else -> null
    }
}
