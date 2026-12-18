package com.deepseek.fakeoff.session

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.deepseek.fakeoff.FakeOffActivity
import com.deepseek.fakeoff.MainActivity
import com.deepseek.fakeoff.audio.AudioSilencer
import com.deepseek.fakeoff.service.FakeOffGuardService
import com.deepseek.fakeoff.shizuku.ShizukuManager

/**
 * The single exit path. Works from a screen gesture, a charging broadcast, or an
 * unexpectedly destroyed guard service, and always restores system state.
 */
object ExitCoordinator {
    private const val TAG = "FakeOffExit"
    const val EXTRA_UNLOCK_REASON = "extra_unlock_reason"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    fun exit(context: Context, reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { exit(context, reason) }
            return
        }
        val app = context.applicationContext
        val store = SessionStore(app)
        synchronized(lock) {
            if (!store.active || store.exiting) return
            store.exiting = true
        }
        Log.i(TAG, "Unlocking fake-off: reason=$reason")

        // First leave lock task and remove the black activity so the normal UI can be shown.
        FakeOffActivity.finishCurrent()
        FakeOffGuardService.stopForExit(app, reason)
        // Restore DND, ringer mode and stream levels before anything can make a sound.
        AudioSilencer.restore(app)
        if (ShizukuManager.isDeviceOwner(app)) {
            ShizukuManager.setStatusBarDisabled(app, false)
        }
        store.clearAfterExit()
        SessionRuntime.fakeOffActivityResumed = false

        val intent = Intent(app, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            putExtra(EXTRA_UNLOCK_REASON, reason)
        }
        try {
            app.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not bring dashboard to front; normal launcher will show", t)
        }
    }

    /** Called from a restarted process / boot receiver when no live Activity can do it. */
    fun cleanupWithoutActivity(context: Context, reason: String) {
        val app = context.applicationContext
        val store = SessionStore(app)
        synchronized(lock) {
            if (!store.active && store.audioSnapshot == null) return
            store.exiting = true
        }
        Log.i(TAG, "Cleaning up interrupted session: reason=$reason")
        FakeOffActivity.finishCurrent()
        AudioSilencer.restore(app)
        if (ShizukuManager.isDeviceOwner(app)) {
            ShizukuManager.setStatusBarDisabled(app, false)
        }
        store.clearAfterExit()
        SessionRuntime.fakeOffActivityResumed = false
    }
}
