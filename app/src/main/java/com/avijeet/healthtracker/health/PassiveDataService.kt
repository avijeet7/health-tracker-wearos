package com.avijeet.healthtracker.health

import android.util.Log
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.UserActivityInfo
import com.avijeet.healthtracker.data.SampleDto
import com.avijeet.healthtracker.data.SampleQueue
import com.avijeet.healthtracker.data.Settings
import com.avijeet.healthtracker.sync.UploadWorker
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant

/** Health Services delivers batched passive data here, even when the app is closed. */
class PassiveDataService : PassiveListenerService() {

    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val samples = dataPoints.toSamples()
        Log.i(TAG, "Passive data: ${samples.size} samples ${samples.groupingBy { it.type }.eachCount()}")
        queue(samples)
    }

    override fun onUserActivityInfoReceived(info: UserActivityInfo) {
        Log.i(TAG, "User activity: $info")
        queue(listOf(info.toSample()))
    }

    override fun onPermissionLost() {
        Log.w(TAG, "Health permission lost; passive monitoring stopped")
    }

    /**
     * Appending to a local file is quick. To save battery, an upload (radio wake-up) is only
     * requested when the last one is old or the queue is large; otherwise the 30-min periodic job
     * picks the samples up.
     */
    private fun queue(samples: List<SampleDto>) {
        if (samples.isEmpty()) return
        runBlocking {
            val queue = SampleQueue.get(this@PassiveDataService)
            queue.append(samples)
            val state = Settings(this@PassiveDataService).current()
            if (state.token.isEmpty()) return@runBlocking // not paired; nothing to upload to
            val stale = state.lastUpload?.let { Duration.between(it, Instant.now()) > UPLOAD_EVERY } ?: true
            if (stale || queue.size.value > UPLOAD_AT_QUEUE_SIZE) {
                UploadWorker.enqueueNow(this@PassiveDataService)
            }
        }
    }

    private companion object {
        const val TAG = "PassiveDataService"
        val UPLOAD_EVERY: Duration = Duration.ofMinutes(30)
        const val UPLOAD_AT_QUEUE_SIZE = 1000
    }
}
