package com.avijeet.healthtracker.ui

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.avijeet.healthtracker.R
import com.avijeet.healthtracker.data.SettingsState
import java.time.Duration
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
        setContent { HealthTheme { Root() } }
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
private val TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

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

    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    var showDetails by remember { mutableStateOf(false) }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item { HeartRate(liveBpm) }
            item { SyncCard(status, queued) }

            if (!hasFg) {
                item {
                    ActionChip("Grant permissions", R.drawable.ic_shield) {
                        requestFg.launch(HealthPermissions.foreground)
                    }
                }
            } else if (!hasBg) {
                item {
                    ActionChip("Allow background", R.drawable.ic_shield, secondary = "Needed for 24/7 data") {
                        HealthPermissions.background?.let(requestBg::launch)
                    }
                }
            }
            item {
                ActionChip("Upload now", R.drawable.ic_upload, primary = false) { UploadWorker.enqueueNow(context) }
            }
            item {
                ActionChip(
                    if (showDetails) "Hide details" else "Details",
                    R.drawable.ic_info,
                    primary = false,
                ) { showDetails = !showDetails }
            }
            if (showDetails) {
                item { Info("Sensor: ${hrAvailability.lowercase()}") }
                item { Info("Live readings queued: $liveCount") }
                item { Info("Tracking: ${passiveTypes.joinToString().ifEmpty { "none" }}") }
                item { Info(BuildConfig.SERVER_URL.substringAfter("://")) }
                item {
                    ActionChip("Unpair", R.drawable.ic_close, primary = false) {
                        scope.launch { settings.clearToken() }
                    }
                }
            }
        }
    }
}

/** Big live BPM with a heart that beats at the measured rate. */
@Composable
private fun HeartRate(bpm: Double?) {
    val beatMs = bpm?.let { (60_000 / it).toInt().coerceIn(300, 2_000) } ?: 1_000
    val pulse = rememberInfiniteTransition(label = "pulse")
    val scale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (bpm != null) 1.18f else 1f,
        animationSpec = infiniteRepeatable(tween(beatMs / 2), RepeatMode.Reverse),
        label = "scale",
    )
    Row(
        modifier = Modifier.padding(top = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_heart),
            contentDescription = null,
            tint = MaterialTheme.colors.primary,
            modifier = Modifier.size(26.dp).scale(scale),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = bpm?.toInt()?.toString() ?: "--",
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
        Text(
            text = " bpm",
            fontSize = 14.sp,
            color = Muted,
            modifier = Modifier.align(Alignment.Bottom).padding(bottom = 8.dp),
        )
    }
}

/** Upload health at a glance: green = recent, amber = overdue, red = error. */
@Composable
private fun SyncCard(status: SettingsState?, queued: Int) {
    val last = status?.lastUpload
    val error = status?.lastError
    val fresh = last != null && Duration.between(last, Instant.now()) < Duration.ofMinutes(75)
    val (dot, title) = when {
        error != null -> Bad to "Sync problem"
        last == null -> Warn to "Not synced yet"
        fresh -> Good to "Synced"
        else -> Warn to "Sync overdue"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth(0.9f)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colors.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(6.dp))
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        if (last != null) {
            Text(
                "${status.lastUploadCount} samples at ${TIME.format(last)}",
                fontSize = 12.sp,
                color = Muted,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            if (queued == 0) "Nothing waiting" else "$queued waiting to upload",
            fontSize = 12.sp,
            color = Muted,
            textAlign = TextAlign.Center,
        )
        if (error != null) {
            Text(error, fontSize = 11.sp, color = Bad, textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

@Composable
private fun Info(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        textAlign = TextAlign.Center,
        color = Muted,
        modifier = Modifier.padding(horizontal = 12.dp),
    )
}

@Composable
private fun ActionChip(
    label: String,
    @DrawableRes icon: Int,
    primary: Boolean = true,
    secondary: String? = null,
    onClick: () -> Unit,
) {
    Chip(
        onClick = onClick,
        label = { Text(label) },
        secondaryLabel = secondary?.let { { Text(it) } },
        icon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ChipDefaults.IconSize)) },
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}
