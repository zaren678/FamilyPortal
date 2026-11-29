package com.johnanderson.familyportal.core

import kotlinx.serialization.Serializable
import java.time.Instant

enum class PortalTab { TODAY, CALENDAR, CAMERAS }

sealed interface PortalOverlay {
    data class CameraViewer(val cameraId: String) : PortalOverlay
    data class Doorbell(
        val cameraId: String,
        val detectedAt: Instant,
        val playChime: Boolean,
    ) : PortalOverlay
}

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class AppUiState(
    val selectedTab: PortalTab = PortalTab.TODAY,
    val overlay: PortalOverlay? = null,
    val homeAssistantState: ConnectionState = ConnectionState.DISCONNECTED,
    /** A camera kept on screen in a corner window (TV only). Survives doorbell alerts. */
    val pinnedCameraId: String? = null,
)

@Serializable
data class CameraConfig(
    val id: String,
    val name: String,
    val entityId: String,
    val previewEntityId: String = "",
    val rtspSecretKey: String,
    val hasAudio: Boolean = false,
    val isDoorbell: Boolean = false,
)

/** The same camera addressed by its lower-resolution preview stream, when it has one. */
fun CameraConfig.previewStream(): CameraConfig = copy(entityId = previewEntityId.ifBlank { entityId })

/** The Home Assistant camera entities this camera streams from. */
fun CameraConfig.entityIds(): Set<String> = setOf(entityId, previewEntityId).filterTo(mutableSetOf(), String::isNotBlank)

@Serializable
data class AppSettings(
    val homeAssistantUrl: String = "",
    val homeAssistantRevision: Int = 0,
    val doorbellSensorEntityId: String = "",
    val weatherEntityId: String = "",
    /** The media player whose volume changes the TV shows over other apps; blank turns the volume bar off. */
    val volumeEntityId: String = "",
    val cameras: List<CameraConfig> = emptyList(),
    val alertDurationSeconds: Int = 30,
)
