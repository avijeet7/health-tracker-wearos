package com.avijeet.healthtracker.health

import android.content.Context
import android.util.Log
import androidx.concurrent.futures.await
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig

/** Registers [PassiveDataService] with Health Services for every metric this watch can provide. */
object PassiveRegistration {
    private const val TAG = "PassiveRegistration"

    /** Fallback if the full set is rejected (e.g. a type needs a permission we don't hold). */
    private val CORE: Set<DataType<*, *>> = setOf(
        DataType.HEART_RATE_BPM,
        DataType.STEPS_DAILY,
        DataType.CALORIES_DAILY,
        DataType.DISTANCE_DAILY,
        DataType.FLOORS_DAILY,
    )

    /** Returns the data types actually registered. */
    suspend fun register(context: Context): Set<DataType<*, *>> {
        if (!HealthPermissions.hasForeground(context)) {
            Log.i(TAG, "Skipping registration: permissions not granted")
            return emptySet()
        }
        val client = HealthServices.getClient(context).passiveMonitoringClient
        val caps = client.getCapabilitiesAsync().await()
        Log.i(TAG, "Capabilities: $caps")

        var types: Set<DataType<*, *>> = caps.supportedDataTypesPassiveMonitoring
            // LOCATION isn't numeric and would need the location permission.
            .filter { it != DataType.LOCATION }
            .toSet()
        if (!HealthPermissions.hasBackground(context)) {
            // Passive heart rate requires the background permission.
            types = types - DataType.HEART_RATE_BPM
        }
        val activityInfo = caps.supportedUserActivityStates.isNotEmpty()
        if (types.isEmpty() && !activityInfo) return emptySet()

        return try {
            setListener(client, types, activityInfo)
        } catch (e: Exception) {
            val fallback = types intersect CORE
            Log.w(TAG, "Registering all ${types.size} types failed; falling back to $fallback", e)
            setListener(client, fallback, activityInfo)
        }
    }

    private suspend fun setListener(
        client: androidx.health.services.client.PassiveMonitoringClient,
        types: Set<DataType<*, *>>,
        activityInfo: Boolean,
    ): Set<DataType<*, *>> {
        val config = PassiveListenerConfig.builder()
            .setDataTypes(types)
            .setShouldUserActivityInfoBeRequested(activityInfo)
            .build()
        client.setPassiveListenerServiceAsync(PassiveDataService::class.java, config).await()
        Log.i(TAG, "Registered passive types: ${types.map { it.apiName() }} userActivity=$activityInfo")
        return types
    }
}
