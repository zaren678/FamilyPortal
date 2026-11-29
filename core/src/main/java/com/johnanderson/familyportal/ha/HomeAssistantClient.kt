package com.johnanderson.familyportal.ha

import com.johnanderson.familyportal.core.ConnectionState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.time.Instant

/** An entity's state, and when Home Assistant last saw it change. Null state means the entity doesn't exist. */
data class HomeAssistantEntityState(
    val state: String?,
    val lastChanged: Instant? = null,
)

/** An entity's state with its attributes. Null state means the entity doesn't exist. */
data class HomeAssistantEntity(
    val state: String?,
    val attributes: JsonObject = JsonObject(emptyMap()),
    val lastChanged: Instant? = null,
)

enum class DoorbellTransition { START, STOP }

class HomeAssistantAuthenticationException(message: String) : IOException(message)

fun doorbellTransition(oldState: String?, newState: String?): DoorbellTransition? = when {
    oldState != "on" && newState == "on" -> DoorbellTransition.START
    oldState != "off" && newState == "off" -> DoorbellTransition.STOP
    else -> null
}

class HomeAssistantClient(
    private val httpClient: OkHttpClient,
    private val json: Json,
) {
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    /**
     * [entityId]'s state as soon as the subscription starts, then each change to it.
     * Home Assistant sends only this entity's updates rather than every state change
     * in the house. With a blank [entityId], just holds the connection open so
     * [connectionState] still reflects Home Assistant. Never completes normally.
     */
    fun entityStates(baseUrl: String, token: String, entityId: String): Flow<HomeAssistantEntityState> =
        subscribe(baseUrl, token, entityId, reportConnection = true)
            .map { HomeAssistantEntityState(it.state, it.lastChanged) }
            .distinctUntilChanged()

    /**
     * [entityId] with its attributes as soon as the subscription starts, then after every
     * change to its state or attributes. Uses a connection of its own that, unlike
     * [entityStates], doesn't affect [connectionState]. Never completes normally.
     */
    fun entities(baseUrl: String, token: String, entityId: String): Flow<HomeAssistantEntity> =
        subscribe(baseUrl, token, entityId, reportConnection = false)

    private fun subscribe(
        baseUrl: String,
        token: String,
        entityId: String,
        reportConnection: Boolean,
    ): Flow<HomeAssistantEntity> = callbackFlow {
        fun report(state: ConnectionState) {
            if (reportConnection) _connectionState.value = state
        }
        report(ConnectionState.CONNECTING)
        val request = Request.Builder().url(homeAssistantWebSocketUrl(baseUrl)).build()
        val listener = object : WebSocketListener() {
            // Only touched on OkHttp's reader thread.
            private var current: HomeAssistantEntity? = null

            override fun onMessage(webSocket: WebSocket, text: String) {
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                when (root.string("type")) {
                    "auth_required" -> webSocket.send(
                        buildJsonObject {
                            put("type", "auth")
                            put("access_token", token)
                        }.toString(),
                    )
                    "auth_ok" -> if (entityId.isBlank()) {
                        report(ConnectionState.CONNECTED)
                    } else {
                        webSocket.send(
                            buildJsonObject {
                                put("id", SUBSCRIPTION_ID)
                                put("type", "subscribe_entities")
                                putJsonArray("entity_ids") { add(entityId) }
                            }.toString(),
                        )
                    }
                    "auth_invalid" -> close(
                        HomeAssistantAuthenticationException("Home Assistant rejected the token"),
                    )
                    "result" -> if (root["success"]?.jsonPrimitive?.booleanOrNull == true) {
                        report(ConnectionState.CONNECTED)
                    } else {
                        close(IOException("Home Assistant refused the subscription: ${root["error"]}"))
                    }
                    "event" -> {
                        val update = root["event"]?.jsonObject ?: return
                        // The first event is the snapshot, so report it even if the entity is missing.
                        val next = update.entityUpdate(entityId, current)
                            ?: if (current == null) HomeAssistantEntity(null) else return
                        current = next
                        trySend(next)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Finish the close handshake now (e.g. Home Assistant restarting) rather
                // than waiting for a missed ping to notice.
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                report(ConnectionState.ERROR)
                close(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                report(ConnectionState.DISCONNECTED)
                close(IOException("Home Assistant WebSocket closed: $code $reason"))
            }
        }
        val webSocket = httpClient.newWebSocket(request, listener)
        awaitClose {
            webSocket.close(1000, "Configuration changed")
            report(ConnectionState.DISCONNECTED)
        }
    }

    private companion object {
        const val SUBSCRIPTION_ID = 1
    }
}

internal fun homeAssistantWebSocketUrl(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    val wsBase = when {
        clean.startsWith("https://") -> "wss://${clean.removePrefix("https://")}"
        clean.startsWith("http://") -> "ws://${clean.removePrefix("http://")}"
        clean.startsWith("wss://") || clean.startsWith("ws://") -> clean
        else -> "ws://$clean"
    }
    return "$wsBase/api/websocket"
}

/**
 * Applies a `subscribe_entities` event to [entityId]: "a" carries its full state,
 * "c" its changed fields under "+" and removed attributes under "-", and "r" lists
 * removed entities. Returns null when the event doesn't mention the entity.
 */
internal fun JsonObject.entityUpdate(
    entityId: String,
    previous: HomeAssistantEntity?,
): HomeAssistantEntity? {
    (get("a") as? JsonObject)?.get(entityId)?.jsonObject?.let { added ->
        return HomeAssistantEntity(
            state = added.string("s"),
            attributes = added["a"] as? JsonObject ?: JsonObject(emptyMap()),
            lastChanged = added.epochSeconds("lc"),
        )
    }
    (get("c") as? JsonObject)?.get(entityId)?.jsonObject?.let { diff ->
        val base = previous ?: HomeAssistantEntity(null)
        val changed = diff["+"] as? JsonObject
        val removedAttributes = ((diff["-"] as? JsonObject)?.get("a") as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        val changedAttributes = changed?.get("a") as? JsonObject ?: JsonObject(emptyMap())
        return HomeAssistantEntity(
            state = changed?.string("s") ?: base.state,
            attributes = JsonObject(base.attributes - removedAttributes.toSet() + changedAttributes),
            lastChanged = changed?.epochSeconds("lc") ?: base.lastChanged,
        )
    }
    if ((get("r") as? JsonArray)?.any { it.jsonPrimitive.contentOrNull == entityId } == true) {
        return HomeAssistantEntity(null)
    }
    return null
}

internal fun JsonObject.string(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull

internal fun JsonObject.epochSeconds(key: String): Instant? =
    get(key)?.jsonPrimitive?.doubleOrNull?.let { Instant.ofEpochMilli((it * 1_000).toLong()) }
