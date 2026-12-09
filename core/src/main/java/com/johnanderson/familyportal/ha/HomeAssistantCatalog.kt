package com.johnanderson.familyportal.ha

import com.johnanderson.familyportal.core.CameraConfig
import com.johnanderson.familyportal.core.entityIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

data class HomeAssistantEntityChoice(
    val entityId: String,
    val name: String,
    val deviceClass: String?,
    /** Set on cameras from the Frigate integration. */
    val frigateCamera: FrigateCamera? = null,
)

data class HomeAssistantCameraChoice(
    val main: HomeAssistantEntityChoice,
    val preview: HomeAssistantEntityChoice?,
)

/** The configured camera that already uses this Home Assistant camera's main or preview stream. */
fun List<CameraConfig>.configuredFor(choice: HomeAssistantCameraChoice): CameraConfig? {
    val choiceEntityIds = setOfNotNull(choice.main.entityId, choice.preview?.entityId)
    return firstOrNull { camera -> camera.entityIds().any(choiceEntityIds::contains) }
}

/**
 * The Frigate camera behind each of [cameras] that has one, by camera ID. Frigate's
 * detections come from the main stream's camera, so that's preferred over the preview's.
 */
fun HomeAssistantCatalog.frigateCameras(cameras: List<CameraConfig>): Map<String, FrigateCamera> {
    val byEntityId = this.cameras.associateBy(HomeAssistantEntityChoice::entityId)
    return cameras.mapNotNull { camera ->
        val frigate = byEntityId[camera.entityId]?.frigateCamera
            ?: byEntityId[camera.previewEntityId]?.frigateCamera
            ?: return@mapNotNull null
        camera.id to frigate
    }.toMap()
}

fun HomeAssistantEntityChoice.isLikelyCameraSubstream(): Boolean {
    val searchable = "$name ${entityId.substringAfter('.')}".lowercase()
    return SUBSTREAM_TERM.containsMatchIn(searchable) || LOW_RESOLUTION_TERM.containsMatchIn(searchable)
}

fun HomeAssistantCatalog.logicalCameras(): List<HomeAssistantCameraChoice> {
    val previews = cameras.filter(HomeAssistantEntityChoice::isLikelyCameraSubstream)
    return cameras
        .filterNot(HomeAssistantEntityChoice::isLikelyCameraSubstream)
        .map { main ->
            val entityMatch = previews.firstOrNull { preview ->
                preview.cameraPairingKey() == main.cameraPairingKey()
            }
            val nameMatches = previews.filter { preview ->
                preview.cameraDisplayNameKey() == main.cameraDisplayNameKey()
            }
            HomeAssistantCameraChoice(
                main = main,
                preview = entityMatch ?: nameMatches.singleOrNull(),
            )
        }
}

fun HomeAssistantCatalog.findLogicalCamera(
    entityId: String,
    previewEntityId: String,
    name: String,
): HomeAssistantCameraChoice? {
    val logicalCameras = logicalCameras()
    // The camera's own main entity first: a hand-picked preview that isn't named like a
    // substream is a logical camera of its own, and may sort ahead of the real one.
    val match = logicalCameras.firstOrNull { it.main.entityId == entityId }
        ?: logicalCameras.firstOrNull { it.preview?.entityId == entityId }
        ?: logicalCameras.firstOrNull { it.main.entityId == previewEntityId || it.preview?.entityId == previewEntityId }
    match?.let { return it }

    if (cameras.any { it.entityId == entityId }) return null
    return logicalCameras.filter { it.main.cameraDisplayNameKey() == name.cameraDisplayNameKey() }
        .singleOrNull()
}

/**
 * [camera] pointed at its Home Assistant entities as they're named now. Follows a main
 * or preview entity that was renamed, and drops a preview entity Home Assistant no
 * longer has (e.g. an integration update removed it) so the main stream is used
 * instead of asking for a stream that can't load. Once Home Assistant is running it
 * lists every registered entity, with a placeholder state for any whose integration
 * hasn't loaded, so a preview missing then is really gone. While it's still starting,
 * a missing entity may just not be loaded yet, so the preview is kept.
 */
fun HomeAssistantCatalog.pairStreams(camera: CameraConfig): CameraConfig {
    val discovered = findLogicalCamera(
        entityId = camera.entityId,
        previewEntityId = camera.previewEntityId,
        name = camera.name,
    ) ?: return camera
    val savedPreview = camera.previewEntityId.takeIf { saved ->
        !complete || cameras.any { it.entityId == saved }
    }.orEmpty()
    return camera.copy(
        entityId = discovered.main.entityId,
        previewEntityId = discovered.preview?.entityId ?: savedPreview,
    )
}

private fun HomeAssistantEntityChoice.cameraDisplayNameKey(): String = name.cameraDisplayNameKey()

private fun String.cameraDisplayNameKey(): String = lowercase()
    .replace(CAMERA_VARIANT_TERM, " ")
    .replace(Regex("[^a-z0-9]+"), " ")
    .trim()

private fun HomeAssistantEntityChoice.cameraPairingKey(): String = entityId
    .substringAfter('.')
    .lowercase()
    .replace(CAMERA_VARIANT_TERM, " ")
    .replace(Regex("[^a-z0-9]+"), " ")
    .trim()

