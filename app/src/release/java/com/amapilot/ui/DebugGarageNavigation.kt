package com.amapilot.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import com.amap.api.maps.model.LatLng
import kotlinx.coroutines.CoroutineScope

/** No-op bridge so release navigation has no debug intent handling. */
internal object DebugGarageNavigation {
    val requestedFloor = mutableStateOf<Int?>(null)

    fun consume(
        context: Context,
        intent: Intent?,
        scope: CoroutineScope,
        onStarted: (destination: LatLng, name: String, pathId: Int) -> Unit,
    ) = Unit
}
