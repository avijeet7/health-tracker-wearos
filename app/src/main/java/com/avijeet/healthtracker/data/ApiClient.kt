package com.avijeet.healthtracker.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The server rejected the device token (HTTP 401): the watch must pair again. */
class UnauthorizedException(message: String) : IOException(message)

/** Result of one `POST /v1/pair/poll`. */
sealed interface PairPollResult {
    data object Pending : PairPollResult
    data class Paired(val token: String) : PairPollResult
    /** Code expired or was already used: start over with a new code. */
    data object Expired : PairPollResult
}

class ApiClient(
    private val http: OkHttpClient = defaultClient,
) {
    /** Posts all samples in batches of [BATCH_SIZE]; returns the summed server counts. */
    suspend fun upload(
        serverUrl: String,
        token: String,
        deviceId: String,
        samples: List<SampleDto>,
    ): MetricsResponse = withContext(Dispatchers.IO) {
        val url = endpoint(serverUrl, "/v1/metrics")
        var inserted = 0
        var duplicates = 0
        for (batch in samples.chunked(BATCH_SIZE)) {
            val body = json.encodeToString(MetricsRequest.serializer(), MetricsRequest(deviceId, batch))
            val request = Request.Builder()
                .url(url)
                .post(body.toRequestBody(JSON))
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.code == 401) throw UnauthorizedException("HTTP 401 from $url")
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} from $url: ${text.take(200)}")
                }
                val parsed = runCatching { json.decodeFromString(MetricsResponse.serializer(), text) }
                    .getOrDefault(MetricsResponse())
                inserted += parsed.inserted
                duplicates += parsed.duplicates
            }
        }
        MetricsResponse(inserted, duplicates)
    }

    /** `POST /v1/pair/start`: returns the code to show and the secret to poll with. */
    suspend fun pairStart(serverUrl: String, deviceId: String, deviceName: String): PairStartResponse =
        withContext(Dispatchers.IO) {
            val url = endpoint(serverUrl, "/v1/pair/start")
            val body = json.encodeToString(PairStartRequest.serializer(), PairStartRequest(deviceId, deviceName))
            http.newCall(Request.Builder().url(url).post(body.toRequestBody(JSON)).build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} from $url: ${text.take(200)}")
                json.decodeFromString(PairStartResponse.serializer(), text)
            }
        }

    /** `POST /v1/pair/poll`: 202 pending, 200 token, 410 expired/used. Other codes throw. */
    suspend fun pairPoll(serverUrl: String, pairSecret: String): PairPollResult = withContext(Dispatchers.IO) {
        val url = endpoint(serverUrl, "/v1/pair/poll")
        val body = json.encodeToString(PairPollRequest.serializer(), PairPollRequest(pairSecret))
        http.newCall(Request.Builder().url(url).post(body.toRequestBody(JSON)).build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            when (resp.code) {
                202 -> PairPollResult.Pending
                410 -> PairPollResult.Expired
                200 -> {
                    val parsed = json.decodeFromString(PairPollResponse.serializer(), text)
                    parsed.token?.takeIf { it.isNotBlank() }?.let { PairPollResult.Paired(it) }
                        ?: PairPollResult.Pending
                }
                else -> throw IOException("HTTP ${resp.code} from $url: ${text.take(200)}")
            }
        }
    }

    private fun endpoint(serverUrl: String, path: String) = serverUrl.trimEnd('/') + path

    companion object {
        const val BATCH_SIZE = 500
        private val JSON = "application/json".toMediaType()
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
