package com.johnanderson.familyportal.tv.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Debug-only trigger for the volume bar, so it can be tried over other apps via adb without touching the receiver. */
class DebugVolumeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val level = if (intent.hasExtra("level")) intent.getFloatExtra("level", 0f) else null
        runCatching { TvOverlayService.showTestVolumeBar(context, level, intent.getBooleanExtra("muted", false)) }
            .onFailure { Log.e("FamilyPortalVolume", "Unable to show the test volume bar", it) }
    }
}
