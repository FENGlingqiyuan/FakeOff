package com.deepseek.fakeoff.shizuku

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.deepseek.fakeoff.R
import com.deepseek.fakeoff.admin.FakeOffAdminReceiver
import rikka.shizuku.Shizuku
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Thin wrapper around Shizuku's shell identity. Shizuku lets the app execute the same
 * commands as `adb shell` without root. Commands are only run after the user has granted
 * this app Shizuku access.
 */
object ShizukuManager {
    private const val TAG = "FakeOffShizuku"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    data class ShellResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val timedOut: Boolean = false,
        val error: String? = null,
    ) {
        val ok: Boolean get() = !timedOut && error == null && exitCode == 0
        val display: String
            get() = listOfNotNull(
                error?.takeIf { it.isNotBlank() },
                stdout.takeIf { it.isNotBlank() },
                stderr.takeIf { it.isNotBlank() },
                if (error == null && stdout.isBlank() && stderr.isBlank()) "exit code $exitCode" else null,
            ).joinToString("\n")
    }

    data class ConvenienceGrantResult(
        val dnd: ShellResult,
        val overlay: ShellResult,
    ) {
        val allOk: Boolean get() = dnd.ok && overlay.ok
    }

    private val newProcessMethod: Method by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    fun isShizukuInstalled(context: Context): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }

    fun isBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        isBinderAlive() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun isReady(): Boolean = isBinderAlive() && hasPermission()

    /**
     * Runs a command as the shell user through Shizuku's remote-process API. The helper is a
     * private implementation detail of the Shizuku client library, hence reflection here.
     */
    fun runCommand(context: Context, command: String, timeoutMs: Long = 10_000L): ShellResult {
        if (!isReady()) {
            return ShellResult(-1, "", "", error = context.getString(R.string.shizuku_err_not_ready))
        }
        val process: Process = try {
            newProcessMethod.invoke(
                null,
                arrayOf("/system/bin/sh", "-c", command),
                null,
                null,
            ) as? Process ?: return ShellResult(
                -1, "", "", error = context.getString(R.string.shizuku_err_process),
            )
        } catch (t: Throwable) {
            Log.e(TAG, "newProcess failed for $command", t)
            return ShellResult(
                -1,
                "",
                "",
                error = context.getString(
                    R.string.shizuku_err_exec,
                    t.javaClass.simpleName,
                    t.message ?: "",
                ),
            )
        }

        val stdout = StringBuffer()
        val stderr = StringBuffer()
        val outReader = Thread {
            try {
                process.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        stdout.append(line).append('\n')
                    }
                }
            } catch (_: Throwable) {
                // Streams are expected to close abruptly if a timeout destroys the process.
            }
        }.apply { isDaemon = true; name = "fakeoff-stdout"; start() }
        val errReader = Thread {
            try {
                process.errorStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        stderr.append(line).append('\n')
                    }
                }
            } catch (_: Throwable) {
                // Same as stdout.
            }
        }.apply { isDaemon = true; name = "fakeoff-stderr"; start() }

        // ShizukuRemoteProcess implements the no-arg waitFor() and its own timed helper, but
        // Process.waitFor(timeout, unit) can return before the remote command has finished.
        // A dedicated waiter thread is portable across Shizuku versions.
        val waiter = Thread {
            try {
                process.waitFor()
            } catch (_: Throwable) {
                // A destroyed process may throw from waitFor; the timeout path handles it.
            }
        }.apply { isDaemon = true; name = "fakeoff-wait"; start() }
        try {
            waiter.join(timeoutMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val finished = !waiter.isAlive
        if (!finished) {
            try { process.destroy() } catch (_: Throwable) {}
        }
        try { outReader.join(400) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        try { errReader.join(400) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        val exit = try {
            if (finished) process.exitValue() else -1
        } catch (_: Throwable) {
            -1
        }
        val result = ShellResult(
            exitCode = exit,
            stdout = stdout.toString().trim(),
            stderr = stderr.toString().trim(),
            timedOut = !finished,
            error = if (!finished) context.getString(R.string.shizuku_err_timeout) else null,
        )
        Log.i(TAG, "cmd=[$command] exit=${result.exitCode} out=${result.stdout.take(240)} err=${result.stderr.take(240)}")
        return result
    }

    /**
     * Uses shell privileges to grant the two special accesses that normally require hunting
     * through settings: DND policy access and "display over other apps".
     */
    fun applyConvenienceGrants(context: Context): ConvenienceGrantResult {
        val pkg = context.packageName
        val dnd = runCommand(context, "cmd notification allow_dnd $pkg")
        val overlay = runCommand(context, "cmd appops set $pkg SYSTEM_ALERT_WINDOW allow")
        return ConvenienceGrantResult(dnd, overlay)
    }

    fun isDeviceOwner(context: Context): Boolean = try {
        context.getSystemService(DevicePolicyManager::class.java)
            .isDeviceOwnerApp(context.packageName)
    } catch (_: Throwable) {
        false
    }

    fun setStatusBarDisabled(context: Context, disabled: Boolean): Boolean = try {
        if (!isDeviceOwner(context)) {
            false
        } else {
            val dpm = context.getSystemService(DevicePolicyManager::class.java)
            val admin = ComponentName(context, FakeOffAdminReceiver::class.java)
            dpm.setStatusBarDisabled(admin, disabled)
        }
    } catch (t: Throwable) {
        Log.w(TAG, "setStatusBarDisabled($disabled) failed", t)
        false
    }

    /**
     * Command variants used to provision device owner. The standalone `dpm` binary calls the
     * binder API directly, so it also works on ROMs (HyperOS/MIUI reports "onCommand block
     * shell") that reject `cmd device_policy`'s shell command handler. The `cmd` variants stay
     * as fallbacks for images where `dpm` is absent (some emulators).
     */
    fun deviceOwnerProvisionCommands(admin: String): List<String> = listOf(
        "dpm set-device-owner $admin",
        "dpm set-device-owner --user 0 $admin",
        "cmd device_policy set-device-owner --user 0 $admin",
        "cmd device_policy set-device-owner $admin",
        "cmd device_policy set-device-owner --device-owner-only $admin",
    )

    /**
     * Shell can appoint this app as device owner only while the device has no accounts and
     * no existing owner. Failure is non-fatal: plain Shizuku mode still keeps working.
     */
    fun provisionDeviceOwner(context: Context): ShellResult {
        if (isDeviceOwner(context)) {
            configureLockTask(context)
            return ShellResult(0, context.getString(R.string.shizuku_result_already_owner), "")
        }
        val admin = ComponentName(context, FakeOffAdminReceiver::class.java).flattenToShortString()
        val attempts = mutableListOf<String>()
        var last: ShellResult? = null
        for (command in deviceOwnerProvisionCommands(admin)) {
            val result = runCommand(context, command, 15_000L)
            last = result
            attempts += "$ $command\n${result.display.take(650)}"
            if (confirmDeviceOwner(context)) {
                configureLockTask(context)
                return ShellResult(0, context.getString(R.string.shizuku_result_owner_set), "")
            }
            val combined = (
                result.stdout + "\n" + result.stderr + "\n" + (result.error ?: "")
            ).lowercase(Locale.ROOT)
            // Different command spellings all run the same eligibility check. If the system
            // already answered "accounts exist / not allowed as owner", stop instead of
            // retrying identical policy checks.
            if (combined.contains("already some accounts") ||
                combined.contains("already several accounts") ||
                combined.contains("not allowed to set the device owner")
            ) {
                break
            }
        }
        val diagnostic = attempts.joinToString("\n\n")
        return ShellResult(
            exitCode = last?.exitCode ?: -1,
            stdout = "",
            stderr = "",
            timedOut = last?.timedOut ?: false,
            error = context.getString(R.string.shizuku_attempts_header, diagnostic),
        )
    }

    /** Binder propagation can lag a few milliseconds after `dpm` prints success. */
    private fun confirmDeviceOwner(context: Context): Boolean {
        for (attempt in 0 until 5) {
            if (isDeviceOwner(context)) return true
            if (attempt < 4) {
                try { Thread.sleep(120L) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return isDeviceOwner(context)
                }
            }
        }
        return false
    }

    /** Must be called while this app is device owner. */
    fun configureLockTask(context: Context): Boolean = try {
        if (!isDeviceOwner(context)) {
            false
        } else {
            val dpm = context.getSystemService(DevicePolicyManager::class.java)
            val admin = ComponentName(context, FakeOffAdminReceiver::class.java)
            dpm.setLockTaskPackages(admin, arrayOf(context.packageName))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // No Home, Overview, notifications, global actions or keyguard escape hats.
                dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
            }
            true
        }
    } catch (t: Throwable) {
        Log.e(TAG, "configureLockTask failed", t)
        false
    }

    /** Irreversibly (for this installation) gives up device ownership after user confirmation. */
    fun removeDeviceOwner(context: Context): Boolean = try {
        if (!isDeviceOwner(context)) {
            true
        } else {
            val dpm = context.getSystemService(DevicePolicyManager::class.java)
            val admin = ComponentName(context, FakeOffAdminReceiver::class.java)
            try { dpm.setStatusBarDisabled(admin, false) } catch (_: Throwable) {}
            @Suppress("DEPRECATION")
            dpm.clearDeviceOwnerApp(context.packageName)
            !isDeviceOwner(context)
        }
    } catch (t: Throwable) {
        Log.e(TAG, "removeDeviceOwner failed", t)
        false
    }
}