private val CAMERA_VARIANT_TERM =
    Regex("""(?:^|[\s_.-])(main|sub|substream|lowres|low[\s_.-]+resolution)(?:[\s_.-]+\d+)?(?=$|[\s_.-])""")

private val SUBSTREAM_TERM = Regex("""(?:^|[\s_.-])(sub|substream|lowres)(?:$|[\s_.-])""")
private val LOW_RESOLUTION_TERM = Regex("""(?:^|[\s_.-])low[\s_.-]+resolution(?:$|[\s_.-])""")

data class HomeAssistantCatalog(
    val personSensors: List<HomeAssistantEntityChoice>,
    val cameras: List<HomeAssistantEntityChoice>,
    val weather: List<HomeAssistantEntityChoice> = emptyList(),
    /** Media players whose volume Home Assistant can set, such as receivers, soundbars, and speakers. */
    val mediaPlayers: List<HomeAssistantEntityChoice> = emptyList(),
    /**
     * Whether Home Assistant had finished starting, so an entity missing from these lists
     * is really gone rather than belonging to an integration that hasn't loaded yet.
     */
    val complete: Boolean = true,
)

class HomeAssistantCatalogClient(
    private val httpClient: OkHttpClient,
    private val json: Json,
    private val authManager: HomeAssistantAuthManager,
) {
    suspend fun load(baseUrl: String): HomeAssistantCatalog = withContext(Dispatchers.IO) {
        val token = authManager.accessToken() ?: throw IOException("Home Assistant authorization is required")
        // Asked before the states, so a "running" answer covers every entity in them.
        val running = isRunning(baseUrl, token)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/states")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        val states = httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Unable to load Home Assistant entities (${response.code})")
            json.decodeFromString<List<StateResponse>>(body)
        }
        val choices = states.map { state ->
            HomeAssistantEntityChoice(
                entityId = state.entityId,
                name = state.attributes.friendlyName ?: state.entityId,
                deviceClass = state.attributes.deviceClass,
                frigateCamera = state.frigateCamera(),
            )
        }
        HomeAssistantCatalog(
            personSensors = choices.filter { choice ->
                choice.entityId.startsWith("binary_sensor.") &&
                    (choice.deviceClass in PERSON_DEVICE_CLASSES ||
                        PERSON_TERMS.any { choice.name.contains(it, ignoreCase = true) })
            }.sortedBy(HomeAssistantEntityChoice::name),
            cameras = choices.filter { it.entityId.startsWith("camera.") }
                .sortedBy(HomeAssistantEntityChoice::name),
            weather = choices.filter { it.entityId.startsWith("weather.") }
                .sortedBy(HomeAssistantEntityChoice::name),
            mediaPlayers = states.zip(choices)
                .filter { (state, _) -> state.isVolumeControllable() }
                .map { (_, choice) -> choice }
                .sortedBy(HomeAssistantEntityChoice::name),
            complete = running,
        )
    }

    /**
     * Whether Home Assistant has finished starting. Its API answers early in startup,
     * before every integration has created its entities. Unknown counts as not running,
     * so callers don't treat missing entities as removed.
     */
    private fun isRunning(baseUrl: String, token: String): Boolean {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/config")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                json.decodeFromString<ConfigResponse>(response.body?.string().orEmpty()).state == RUNNING
            }
        }.getOrDefault(false)
    }

    @Serializable
    private data class ConfigResponse(val state: String? = null)

    @Serializable
    private data class StateResponse(
        @kotlinx.serialization.SerialName("entity_id") val entityId: String,
        val attributes: Attributes = Attributes(),
    )

    @Serializable
    private data class Attributes(
        @kotlinx.serialization.SerialName("friendly_name") val friendlyName: String? = null,
        @kotlinx.serialization.SerialName("device_class") val deviceClass: String? = null,
        // The Frigate integration's camera entities say which Frigate camera they show.
        // Other integrations may use these names for anything, so they're read leniently.
        @kotlinx.serialization.SerialName("camera_name") val frigateCameraName: JsonElement? = null,
        @kotlinx.serialization.SerialName("client_id") val frigateClientId: JsonElement? = null,
        @kotlinx.serialization.SerialName("supported_features") val supportedFeatures: JsonElement? = null,
    )

    /** A media player that supports MediaPlayerEntityFeature.VOLUME_SET, which is what reports volume_level. */
    private fun StateResponse.isVolumeControllable(): Boolean {
        if (!entityId.startsWith("media_player.")) return false
        val features = (attributes.supportedFeatures as? JsonPrimitive)?.longOrNull ?: return false
        return (features and VOLUME_SET_FEATURE) != 0L
    }

    private fun StateResponse.frigateCamera(): FrigateCamera? {
        if (!entityId.startsWith("camera.")) return null
        val name = (attributes.frigateCameraName as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
        val instanceId = (attributes.frigateClientId as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        return FrigateCamera(instanceId ?: DEFAULT_FRIGATE_INSTANCE, name)
    }

    private companion object {
        val PERSON_DEVICE_CLASSES = setOf("motion", "occupancy", "presence")
        val PERSON_TERMS = listOf("person", "doorbell", "front door", "visitor")
        // Frigate's default MQTT client ID, which the integration uses to name the server.
        const val DEFAULT_FRIGATE_INSTANCE = "frigate"
        const val VOLUME_SET_FEATURE = 4L
        // Home Assistant's CoreState once startup has finished.
        const val RUNNING = "RUNNING"
    }
}
