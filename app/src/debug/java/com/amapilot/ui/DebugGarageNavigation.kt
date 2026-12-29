package com.amapilot.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import com.amap.api.maps.model.LatLng
import com.amapilot.navigation.DebugIndoorFixProvider
import com.amapilot.navigation.GarageExitDebugActivity
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.RoutePlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import com.amapilot.navigation.IndoorFixSession

/** Debug-only bridge that starts the production TBT stack from an injected garage origin. */
internal object DebugGarageNavigation {
    private const val TAG = "GarageExitDebug"
    val requestedFloor = mutableStateOf<Int?>(null)

    fun consume(
        context: Context,
        intent: Intent?,
        scope: CoroutineScope,
        onStarted: (destination: LatLng, name: String, pathId: Int) -> Unit,
    ) {
        if (intent?.action != GarageExitDebugActivity.ACTION_START) return
        val startLat = intent.getDoubleExtra(GarageExitDebugActivity.EXTRA_START_LAT, Double.NaN)
        val startLng = intent.getDoubleExtra(GarageExitDebugActivity.EXTRA_START_LNG, Double.NaN)
        val exitLat = intent.getDoubleExtra(GarageExitDebugActivity.EXTRA_EXIT_LAT, Double.NaN)
        val exitLng = intent.getDoubleExtra(GarageExitDebugActivity.EXTRA_EXIT_LNG, Double.NaN)
        val emulator = intent.getBooleanExtra(GarageExitDebugActivity.EXTRA_EMULATOR, true)
        val floor = intent.getIntExtra(GarageExitDebugActivity.EXTRA_FLOOR, GarageExitDebugActivity.DEFAULT_GARAGE_FLOOR)
        if (startLat !in -90.0..90.0 || startLng !in -180.0..180.0 ||
            exitLat !in -90.0..90.0 || exitLng !in -180.0..180.0
        ) {
            android.util.Log.e(TAG, "invalid garage route coordinates")
            return
        }
        requestedFloor.value = floor
        val indoorReplay = intent.getBooleanExtra(
            GarageExitDebugActivity.EXTRA_ENABLE_INDOOR_REPLAY, false
        )
        if (indoorReplay) DebugIndoorFixProvider.start(context, intent)
        else DebugIndoorFixProvider.stop()
        if (intent.getBooleanExtra(GarageExitDebugActivity.EXTRA_REPLAY_ONLY, false)) {
            android.util.Log.i(TAG, "indoor fix replay-only mode")
            return
        }
        scope.launch {
            val name = intent.getStringExtra(GarageExitDebugActivity.EXTRA_DESTINATION_NAME)
                ?.takeIf { it.isNotBlank() } ?: "地库出口"
            val from = LatLng(startLat, startLng)
            val to = LatLng(exitLat, exitLng)
            val route = runCatching { RoutePlanner(context).planDriveRoutes(from, to).firstOrNull() }
                .onFailure { android.util.Log.e(TAG, "garage exit route planning failed", it) }
                .getOrNull() ?: return@launch
            val followsLimit = emulator && intent.getBooleanExtra(
                GarageExitDebugActivity.EXTRA_SPEED_FOLLOWS_LIMIT, false
            )
            val started = runCatching {
                NaviSession.start(
                    context = context,
                    emulator = emulator,
                    destination = to,
                    initialPathId = route.pathId,
                    destinationName = name,
                )
            }.getOrDefault(false)
            if (!started) {
                if (followsLimit) NaviSession.setEmulatorLimitFollow(false)
                DebugIndoorFixProvider.stop()
                return@launch
            }
            if (indoorReplay && emulator) {
                // The indoor sample track is a display test, not an SDK garage route.
                NaviSession.setEmulatorLimitFollow(false)
                scope.launch {
                    delay(1_100L)
                    IndoorFixSession.fix.first { it == null }
                    NaviSession.setEmulatorLimitFollow(followsLimit)
                    android.util.Log.i(TAG, "indoor replay ended; road speed limit follow=$followsLimit")
                }
            } else NaviSession.setEmulatorLimitFollow(followsLimit)
            onStarted(to, name, route.pathId)
            android.util.Log.i(
                TAG,
                "garage navigation started floor=$floor from=$from to=$to " +
                    "route=${route.lengthMeters}m emulator=$emulator " +
                    "speedFollowsLimit=${intent.getBooleanExtra(GarageExitDebugActivity.EXTRA_SPEED_FOLLOWS_LIMIT, false)}"
            )
        }
    }
}
