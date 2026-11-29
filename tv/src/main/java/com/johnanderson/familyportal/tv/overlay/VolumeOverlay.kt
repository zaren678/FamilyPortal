package com.johnanderson.familyportal.tv.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.johnanderson.familyportal.ha.MediaPlayerVolume
import com.johnanderson.familyportal.tv.ui.FamilyPortalTvTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A volume bar at the bottom of the screen, drawn over whatever is playing, for a
 * receiver or soundbar that can't show its own over a 4K picture. Never takes the
 * remote. Requires the "Display over other apps" permission. Call from the main thread.
 */
class VolumeOverlay(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val volume = mutableStateOf(MediaPlayerVolume(level = 0.0, muted = false))
    private var view: ComposeView? = null
    private var owner: OverlayLifecycleOwner? = null
    private var hideJob: Job? = null
    private val _showing = MutableStateFlow(false)
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    /** Shows [volume], or updates the bar already showing, until [durationMillis] after the last call. */
    fun show(volume: MediaPlayerVolume, durationMillis: Long = DISPLAY_MILLIS) {
        this.volume.value = volume
        if (view == null && !addWindow()) return
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(durationMillis)
            removeWindow()
        }
    }

    fun hide() {
        hideJob?.cancel()
        hideJob = null
        removeWindow()
    }

    private fun addWindow(): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "Skipping the volume bar: \"Display over other apps\" isn't allowed")
            return false
        }
        val owner = OverlayLifecycleOwner().apply { resume() }
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                FamilyPortalTvTheme {
                    val current by volume
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                        VolumeBar(current)
                    }
                }
            }
        }
        return runCatching { windowManager.addView(view, layoutParams()) }
            .onSuccess {
                this.view = view
                this.owner = owner
                _showing.value = true
            }
            .onFailure {
                Log.e(TAG, "Unable to show the volume bar", it)
                owner.destroy()
            }
            .isSuccess
    }

    private fun removeWindow() {
        view?.let { runCatching { windowManager.removeView(it) } }
        owner?.destroy()
        view = null
        owner = null
        _showing.value = false
    }

    private fun layoutParams(): WindowManager.LayoutParams {
        val metrics = context.resources.displayMetrics
        return WindowManager.LayoutParams(
            // Full width with the bar centred inside: Android squeezes wrap-content
            // windows to dialog width on wide screens, which wraps the number.
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Never FLAG_NOT_TOUCHABLE: Android 12+ caps touch-through overlays at 80% opacity.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Bottom centre, inside the same ~5% overscan margin the dashboard uses.
            gravity = Gravity.BOTTOM
            y = (metrics.heightPixels * 0.05f).toInt()
            // Fades in and out like a toast.
            windowAnimations = android.R.style.Animation_Toast
            title = "Family Portal volume"
        }
    }

    private companion object {
        const val TAG = "FamilyPortalVolume"
        const val DISPLAY_MILLIS = 2_500L
    }
}

@Composable
private fun VolumeBar(volume: MediaPlayerVolume) {
    val fill by animateFloatAsState(volume.level.toFloat(), label = "volume")
    val fillColor = if (volume.muted) Color.White.copy(alpha = 0.4f) else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(percent = 50))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (volume.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(28.dp),
        )
        Box(
            Modifier
                .width(320.dp)
                .height(8.dp)
                .background(Color.White.copy(alpha = 0.25f), CircleShape),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fill)
                    .background(fillColor, CircleShape),
            )
        }
        Text(
            volumeLabel(volume),
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.End,
            // Wide enough for "45.5" so the bar doesn't shift as the number changes.
            modifier = Modifier.widthIn(min = 56.dp),
        )
    }
}

/**
 * The volume as the device shows it: Home Assistant's 0–1 level times 100. A Denon
 * receiver in its default 0–98 scale steps by halves (Home Assistant's level is its
 * dB + 80, over 100), and Sonos shows whole numbers from 0 to 100.
 */
internal fun volumeLabel(volume: MediaPlayerVolume): String {
    if (volume.muted) return "Muted"
    val halfSteps = (volume.level * 200).roundToInt()
    return if (halfSteps % 2 == 0) "${halfSteps / 2}" else "${halfSteps / 2}.5"
}
