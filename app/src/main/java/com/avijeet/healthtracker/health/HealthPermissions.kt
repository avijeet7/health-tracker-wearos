package com.avijeet.healthtracker.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Wear OS 6 (API 36) replaced BODY_SENSORS with granular health permissions,
 * so the permission names depend on the OS version.
 */
object HealthPermissions {
    private const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
    private const val READ_IN_BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

    /** Must be granted first, while the app is in the foreground. */
    val foreground: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 36) {
            arrayOf(READ_HEART_RATE, Manifest.permission.ACTIVITY_RECOGNITION)
        } else {
            arrayOf(Manifest.permission.BODY_SENSORS, Manifest.permission.ACTIVITY_RECOGNITION)
        }

    /** Needed for passive heart rate while the app isn't on screen; null if the OS has none. */
    val background: String?
        get() = when {
            Build.VERSION.SDK_INT >= 36 -> READ_IN_BACKGROUND
            Build.VERSION.SDK_INT >= 33 -> Manifest.permission.BODY_SENSORS_BACKGROUND
            else -> null
        }

    fun hasForeground(context: Context) = foreground.all { granted(context, it) }

    fun hasBackground(context: Context) = background?.let { granted(context, it) } ?: true

    private fun granted(context: Context, p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
}
