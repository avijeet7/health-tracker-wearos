package com.avijeet.healthtracker.ui

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.avijeet.healthtracker.BuildConfig
import com.avijeet.healthtracker.data.SampleQueue
import com.avijeet.healthtracker.data.Settings
import com.avijeet.healthtracker.health.HealthPermissions
import com.avijeet.healthtracker.health.PassiveRegistration
import com.avijeet.healthtracker.health.apiName
import com.avijeet.healthtracker.health.heartRateSample
import com.avijeet.healthtracker.sync.UploadWorker
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Root() } }
    }
}

/** Pairing screen until a device token is saved; main screen afterwards. */
@Composable
private fun Root() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val state by settings.state.collectAsState(initial = null)
    // Keep collecting while unpaired (if permissions were granted earlier); samples wait in the queue.
    LaunchedEffect(Unit) {
        try {
            PassiveRegistration.register(context)
        } catch (e: Exception) {
            Log.e(TAG, "Passive registration failed", e)
        }
    }
    val token = state?.token ?: return // DataStore still loading
    if (token.isEmpty()) PairScreen() else MainScreen()
}

private const val TAG = "MainScreen"
private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { Settings(context) }
    val queue = remember { SampleQueue.get(context) }
    val status by settings.state.collectAsState(initial = null)
    val queued by queue.size.collectAsState()

    var hasFg by remember { mutableStateOf(HealthPermissions.hasForeground(context)) }
    var hasBg by remember { mutableStateOf(HealthPermissions.hasBackground(context)) }
    var passiveTypes by remember { mutableStateOf<List<String>>(emptyList()) }
    var liveBpm by remember { mutableStateOf<Double?>(null) }
    var liveCount by remember { mutableIntStateOf(0) }
    var hrAvailability by remember { mutableStateOf("waiting") }

    fun refreshPermissions() {
        hasFg = HealthPermissions.hasForeground(context)
        hasBg = HealthPermissions.hasBackground(context)
    }

    val requestBg = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshPermissions()
    }
    val requestFg = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshPermissions()
    }

    // Re-check permissions when returning from the system settings screen.
    LifecycleResumeEffect(Unit) {
        refreshPermissions()
        onPauseOrDispose { }
    }

    // (Re)register passive monitoring whenever permissions change.
    LaunchedEffect(hasFg, hasBg) {
        passiveTypes = try {
            PassiveRegistration.register(context).map { it.apiName() }
        } catch (e: Exception) {
            Log.e(TAG, "Passive registration failed", e)
            listOf("error: ${e.message}")
        }
    }

    // Live heart rate while this screen is visible; readings are queued every 5 s.
    if (hasFg) {
        DisposableEffect(Unit) {
            val client = HealthServices.getClient(context).measureClient
            var lastQueued = Instant.EPOCH
            val callback = object : MeasureCallback {
                override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {
                    Log.i(TAG, "Live HR availability: $availability")
                    hrAvailability = availability.toString()
                }

                override fun onRegistered() {
                    Log.i(TAG, "Live HR callback registered")
                }

                override fun onRegistrationFailed(throwable: Throwable) {
                    Log.e(TAG, "Live HR registration failed", throwable)
                    hrAvailability = "failed: ${throwable.message}"
                }

                override fun onDataReceived(data: DataPointContainer) {
                    val bpm = data.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value ?: return
                    Log.i(TAG, "Live HR: $bpm")
                    if (bpm <= 0.0) return
                    liveBpm = bpm
                    val now = Instant.now()
                    if (now.isAfter(lastQueued.plusSeconds(5))) {
                        lastQueued = now
                        liveCount++
                        scope.launch { queue.append(listOf(heartRateSample(bpm, now))) }
                    }
                }
            }
            client.registerMeasureCallback(DataType.HEART_RATE_BPM, callback)
            onDispose { client.unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, callback) }
        }
    }

    ScalingLazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Text(
                text = liveBpm?.let { "♥ ${it.toInt()} bpm" } ?: "♥ --",
                fontSize = 26.sp,
                color = MaterialTheme.colors.primary,
            )
        }
        item { Info("Sensor: $hrAvailability") }
        item { Info("Queued: $queued · live: $liveCount") }
        item {
            Info(
                status?.lastUpload?.let { "Uploaded ${status?.lastUploadCount} at ${TIME.format(it)}" }
                    ?: "No upload yet",
            )
        }
        status?.lastError?.let { err -> item { Info("Error: $err", MaterialTheme.colors.error) } }

        if (!hasFg) {
            item {
                ActionChip("Grant permissions") { requestFg.launch(HealthPermissions.foreground) }
            }
        } else if (!hasBg) {
            item {
                ActionChip("Allow background") { HealthPermissions.background?.let(requestBg::launch) }
            }
        }
        item {
            ActionChip("Upload now", primary = false) { UploadWorker.enqueueNow(context) }
        }
        item {
            ActionChip("Unpair", primary = false) { scope.launch { settings.clearToken() } }
        }
        item { Info("Passive: ${passiveTypes.joinToString().ifEmpty { "none" }}") }
        item { Info(BuildConfig.SERVER_URL) }
    }
}

@Composable
private fun Info(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colors.onBackground) {
    Text(text = text, fontSize = 12.sp, textAlign = TextAlign.Center, color = color)
}

@Composable
private fun ActionChip(label: String, primary: Boolean = true, onClick: () -> Unit) {
    Chip(
        onClick = onClick,
        label = { Text(label) },
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}
