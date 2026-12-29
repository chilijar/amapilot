package com.amapilot.navigation

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.amap.api.maps.model.LatLng

/** Replays explicitly injected indoor positions. Samples are test data, not SDK indoor fixes. */
internal object DebugIndoorFixProvider {
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0

    fun start(context: Context, intent: Intent) {
        val lat = intent.getDoubleExtra(GarageExitDebugActivity.EXTRA_START_LAT, Double.NaN)
        val lng = intent.getDoubleExtra(GarageExitDebugActivity.EXTRA_START_LNG, Double.NaN)
        val floorIndex = intent.getIntExtra(GarageExitDebugActivity.EXTRA_FLOOR, GarageExitDebugActivity.DEFAULT_GARAGE_FLOOR)
        val count = intent.getIntExtra(GarageExitDebugActivity.EXTRA_FIX_COUNT, 20).coerceIn(1, 600)
        val intervalMs = intent.getLongExtra(GarageExitDebugActivity.EXTRA_FIX_INTERVAL_MS, 1000L)
            .coerceIn(250L, 10_000L)
        val stepMeters = intent.getFloatExtra(GarageExitDebugActivity.EXTRA_STEP_METERS, 1.5f)
            .coerceIn(0f, 10f)
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return
        val run = ++generation
        val floor = when {
            floorIndex < 0 -> "B${-floorIndex}"
            floorIndex == 0 -> "1F"
            else -> "${floorIndex}F"
        }
        val bearing = intent.getFloatExtra(GarageExitDebugActivity.EXTRA_BEARING, 0f)
        val accuracy = intent.getFloatExtra(GarageExitDebugActivity.EXTRA_ACCURACY, 5f).coerceIn(0.5f, 100f)
        android.util.Log.i(TAG, "replay start floor=$floor count=$count interval=${intervalMs}ms step=${stepMeters}m")
        repeat(count) { index ->
            handler.postDelayed({
                if (run != generation) return@postDelayed
                val distance = stepMeters * index
                val north = distance * kotlin.math.cos(Math.toRadians(bearing.toDouble()))
                val east = distance * kotlin.math.sin(Math.toRadians(bearing.toDouble()))
                val dLat = north / 111_320.0
                val dLng = east / (111_320.0 * kotlin.math.cos(Math.toRadians(lat)))
                val fix = IndoorFix(
                    position = LatLng(lat + dLat, lng + dLng),
                    floor = floor,
                    accuracyMeters = accuracy,
                    timestampMs = android.os.SystemClock.elapsedRealtime(),
                    source = "debug-replay",
                    bearingDegrees = bearing,
                )
                IndoorFixSession.publish(fix)
                android.util.Log.i(TAG, "fix #${index + 1}/$count floor=$floor pos=${fix.position} acc=$accuracy")
            }, intervalMs * index)
        }
        handler.postDelayed({
            if (run == generation) IndoorFixSession.publish(null)
        }, intervalMs * count)
    }

    fun stop() {
        generation++
        handler.removeCallbacksAndMessages(null)
        IndoorFixSession.publish(null)
        android.util.Log.i(TAG, "replay stopped")
    }

    private const val TAG = "DebugIndoorFix"
}
