package com.deepseek.fakeoff

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.deepseek.fakeoff.service.FakeOffGuardService
import com.deepseek.fakeoff.session.ExitCoordinator
import com.deepseek.fakeoff.session.SessionRuntime
import com.deepseek.fakeoff.session.SessionStore
import com.deepseek.fakeoff.settings.ExitReasons
import com.deepseek.fakeoff.settings.TapSequenceTracker
import com.deepseek.fakeoff.settings.UnlockConfig
import com.deepseek.fakeoff.settings.UnlockSettings
import com.deepseek.fakeoff.shizuku.ShizukuManager
import java.lang.ref.WeakReference

/**
 * Pure-black fake-off surface. It is deliberately visually inert: no text, no ripple, no
 * animations and no haptic feedback. Only the configured exit gesture leaves this screen.
 */
class FakeOffActivity : AppCompatActivity() {
    private lateinit var config: UnlockConfig
    private val handler = Handler(Looper.getMainLooper())
    private val tapTracker = TapSequenceTracker()
    private var upDownAt = 0L
    private var downDownAt = 0L
    private var volumeTickerPosted = false

    private val volumeTicker = object : Runnable {
        override fun run() {
            volumeTickerPosted = false
            if (!sessionIsProtected()) {
                upDownAt = 0L
                downDownAt = 0L
                return
            }
            val now = SystemClock.uptimeMillis()
            val upPressed = upDownAt > 0L
            val downPressed = downDownAt > 0L
            val upHeld = upPressed && now - upDownAt >= UnlockConfig.LONG_PRESS_MS
            val downHeld = downPressed && now - downDownAt >= UnlockConfig.LONG_PRESS_MS
            when {
                // While both keys are held, wait for BOTH to reach the threshold before
                // considering a single-key exit. Otherwise the key pressed a few milliseconds
                // earlier would always win and the two-key gesture could never fire.
                config.volumeBoth && upPressed && downPressed -> {
                    if (upHeld && downHeld) {
                        exitWith(ExitReasons.VOLUME_BOTH)
                    } else {
                        volumeTickerPosted = true
                        handler.postDelayed(this, 40L)
                    }
                }
                config.volumeUp && upPressed && upHeld ->
                    exitWith(ExitReasons.VOLUME_UP)
                config.volumeDown && downPressed && downHeld ->
                    exitWith(ExitReasons.VOLUME_DOWN)
                else -> if (upPressed || downPressed) {
                    volumeTickerPosted = true
                    handler.postDelayed(this, 40L)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SessionStore(this)
        if (!store.active) {
            finish()
            return
        }
        currentActivity = WeakReference(this)
        config = UnlockSettings(this).load()
        if (!config.hasAnyMethod) {
            // Defensive fallback: never create a session the user cannot escape. The settings
            // UI already refuses to save an empty rule set.
            config = config.copy(taps = true, tapCount = UnlockConfig.DEFAULT_TAP_COUNT)
        }

        configureBlackWindow()
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val captureView = BlackTouchView(this) { onBlackScreenTap() }
        root.addView(
            captureView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
        captureView.requestFocus()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back is silently swallowed while fake-off is active.
            }
        })
        applyHiddenSystemBars()
    }

    private fun configureBlackWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SECURE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        )
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        val attrs = window.attributes
        attrs.screenBrightness = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.attributes = attrs
    }

    private fun applyHiddenSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun enterDeviceOwnerLockTaskIfPossible() {
        if (!ShizukuManager.isDeviceOwner(this)) return
        ShizukuManager.configureLockTask(this)
        try {
            val am = getSystemService(ActivityManager::class.java)
            if (am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                startLockTask()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startLockTask failed", t)
        }
    }

    private fun leaveLockTaskIfNeeded() {
        try {
            val am = getSystemService(ActivityManager::class.java)
            if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                stopLockTask()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "stopLockTask failed", t)
        }
    }

    override fun onResume() {
        super.onResume()
        val store = SessionStore(this)
        if (!store.active) {
            finish()
            return
        }
        SessionRuntime.fakeOffActivityResumed = true
        applyHiddenSystemBars()
        enterDeviceOwnerLockTaskIfPossible()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyHiddenSystemBars()
        enterDeviceOwnerLockTaskIfPossible()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyHiddenSystemBars()
            enterDeviceOwnerLockTaskIfPossible()
        }
    }

    override fun onPause() {
        super.onPause()
        SessionRuntime.fakeOffActivityResumed = false
        resetVolumeGesture()
        tapTracker.reset()
    }

    override fun onStop() {
        super.onStop()
        val store = SessionStore(this)
        if (store.active && !store.exiting && !isFinishing) {
            // Home / Overview / screen-off can pause us. The service brings the black task
            // back (overlay permission, Shizuku, or lock task); without any of those Android
            // may not allow a background activity start.
            FakeOffGuardService.requestReassert(applicationContext)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        volumeTickerPosted = false
        leaveLockTaskIfNeeded()
        if (currentActivity?.get() === this) currentActivity = null
        SessionRuntime.fakeOffActivityResumed = false
        super.onDestroy()
    }

    private fun sessionIsProtected(): Boolean {
        val store = SessionStore(this)
        return store.active && !store.exiting
    }

    private fun onBlackScreenTap() {
        if (!sessionIsProtected() || !config.taps) return
        val count = tapTracker.registerTap(SystemClock.uptimeMillis())
        if (count >= config.tapCount) {
            exitWith(ExitReasons.TAP)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (SessionStore(this).active) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> handleVolumeKey(event, isUp = true)
                KeyEvent.KEYCODE_VOLUME_DOWN -> handleVolumeKey(event, isUp = false)
            }
            // Swallow every hardware key so volume UI, media transport keys, back, etc. cannot
            // make noise or visibly react while the blackout is active. Power is handled by
            // the system and never reaches this method.
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleVolumeKey(event: KeyEvent, isUp: Boolean) {
        if (event.action == KeyEvent.ACTION_UP || event.repeatCount == 0) {
            Log.d(TAG, "Volume ${if (isUp) "UP" else "DOWN"} action=${event.action} at=${event.eventTime}")
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (isUp) {
                    if (upDownAt == 0L) upDownAt = event.eventTime
                } else {
                    if (downDownAt == 0L) downDownAt = event.eventTime
                }
                if (!volumeTickerPosted && sessionIsProtected()) {
                    volumeTickerPosted = true
                    handler.postDelayed(volumeTicker, 40L)
                }
            }
            KeyEvent.ACTION_UP -> {
                if (isUp) upDownAt = 0L else downDownAt = 0L
            }
        }
    }

    private fun resetVolumeGesture() {
        handler.removeCallbacks(volumeTicker)
        volumeTickerPosted = false
        upDownAt = 0L
        downDownAt = 0L
    }

    private fun exitWith(reason: String) {
        if (!sessionIsProtected()) return
        resetVolumeGesture()
        tapTracker.reset()
        ExitCoordinator.exit(applicationContext, reason)
    }

    private fun finishGracefully() {
        if (isFinishing || isDestroyed) return
        leaveLockTaskIfNeeded()
        finishAndRemoveTask()
    }

    /**
     * A black View that consumes every pointer event without feedback. A DOWN on the primary
     * pointer counts as one tap; no visual or haptic state changes.
     */
    private class BlackTouchView(
        context: Context,
        private val onTap: () -> Unit,
    ) : View(context) {
        init {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            isHapticFeedbackEnabled = false
            setWillNotDraw(false)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onTap()
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    companion object {
        private const val TAG = "FakeOffActivity"
        @Volatile
        private var currentActivity: WeakReference<FakeOffActivity>? = null

        /**
         * Invoked by ExitCoordinator before the dashboard is brought forward. Must run on the
         * main thread. Stops the device-owner lock task before the Activity disappears.
         */
        fun finishCurrent() {
            currentActivity?.get()?.finishGracefully()
        }
    }
}
