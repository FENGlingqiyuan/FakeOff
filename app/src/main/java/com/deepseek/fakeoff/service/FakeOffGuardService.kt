package com.deepseek.fakeoff.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.deepseek.fakeoff.FakeOffActivity
import com.deepseek.fakeoff.MainActivity
import com.deepseek.fakeoff.R
import com.deepseek.fakeoff.audio.AudioSilencer
import com.deepseek.fakeoff.session.ExitCoordinator
import com.deepseek.fakeoff.session.SessionManager
import com.deepseek.fakeoff.session.SessionRuntime
import com.deepseek.fakeoff.session.SessionStore
import com.deepseek.fakeoff.settings.ExitReasons
import com.deepseek.fakeoff.settings.UnlockSettings
import com.deepseek.fakeoff.shizuku.ShizukuManager

/**
 * Keeps a user-initiated fake-off session alive while the black Activity is on top. It owns
 * the temporary DND/audio state, charging detection, screen-on recovery and (when available)
 * the Shizuku/Device-Owner guard that pulls the black Activity back to the foreground.
 */
class FakeOffGuardService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: SessionStore
    private var receiver: BroadcastReceiver? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundStarted = false
    private var receiverRegistered = false

    private val reassertRunnable = Runnable { reassertFakeOffForeground() }

    override fun onCreate() {
        super.onCreate()
        store = SessionStore(this)
        SessionRuntime.guardServiceRunning = true
        createNotificationChannel(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!store.active) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                beginSession()
            }
            ACTION_REASSERT -> {
                if (!store.active || store.exiting) {
                    if (!store.active) stopSelf()
                    return START_NOT_STICKY
                }
                if (!foregroundStarted) startGuardForeground()
                scheduleReassert(120L)
            }
            ACTION_EXIT -> {
                ExitCoordinator.exit(this, intent.getStringExtra(EXTRA_REASON) ?: ExitReasons.UNKNOWN)
            }
            null -> {
                // START_STICKY restarted us after the process was reclaimed.
                if (store.active && !store.exiting) {
                    beginSession()
                } else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    private fun beginSession() {
        if (!store.active || store.exiting) {
            stopSelf()
            return
        }
        startGuardForeground()
        acquireWakeLock()
        registerGuardReceiver()
        val mutedStreams = AudioSilencer.mute(this)
        Log.i(TAG, "Session active; mutedStreams=$mutedStreams; dnd=${isDndGranted()}")
        if (ShizukuManager.isDeviceOwner(this)) {
            ShizukuManager.configureLockTask(this)
            ShizukuManager.setStatusBarDisabled(this, true)
        }
        launchFakeOffActivity()
    }

    private fun isDndGranted(): Boolean = try {
        getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
    } catch (_: Throwable) {
        false
    }

    private fun startGuardForeground() {
        if (foregroundStarted) return
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foregroundStarted = true
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.guard_notification_title))
            .setContentText(getString(R.string.guard_notification_text))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FakeOff:guard").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not acquire wake lock", t)
        }
    }

    private fun registerGuardReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val newReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!store.active || store.exiting) return
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        scheduleReassert(100L)
                    }
                    Intent.ACTION_POWER_DISCONNECTED -> {
                        store.sawDisconnect = true
                        Log.i(TAG, "Power disconnected during session")
                    }
                    Intent.ACTION_POWER_CONNECTED -> {
                        val config = UnlockSettings(this@FakeOffGuardService).load()
                        Log.i(
                            TAG,
                            "Power connected; chargingUnlock=${config.charging}; " +
                                "pluggedAtStart=${store.pluggedAtStart}; sawDisconnect=${store.sawDisconnect}",
                        )
                        if (config.charging && (!store.pluggedAtStart || store.sawDisconnect)) {
                            ExitCoordinator.exit(this@FakeOffGuardService, ExitReasons.CHARGING)
                        }
                    }
                }
            }
        }
        ContextCompat.registerReceiver(this, newReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiver = newReceiver
        receiverRegistered = true
    }

    private fun scheduleReassert(delayMs: Long) {
        handler.removeCallbacks(reassertRunnable)
        handler.postDelayed(reassertRunnable, delayMs)
    }

    private fun launchFakeOffActivity() {
        val intent = Intent(this, FakeOffActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NO_ANIMATION,
        )
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "Could not launch FakeOffActivity", t)
        }
    }

    private fun reassertFakeOffForeground() {
        if (!store.active || store.exiting) return
        if (SessionRuntime.fakeOffActivityResumed) {
            Log.d(TAG, "Reassert skipped; black Activity is already resumed")
            return
        }
        val powerManager = getSystemService(PowerManager::class.java)
        if (powerManager != null && !powerManager.isInteractive) {
            // While the display is asleep there is nothing to pull forward. The screen-on
            // receiver will schedule another attempt once the display is interactive again.
            Log.d(TAG, "Reassert skipped; display is not interactive")
            return
        }
        // A lock-task owner already makes Home/Overview unavailable. Other configurations
        // need help returning after Home, Overview or a lock-screen transition.
        val canOverlay = try { Settings.canDrawOverlays(this) } catch (_: Throwable) { false }
        Log.i(TAG, "Reassert requested; overlay=$canOverlay shizuku=${ShizukuManager.isReady()} deviceOwner=${ShizukuManager.isDeviceOwner(this)}")
        if (canOverlay) launchFakeOffActivity()
        if (ShizukuManager.isReady()) {
            val component = FakeOffActivity::class.java.name
            val command = "am start -n $packageName/$component " +
                "--activity-single-top --activity-reorder-to-front " +
                "--activity-clear-top --activity-no-animation"
            Thread({
                if (store.active && !store.exiting) {
                    val result = ShizukuManager.runCommand(applicationContext, command, 5_000L)
                    Log.i(TAG, "Shizuku reassert ok=${result.ok} output=${result.display.take(200)}")
                }
            }, "fakeoff-reassert").apply { isDaemon = true }.start()
        }
        if (!canOverlay && !ShizukuManager.isReady() && !ShizukuManager.isDeviceOwner(this)) {
            Log.w(TAG, "No overlay/Shizuku/device-owner guard: cannot pull black screen back")
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) {
            try { unregisterReceiver(receiver) } catch (_: Throwable) {}
            receiverRegistered = false
            receiver = null
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {}
        wakeLock = null
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        SessionRuntime.guardServiceRunning = false
        super.onDestroy()
        if (store.active && !store.exiting) {
            Log.w(TAG, "Guard service destroyed mid-session; restoring")
            ExitCoordinator.exit(applicationContext, ExitReasons.SERVICE_STOPPED)
        }
    }

    companion object {
        private const val TAG = "FakeOffGuard"
        const val ACTION_START = "com.deepseek.fakeoff.action.START"
        const val ACTION_REASSERT = "com.deepseek.fakeoff.action.REASSERT"
        const val ACTION_EXIT = "com.deepseek.fakeoff.action.EXIT"
        const val EXTRA_REASON = "reason"
        const val CHANNEL_ID = "fakeoff_guard"
        private const val NOTIFICATION_ID = 7301

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.guard_channel_name),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = context.getString(R.string.guard_channel_desc)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            nm.createNotificationChannel(channel)
        }

        /** Asks the running service to bring the black Activity back after Home/Overview. */
        fun requestReassert(context: Context) {
            if (!SessionStore(context).active) return
            try {
                context.startService(
                    Intent(context, FakeOffGuardService::class.java)
                        .setAction(ACTION_REASSERT),
                )
            } catch (t: Throwable) {
                Log.w(TAG, "requestReassert failed", t)
            }
        }

        /** Stops this service without triggering its mid-session recovery path. */
        fun stopForExit(context: Context, reason: String) {
            try {
                context.stopService(
                    Intent(context, FakeOffGuardService::class.java)
                        .setAction(ACTION_EXIT)
                        .putExtra(EXTRA_REASON, reason),
                )
            } catch (t: Throwable) {
                Log.w(TAG, "stopForExit failed", t)
            }
        }
    }
}
