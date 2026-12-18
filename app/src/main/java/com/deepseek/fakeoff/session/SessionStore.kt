package com.deepseek.fakeoff.session

import android.content.Context

/**
 * Durable state for the single fake-off session. State transitions use commit() because the
 * values decide whether a black screen, DND filter or wake lock must be restored after a
 * process restart.
 */
class SessionStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var active: Boolean
        get() = prefs.getBoolean(KEY_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_ACTIVE, value).commit().let { }

    var exiting: Boolean
        get() = prefs.getBoolean(KEY_EXITING, false)
        set(value) = prefs.edit().putBoolean(KEY_EXITING, value).commit().let { }

    var pluggedAtStart: Boolean
        get() = prefs.getBoolean(KEY_PLUGGED_AT_START, false)
        set(value) = prefs.edit().putBoolean(KEY_PLUGGED_AT_START, value).commit().let { }

    var sawDisconnect: Boolean
        get() = prefs.getBoolean(KEY_SAW_DISCONNECT, false)
        set(value) = prefs.edit().putBoolean(KEY_SAW_DISCONNECT, value).commit().let { }

    var audioSnapshot: String?
        get() = prefs.getString(KEY_AUDIO_SNAPSHOT, null)
        set(value) = prefs.edit().putString(KEY_AUDIO_SNAPSHOT, value).commit().let { }

    fun clearAfterExit() {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, false)
            .putBoolean(KEY_EXITING, false)
            .putBoolean(KEY_PLUGGED_AT_START, false)
            .putBoolean(KEY_SAW_DISCONNECT, false)
            .remove(KEY_AUDIO_SNAPSHOT)
            .commit()
    }

    companion object {
        private const val PREFS_NAME = "fakeoff_session"
        private const val KEY_ACTIVE = "active"
        private const val KEY_EXITING = "exiting"
        private const val KEY_PLUGGED_AT_START = "plugged_at_start"
        private const val KEY_SAW_DISCONNECT = "saw_disconnect"
        private const val KEY_AUDIO_SNAPSHOT = "audio_snapshot"
    }
}
