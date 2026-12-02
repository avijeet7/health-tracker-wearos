package com.avijeet.healthtracker.health

import android.os.SystemClock
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.UserActivityInfo
import androidx.health.services.client.data.UserActivityState
import com.avijeet.healthtracker.data.SampleDto
import java.lang.reflect.Modifier
import java.time.Instant
import java.time.temporal.ChronoUnit

const val SOURCE = "wearos.healthservices"

/** API names that differ from the Health Services constant name. */
private val NAME_OVERRIDES: Map<DataType<*, *>, String> = mapOf(
    DataType.HEART_RATE_BPM to "HEART_RATE",
)

/** Units for the types we know; anything else is sent with unit "". */
private val UNITS: Map<DataType<*, *>, String> = mapOf(
    DataType.HEART_RATE_BPM to "BPM",
    DataType.STEPS to "count",
    DataType.STEPS_DAILY to "count",
    DataType.WALKING_STEPS to "count",
    DataType.RUNNING_STEPS to "count",
    DataType.STEPS_PER_MINUTE to "steps/min",
    DataType.CALORIES to "kcal",
    DataType.CALORIES_DAILY to "kcal",
    DataType.DISTANCE to "m",
    DataType.DISTANCE_DAILY to "m",
    DataType.FLAT_GROUND_DISTANCE to "m",
    DataType.INCLINE_DISTANCE to "m",
    DataType.DECLINE_DISTANCE to "m",
    DataType.FLOORS to "floors",
    DataType.FLOORS_DAILY to "floors",
    DataType.ELEVATION_GAIN to "m",
    DataType.ELEVATION_GAIN_DAILY to "m",
    DataType.ELEVATION_LOSS to "m",
    DataType.ABSOLUTE_ELEVATION to "m",
    DataType.SPEED to "m/s",
    DataType.PACE to "ms/km",
    DataType.VO2_MAX to "mL/kg/min",
    DataType.FLAT_GROUND_DURATION to "ms",
    DataType.INCLINE_DURATION to "ms",
    DataType.DECLINE_DURATION to "ms",
    DataType.RESTING_EXERCISE_DURATION to "ms",
    DataType.STRIDE_LENGTH to "m",
    DataType.GROUND_CONTACT_TIME to "ms",
    DataType.VERTICAL_OSCILLATION to "cm",
    DataType.VERTICAL_RATIO to "%",
    DataType.SWIMMING_STROKES to "count",
    DataType.SWIMMING_LAP_COUNT to "count",
    DataType.REP_COUNT to "count",
    DataType.GOLF_SHOT_COUNT to "count",
)

/**
 * Health Services constant name for every public `DataType.X` field (e.g. "Daily Steps" → STEPS_DAILY),
 * so types added in future library versions get a sensible name without code changes.
 */
private val CONSTANT_NAMES: Map<DataType<*, *>, String> by lazy {
    DataType::class.java.fields
        .filter { Modifier.isStatic(it.modifiers) && DataType::class.java.isAssignableFrom(it.type) }
        .mapNotNull { f -> (runCatching { f.get(null) }.getOrNull() as? DataType<*, *>)?.let { it to f.name } }
        .toMap()
}

/** API type name for a Health Services data type, UPPER_SNAKE. */
fun DataType<*, *>.apiName(): String =
    NAME_OVERRIDES[this] ?: CONSTANT_NAMES[this] ?: name.toUpperSnake()

fun DataType<*, *>.apiUnit(): String = UNITS[this].orEmpty()

private fun String.toUpperSnake(): String =
    replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
        .replace(Regex("[^A-Za-z0-9]+"), "_")
        .trim('_')
        .uppercase()

/** Wall-clock time of device boot; Health Services timestamps are relative to boot. */
fun bootInstant(): Instant =
    Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())

/** Converts every numeric data point; non-numeric values (e.g. LOCATION) are skipped. */
fun DataPointContainer.toSamples(boot: Instant = bootInstant()): List<SampleDto> {
    val out = mutableListOf<SampleDto>()
    for (p in sampleDataPoints) {
        val v = (p.value as? Number)?.toDouble() ?: continue
        if (p.dataType == DataType.HEART_RATE_BPM && v <= 0.0) continue // 0 = no reading
        val t = p.getTimeInstant(boot).rfc3339()
        out += SampleDto(p.dataType.apiName(), v, p.dataType.apiUnit(), t, t, SOURCE)
    }
    for (p in intervalDataPoints) {
        val v = (p.value as? Number)?.toDouble() ?: continue
        out += SampleDto(
            p.dataType.apiName(), v, p.dataType.apiUnit(),
            p.getStartInstant(boot).rfc3339(), p.getEndInstant(boot).rfc3339(), SOURCE,
        )
    }
    return out
}

/** USER_ACTIVITY sample: value 1, unit = ASLEEP | EXERCISE | PASSIVE | UNKNOWN, at the state change. */
fun UserActivityInfo.toSample(): SampleDto {
    val state = when (userActivityState) {
        UserActivityState.USER_ACTIVITY_ASLEEP -> "ASLEEP"
        UserActivityState.USER_ACTIVITY_EXERCISE -> "EXERCISE"
        UserActivityState.USER_ACTIVITY_PASSIVE -> "PASSIVE"
        else -> "UNKNOWN"
    }
    val t = stateChangeTime.rfc3339()
    return SampleDto("USER_ACTIVITY", 1.0, state, t, t, SOURCE)
}

fun heartRateSample(bpm: Double, at: Instant): SampleDto {
    val t = at.rfc3339()
    return SampleDto("HEART_RATE", bpm, "BPM", t, t, SOURCE)
}

fun Instant.rfc3339(): String = truncatedTo(ChronoUnit.MILLIS).toString()
