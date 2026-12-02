package com.avijeet.healthtracker.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Passive registrations are cleared on reboot, so register again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                PassiveRegistration.register(context.applicationContext)
            } catch (e: Exception) {
                Log.e("BootReceiver", "Re-registration failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
