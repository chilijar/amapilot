package com.amapilot.navigation

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/** Debug-only entry point for the deterministic garage-to-street navigation scenario. */
class GarageExitDebugActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchScenario()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchScenario()
    }

    /** Forwards each injected scenario, including repeated single-top launches. */
    private fun launchScenario() {
        val startLat = intent.getDoubleExtra(EXTRA_START_LAT, DEFAULT_START_LAT)
        val startLng = intent.getDoubleExtra(EXTRA_START_LNG, DEFAULT_START_LNG)
        val exitLat = intent.getDoubleExtra(EXTRA_EXIT_LAT, DEFAULT_EXIT_LAT)
        val exitLng = intent.getDoubleExtra(EXTRA_EXIT_LNG, DEFAULT_EXIT_LNG)
        val floor = intent.getIntExtra(EXTRA_FLOOR, DEFAULT_GARAGE_FLOOR)
        val emulator = intent.getBooleanExtra(EXTRA_EMULATOR, true)
        val replayOnly = intent.getBooleanExtra(EXTRA_REPLAY_ONLY, false)
        startActivity(
            Intent(this, com.amapilot.ui.MainActivity::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_START_LAT, startLat)
                .putExtra(EXTRA_START_LNG, startLng)
                .putExtra(EXTRA_EXIT_LAT, exitLat)
                .putExtra(EXTRA_EXIT_LNG, exitLng)
                .putExtra(EXTRA_DESTINATION_NAME, intent.getStringExtra(EXTRA_DESTINATION_NAME))
                .putExtra(EXTRA_FLOOR, floor)
                .putExtra(EXTRA_EMULATOR, emulator)
                .putExtra(EXTRA_REPLAY_ONLY, replayOnly)
                .putExtra(EXTRA_SPEED_FOLLOWS_LIMIT, intent.getBooleanExtra(EXTRA_SPEED_FOLLOWS_LIMIT, false))
                .putExtra(EXTRA_ENABLE_INDOOR_REPLAY, intent.getBooleanExtra(EXTRA_ENABLE_INDOOR_REPLAY, false))
                .putExtra(EXTRA_FIX_COUNT, intent.getIntExtra(EXTRA_FIX_COUNT, 20))
                .putExtra(EXTRA_FIX_INTERVAL_MS, intent.getLongExtra(EXTRA_FIX_INTERVAL_MS, 1000L))
                .putExtra(EXTRA_STEP_METERS, intent.getFloatExtra(EXTRA_STEP_METERS, 1.5f))
                .putExtra(EXTRA_BEARING, intent.getFloatExtra(EXTRA_BEARING, 0f))
                .putExtra(EXTRA_ACCURACY, intent.getFloatExtra(EXTRA_ACCURACY, 5f))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    companion object {
        const val ACTION_START = "com.amapilot.debug.START_GARAGE_EXIT_NAVIGATION"
        const val EXTRA_START_LAT = "garage_start_lat"
        const val EXTRA_START_LNG = "garage_start_lng"
        const val EXTRA_EXIT_LAT = "garage_exit_lat"
        const val EXTRA_EXIT_LNG = "garage_exit_lng"
        const val EXTRA_DESTINATION_NAME = "navigation_destination_name"
        const val EXTRA_FLOOR = "garage_floor_index"
        const val EXTRA_EMULATOR = "garage_emulator"
        const val EXTRA_REPLAY_ONLY = "indoor_replay_only"
        const val EXTRA_SPEED_FOLLOWS_LIMIT = "garage_speed_follows_limit"
        const val EXTRA_ENABLE_INDOOR_REPLAY = "enable_indoor_replay"
        const val EXTRA_FIX_COUNT = "indoor_fix_count"
        const val EXTRA_FIX_INTERVAL_MS = "indoor_fix_interval_ms"
        const val EXTRA_STEP_METERS = "indoor_fix_step_meters"
        const val EXTRA_BEARING = "indoor_fix_bearing"
        const val EXTRA_ACCURACY = "indoor_fix_accuracy"

        /** Default underground floor for the DHU garage-display scenario. */
        const val DEFAULT_GARAGE_FLOOR = -3

        // Beijing apm underground parking POI and a nearby street-side exit point.
        const val DEFAULT_START_LAT = 39.914788
        const val DEFAULT_START_LNG = 116.412221
        const val DEFAULT_EXIT_LAT = 39.914339
        const val DEFAULT_EXIT_LNG = 116.411923
    }
}
