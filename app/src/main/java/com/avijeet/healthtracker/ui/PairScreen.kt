package com.avijeet.healthtracker.ui

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.avijeet.healthtracker.BuildConfig
import com.avijeet.healthtracker.data.ApiClient
import com.avijeet.healthtracker.data.PairPollResult
import com.avijeet.healthtracker.data.Settings
import com.avijeet.healthtracker.sync.UploadWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val TAG = "PairScreen"
private const val POLL_MS = 5_000L

/**
 * Shown while no device token is saved. Gets a pairing code from the server, shows it, and polls
 * until the user enters it on the website. On success the token is saved, which switches the
 * app to the main screen.
 */
@Composable
fun PairScreen() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val api = remember { ApiClient() }
    var code by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Getting code…") }

    LaunchedEffect(Unit) {
        val deviceId = settings.deviceId()
        while (true) {
            // 1. Get a fresh code (retry every 5 s on network/server errors).
            val start = try {
                api.pairStart(BuildConfig.SERVER_URL, deviceId, Build.MODEL)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "pair/start failed", e)
                code = null
                status = "Can't reach server, retrying…"
                delay(POLL_MS)
                continue
            }
            code = start.code
            status = "Waiting…"
            val deadline = System.currentTimeMillis() + start.expiresIn * 1000

            // 2. Poll until paired, expired, or the code's lifetime is over.
            while (System.currentTimeMillis() < deadline) {
                delay(POLL_MS)
                val result = try {
                    api.pairPoll(BuildConfig.SERVER_URL, start.pairSecret)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "pair/poll failed; retrying", e)
                    status = "Connection problem, retrying…"
                    continue
                }
                when (result) {
                    PairPollResult.Pending -> status = "Waiting…"
                    PairPollResult.Expired -> break
                    is PairPollResult.Paired -> {
                        Log.i(TAG, "Paired")
                        settings.saveToken(result.token)
                        // Upload whatever was collected while unpaired.
                        UploadWorker.enqueueNow(context)
                        return@LaunchedEffect
                    }
                }
            }
            Log.i(TAG, "Code expired; requesting a new one")
            code = null
            status = "Code expired, getting a new one…"
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Pair this watch", fontSize = 14.sp, textAlign = TextAlign.Center)
        Text(
            text = code?.chunked(3)?.joinToString(" ") ?: "--- ---",
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colors.primary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "Enter at ${displayHost(BuildConfig.SERVER_URL)}/devices",
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
        Text(status, fontSize = 11.sp, textAlign = TextAlign.Center, color = MaterialTheme.colors.secondary)
    }
}

/** "https://x.sslip.io" → "x.sslip.io"; keeps a non-default port such as ":8080". */
private fun displayHost(serverUrl: String): String =
    Uri.parse(serverUrl).authority?.takeIf { it.isNotEmpty() } ?: serverUrl.substringAfter("://").trimEnd('/')
