package com.amapilot.navigation

import android.content.Context
import android.content.Intent

/** Release no-op. Indoor positioning remains unavailable until a real provider is integrated. */
internal object DebugIndoorFixProvider {
    fun start(context: Context, intent: Intent) = Unit
    fun stop() = Unit
}
