package com.avijeet.healthtracker.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SampleDto(
    val type: String,
    val value: Double,
    val unit: String,
    /** RFC3339 UTC, e.g. 2026-12-03T10:15:30Z */
    val start: String,
    val end: String,
    val source: String,
)

@Serializable
data class MetricsRequest(
    @SerialName("device_id") val deviceId: String,
    val samples: List<SampleDto>,
)

@Serializable
data class MetricsResponse(
    val inserted: Int = 0,
    val duplicates: Int = 0,
)

@Serializable
data class PairStartRequest(
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_name") val deviceName: String,
)

@Serializable
data class PairStartResponse(
    @SerialName("pair_secret") val pairSecret: String,
    val code: String,
    @SerialName("expires_in") val expiresIn: Long = 600,
)

@Serializable
data class PairPollRequest(@SerialName("pair_secret") val pairSecret: String)

@Serializable
data class PairPollResponse(
    val status: String? = null,
    val token: String? = null,
)
