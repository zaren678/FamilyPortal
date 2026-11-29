package com.johnanderson.familyportal.ha

import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException
import kotlin.random.Random

/**
 * Collects [connect] for as long as this is collected, reconnecting after any failure
 * (quickly once a connection has worked) and refreshing the token after auth failures.
 * [transform] sees each item with whether it's the first on its connection, which is
 * the current state rather than a change; null results are dropped.
 */
internal fun <T, R : Any> reconnectingSubscription(
    logTag: String,
    accessToken: suspend (forceRefresh: Boolean) -> String?,
    connect: (token: String) -> Flow<T>,
    transform: (item: T, initial: Boolean) -> R?,
): Flow<R> {
    var failures = 0
    var forceRefresh = false
    return flow {
        val token = accessToken(forceRefresh)
        forceRefresh = false
        if (token.isNullOrBlank()) throw IOException("Not signed in to Home Assistant")
        var connected = false
        emitAll(
            connect(token).mapNotNull { item ->
                val initial = !connected
                if (initial) {
                    connected = true
                    failures = 0
                }
                transform(item, initial)
            },
        )
        throw IOException("Home Assistant event stream ended")
    }.retryWhen { cause, _ ->
        if (cause is HomeAssistantAuthenticationException) forceRefresh = true
        Log.w(logTag, "Home Assistant event stream failed; retrying", cause)
        delay(reconnectDelayMillis(failures++))
        true
    }
}

/** 1, 2, 4, 8, then every 15 seconds, with jitter. Home Assistant is usually on the LAN, so retrying is cheap. */
internal fun reconnectDelayMillis(failures: Int): Long =
    (1_000L shl failures.coerceIn(0, 4)).coerceAtMost(15_000L) + Random.nextLong(0, 250)
