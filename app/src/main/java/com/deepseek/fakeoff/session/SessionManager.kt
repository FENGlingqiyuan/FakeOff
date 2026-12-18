package com.deepseek.fakeoff.session

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.deepseek.fakeoff.service.FakeOffGuardService
import com.deepseek.fakeoff.settings.UnlockSettings

object SessionManager {
    private const val TAG = "FakeOffSession"
    private val lock = Any()

    /**
     * Starts a user-initiated session. Returns false only when no exit gesture is configured
     * or Android refuses to start the foreground service.
     */
    fun start(context: Context): Boolean {
        val app = context.applicationContext
        val store = SessionStore(app)
        synchronized(lock) {
            if (store.active && !store.exiting) {
                FakeOffGuardService.requestReassert(app)
                return true
            }
            val config = UnlockSettings(app).load()
            if (!config.hasAnyMethod) return false

            store.active = true
            store.exiting = false
            store.sawDisconnect = false
            store.pluggedAtStart = isPlugged(app)
            val intent = Intent(app, FakeOffGuardService::class.java)
                .setAction(FakeOffGuardService.ACTION_START)
            return try {
                ContextCompat.startForegroundService(app, intent)
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Could not start guard service", t)
                store.clearAfterExit()
                false
            }
        }
    }

    /** True when external power is currently connected, including wireless charging. */
    fun isPlugged(context: Context): Boolean {
        return try {
            val bm = context.getSystemService(BatteryManager::class.java)
            if (bm.isCharging) {
                true
            } else {
                val sticky = context.registerReceiver(
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                )
                (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            }
        } catch (_: Throwable) {
            false
        }
    }
}
