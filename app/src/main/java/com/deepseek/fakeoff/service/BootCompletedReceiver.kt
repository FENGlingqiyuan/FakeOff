package com.deepseek.fakeoff.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.deepseek.fakeoff.session.ExitCoordinator
import com.deepseek.fakeoff.session.SessionStore

/**
 * A reboot or app update necessarily ends a black-screen session. Make sure DND, stream
 * volumes, status bar policy and the persisted "active" flag do not survive it.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                val store = SessionStore(context)
                if (store.active || store.audioSnapshot != null) {
                    Log.i(TAG, "Cleaning up fake-off session after ${intent.action}")
                    ExitCoordinator.cleanupWithoutActivity(context, "boot_or_update")
                }
            }
        }
    }

    companion object {
        private const val TAG = "FakeOffBoot"
    }
}
