package com.avijeet.healthtracker.sync

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.avijeet.healthtracker.BuildConfig
import com.avijeet.healthtracker.data.ApiClient
import com.avijeet.healthtracker.data.SampleQueue
import com.avijeet.healthtracker.data.Settings
import com.avijeet.healthtracker.data.UnauthorizedException
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Drains the on-watch queue to the backend. Samples are removed only after the server accepts them. */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val queue = SampleQueue.get(applicationContext)
        val settings = Settings(applicationContext)
        val api = ApiClient()
        val token = settings.token()
        if (token.isEmpty()) {
            // Not paired yet: keep everything queued until the watch is paired.
            Log.i(TAG, "Not paired; ${queue.size.value} samples stay queued")
            return Result.success()
        }
        val deviceId = settings.deviceId()
        var sent = 0
        return try {
            while (true) {
                val batch = queue.peek(ApiClient.BATCH_SIZE)
                if (batch.isEmpty()) break
                api.upload(BuildConfig.SERVER_URL, token, deviceId, batch)
                queue.remove(batch.size)
                sent += batch.size
            }
            if (sent > 0) settings.recordSuccess(Instant.now(), sent)
            Log.i(TAG, "Uploaded $sent samples to ${BuildConfig.SERVER_URL}")
            Result.success()
        } catch (e: UnauthorizedException) {
            // Token revoked or unknown: unpair so the pairing screen shows again. The queue is kept.
            if (sent > 0) settings.recordSuccess(Instant.now(), sent)
            settings.clearToken()
            settings.recordError("Server rejected token (401); pair again")
            Log.w(TAG, "Upload got 401; cleared token", e)
            Result.failure()
        } catch (e: Exception) {
            if (sent > 0) settings.recordSuccess(Instant.now(), sent)
            settings.recordError("${e::class.simpleName}: ${e.message}")
            Log.w(TAG, "Upload failed after $sent samples", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "UploadWorker"
        private const val PERIODIC = "upload-periodic"
        private const val NOW = "upload-now"
        private const val PERIOD_MINUTES = 30L

        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Backup schedule in case an immediate upload was missed. */
        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<UploadWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(network).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        /** Upload as soon as the network allows. Repeated calls coalesce into one pending run. */
        fun enqueueNow(context: Context) {
            val req = OneTimeWorkRequestBuilder<UploadWorker>().setConstraints(network).build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, req)
        }
    }
}
