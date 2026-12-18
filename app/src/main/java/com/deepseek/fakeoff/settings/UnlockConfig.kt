package com.deepseek.fakeoff.settings

import android.content.Context

/** Language-independent list of the exit gestures enabled by a configuration. */
enum class UnlockPart { VOLUME_UP, VOLUME_DOWN, VOLUME_BOTH, CHARGING, TAPS }

/**
 * Immutable snapshot of the fake-off exit rules chosen by the user.
 *
 * Defaults are intentionally safe: five quick taps on the black screen, or holding both
 * volume keys together. The fast-tap rule makes the feature testable on emulators and
 * devices with broken volume keys.
 */
data class UnlockConfig(
    val volumeUp: Boolean = false,
    val volumeDown: Boolean = false,
    val volumeBoth: Boolean = true,
    val charging: Boolean = false,
    val taps: Boolean = true,
    val tapCount: Int = DEFAULT_TAP_COUNT,
) {
    val hasAnyMethod: Boolean
        get() = volumeUp || volumeDown || volumeBoth || charging || (taps && tapCount >= MIN_TAPS)

    /** Ordered list of enabled gestures; the UI maps each part to localized string resources. */
    fun parts(): List<UnlockPart> = buildList {
        if (volumeUp) add(UnlockPart.VOLUME_UP)
        if (volumeDown) add(UnlockPart.VOLUME_DOWN)
        if (volumeBoth) add(UnlockPart.VOLUME_BOTH)
        if (charging) add(UnlockPart.CHARGING)
        if (taps) add(UnlockPart.TAPS)
    }

    fun sanitized(): UnlockConfig = copy(tapCount = tapCount.coerceIn(MIN_TAPS, MAX_TAPS))

    companion object {
        const val MIN_TAPS = 2
        const val MAX_TAPS = 10
        const val DEFAULT_TAP_COUNT = 5
        const val TAP_GAP_MS = 800L
        const val LONG_PRESS_MS = 1_200L
    }
}

class UnlockSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): UnlockConfig = UnlockConfig(
        volumeUp = prefs.getBoolean(KEY_VOLUME_UP, false),
        volumeDown = prefs.getBoolean(KEY_VOLUME_DOWN, false),
        volumeBoth = prefs.getBoolean(KEY_VOLUME_BOTH, true),
        charging = prefs.getBoolean(KEY_CHARGING, false),
        taps = prefs.getBoolean(KEY_TAPS, true),
        tapCount = prefs.getInt(
            KEY_TAP_COUNT,
            UnlockConfig.DEFAULT_TAP_COUNT,
        ).coerceIn(UnlockConfig.MIN_TAPS, UnlockConfig.MAX_TAPS),
    )

    /**
     * Persists [config]. Returns false without changing anything when it would remove the
     * last available way out of fake-off mode.
     */
    fun save(config: UnlockConfig): Boolean {
        val clean = config.sanitized()
        if (!clean.hasAnyMethod) return false
        prefs.edit()
            .putBoolean(KEY_VOLUME_UP, clean.volumeUp)
            .putBoolean(KEY_VOLUME_DOWN, clean.volumeDown)
            .putBoolean(KEY_VOLUME_BOTH, clean.volumeBoth)
            .putBoolean(KEY_CHARGING, clean.charging)
            .putBoolean(KEY_TAPS, clean.taps)
            .putInt(KEY_TAP_COUNT, clean.tapCount)
            .apply()
        return true
    }

    companion object {
        private const val PREFS_NAME = "fakeoff_unlock_settings"
        private const val KEY_VOLUME_UP = "volume_up"
        private const val KEY_VOLUME_DOWN = "volume_down"
        private const val KEY_VOLUME_BOTH = "volume_both"
        private const val KEY_CHARGING = "charging"
        private const val KEY_TAPS = "taps"
        private const val KEY_TAP_COUNT = "tap_count"
    }
}

/** Counts taps that follow each other with a gap no longer than [maxGapMs]. */
class TapSequenceTracker(private val maxGapMs: Long = UnlockConfig.TAP_GAP_MS) {
    var count: Int = 0
        private set
    private var lastTapAt: Long = 0L

    fun registerTap(nowMs: Long): Int {
        val continued = count > 0 && nowMs >= lastTapAt && nowMs - lastTapAt <= maxGapMs
        count = if (continued) count + 1 else 1
        lastTapAt = nowMs
        return count
    }

    fun reset() {
        count = 0
        lastTapAt = 0L
    }
}

/** Stable reason codes used for logs and intents. The UI maps them to localized strings. */
object ExitReasons {
    const val TAP = "tap"
    const val VOLUME_UP = "volume_up"
    const val VOLUME_DOWN = "volume_down"
    const val VOLUME_BOTH = "volume_both"
    const val CHARGING = "charging"
    const val SERVICE_STOPPED = "service_stopped"
    const val START_FAILED = "start_failed"
    const val UNKNOWN = "unknown"
}
