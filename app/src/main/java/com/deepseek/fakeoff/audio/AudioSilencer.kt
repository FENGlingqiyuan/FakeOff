package com.deepseek.fakeoff.audio

import android.content.Context
import android.media.AudioManager
import android.app.NotificationManager
import android.util.Log
import com.deepseek.fakeoff.session.SessionStore
import com.deepseek.fakeoff.shizuku.ShizukuManager
import org.json.JSONObject

/**
 * Temporarily mutes every stream the app is allowed to touch and, when the user granted
 * notification-policy access, switches the device to total silence. A JSON snapshot is
 * persisted before anything changes; restore() puts DND, ringer mode and stream volumes back.
 */
object AudioSilencer {
    private const val TAG = "FakeOffAudio"

    // Ordered roughly from the loudest / most intrusive streams to notification sounds.
    private val streams = intArrayOf(
        AudioManager.STREAM_MUSIC,
        AudioManager.STREAM_RING,
        AudioManager.STREAM_ALARM,
        AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_SYSTEM,
        AudioManager.STREAM_VOICE_CALL,
        AudioManager.STREAM_DTMF,
    )

    /** Applies the mute and returns how many streams were verified at zero. */
    @Synchronized
    fun mute(context: Context): Int {
        val app = context.applicationContext
        val store = SessionStore(app)
        val am = app.getSystemService(AudioManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        val previous = store.audioSnapshot
        if (previous == null) {
            val policyAccess = try {
                nm.isNotificationPolicyAccessGranted
            } catch (t: Throwable) {
                false
            }
            val snapshot = JSONObject()
            snapshot.put("dndGranted", policyAccess)

            // Read every level *before* changing any of them: some streams share a volume
            // group, so reading lazily after the first mute would capture zeros.
            val originalVolumes = JSONObject()
            for (stream in streams) {
                try {
                    originalVolumes.put(stream.toString(), am.getStreamVolume(stream))
                } catch (t: Throwable) {
                    Log.w(TAG, "Cannot read stream $stream", t)
                }
            }
            snapshot.put("volumes", originalVolumes)
            if (policyAccess) {
                try {
                    snapshot.put("filter", nm.currentInterruptionFilter)
                    snapshot.put("ringer", am.ringerMode)
                } catch (t: Throwable) {
                    Log.w(TAG, "Cannot read DND/ringer snapshot", t)
                }
            }
            // Persist the recovery data before mutating system state.
            store.audioSnapshot = snapshot.toString()
        }

        val snapshot = JSONObject(store.audioSnapshot ?: return 0)
        val policyAccess = snapshot.optBoolean("dndGranted", false)
        if (policyAccess) {
            try {
                @Suppress("DEPRECATION")
                am.ringerMode = AudioManager.RINGER_MODE_SILENT
            } catch (t: Throwable) {
                Log.w(TAG, "Could not set silent ringer", t)
            }
        }
        var muted = 0
        for (stream in streams) {
            try {
                am.setStreamVolume(stream, 0, 0)
                if (am.getStreamVolume(stream) == 0) muted++
            } catch (t: Throwable) {
                Log.w(TAG, "Could not mute stream $stream", t)
            }
        }
        // DND must be applied AFTER changing stream volumes. On Android 12, setting the
        // alarm/music levels while DND is active makes AudioService re-evaluate the ringer
        // policy and turn DND back off, which would let ringtones and alarms ring again.
        if (policyAccess) {
            try {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not enable total silence", t)
            }
            val filter = try { nm.currentInterruptionFilter } catch (_: Throwable) { -999 }
            if (filter != NotificationManager.INTERRUPTION_FILTER_NONE) {
                // Some ROMs accept notification-policy access but still ignore the direct
                // call. If Shizuku is connected, use the same command as `adb shell` instead.
                Log.w(TAG, "DND API readback was $filter; trying Shizuku fallback")
                if (ShizukuManager.isReady()) {
                    val result = ShizukuManager.runCommand(app, "cmd notification set_dnd none", 5_000L)
                    if (result.ok) {
                        snapshot.put("usedShizukuDnd", true)
                        store.audioSnapshot = snapshot.toString()
                    }
                    Log.i(TAG, "Shizuku DND fallback ok=${result.ok} output=${result.display.take(200)}")
                }
            } else {
                Log.i(TAG, "DND total silence confirmed after volume changes")
            }
        }
        Log.i(TAG, "Audio muted: dnd=$policyAccess, zeroStreams=$muted/${streams.size}")
        return muted
    }

    /** Restores exactly the snapshot captured at session start, if one exists. */
    @Synchronized
    fun restore(context: Context) {
        val app = context.applicationContext
        val store = SessionStore(app)
        val raw = store.audioSnapshot ?: return
        try {
            val snapshot = JSONObject(raw)
            val am = app.getSystemService(AudioManager::class.java)
            val nm = app.getSystemService(NotificationManager::class.java)
            val policyAccess = snapshot.optBoolean("dndGranted", false)

            // Put stream levels back while DND is still total-silence and the ringer is
            // silent, so restoring a ringtone never produces a burst of sound.
            snapshot.optJSONObject("volumes")?.let { volumes ->
                for (key in volumes.keys()) {
                    val stream = key.toIntOrNull() ?: continue
                    try {
                        am.setStreamVolume(stream, volumes.optInt(key), 0)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Could not restore stream $stream", t)
                    }
                }
            }
            if (policyAccess) {
                if (snapshot.has("ringer")) {
                    try {
                        @Suppress("DEPRECATION")
                        am.ringerMode = snapshot.optInt("ringer", AudioManager.RINGER_MODE_NORMAL)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Could not restore ringer mode", t)
                    }
                }
                if (snapshot.has("filter")) {
                    try {
                        nm.setInterruptionFilter(
                            snapshot.optInt("filter", NotificationManager.INTERRUPTION_FILTER_ALL),
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "Could not restore DND filter", t)
                    }
                    val wanted = snapshot.optInt("filter", NotificationManager.INTERRUPTION_FILTER_ALL)
                    val actual = try { nm.currentInterruptionFilter } catch (_: Throwable) { -999 }
                    if (snapshot.optBoolean("usedShizukuDnd", false) && actual != wanted &&
                        ShizukuManager.isReady()
                    ) {
                        val mode = when (wanted) {
                            NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
                            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
                            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
                            else -> "all"
                        }
                        val result = ShizukuManager.runCommand(app, "cmd notification set_dnd $mode", 5_000L)
                        Log.i(TAG, "Shizuku DND restore mode=$mode ok=${result.ok} output=${result.display.take(200)}")
                    }
                }
            }
            Log.i(TAG, "Audio snapshot restored")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to restore audio snapshot", t)
        } finally {
            store.audioSnapshot = null
        }
    }

    /** Used when a restarted process already owns a snapshot from an active session. */
    @Synchronized
    fun restoreOrphansIfInactive(context: Context) {
        val store = SessionStore(context.applicationContext)
        if (!store.active && store.audioSnapshot != null) {
            Log.w(TAG, "Found an audio snapshot without an active session; restoring")
            restore(context)
        }
    }
}
