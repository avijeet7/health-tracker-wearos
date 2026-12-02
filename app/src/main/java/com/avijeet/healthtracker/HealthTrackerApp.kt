package com.avijeet.healthtracker

import android.app.Application
import com.avijeet.healthtracker.sync.UploadWorker

class HealthTrackerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        UploadWorker.schedulePeriodic(this)
    }
}
