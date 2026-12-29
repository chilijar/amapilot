package com.amapilot.navigation

import com.amap.api.maps.model.LatLng

/** A floor-aware indoor fix candidate supplied by an indoor provider or a debug replay. */
data class IndoorFix(
    val position: LatLng,
    val floor: String,
    val accuracyMeters: Float,
    val timestampMs: Long,
    val source: String,
    val bearingDegrees: Float? = null,
    /** Provider building identifier. Null is reserved for explicit debug samples. */
    val buildingId: String? = null,
)

/** Shared indoor-fix channel. Live indoor evidence and explicitly enabled debug replay share this channel. */
object IndoorFixSession {
    private val mutableFix = kotlinx.coroutines.flow.MutableStateFlow<IndoorFix?>(null)
    val fix: kotlinx.coroutines.flow.StateFlow<IndoorFix?> = mutableFix

    internal fun publish(fix: IndoorFix?) {
        mutableFix.value = fix
    }
}
