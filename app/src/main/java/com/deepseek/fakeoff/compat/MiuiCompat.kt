package com.deepseek.fakeoff.compat

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale

/**
 * Xiaomi/Redmi/POCO (MIUI/HyperOS) gate `setShowWhenLocked()` behind a vendor-only
 * "Show on lock screen" permission which has no public read/check API. The app can only
 * deep-link the user to the vendor permission editor and ask them to confirm it was enabled.
 */
object MiuiCompat {
    fun isMiuiLike(): Boolean {
        return isMiuiIdentity(
            Build.MANUFACTURER,
            Build.BRAND,
            Build.DISPLAY,
            Build.VERSION.INCREMENTAL,
        )
    }

    fun isMiuiIdentity(
        manufacturer: String?,
        brand: String?,
        display: String?,
        incremental: String?,
    ): Boolean {
        val identity = listOf(manufacturer, brand, display, incremental)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        return listOf("xiaomi", "redmi", "poco", "hyperos", "miui").any { identity.contains(it) }
    }

    /**
     * Ordered deep links: current MIUI/HyperOS permission editor component, its legacy
     * component, then the standard Android app-details page as a safe fallback.
     */
    fun permissionEditorIntents(packageName: String, uid: Int): List<Intent> = listOf(
        miuiPermissionIntent(
            "com.miui.permcenter.permissions.PermissionsEditorActivity",
            packageName,
            uid,
        ),
        miuiPermissionIntent(
            "com.miui.permcenter.permissions.AppPermissionsEditorActivity",
            packageName,
            uid,
        ),
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName"),
        ),
    )

    private fun miuiPermissionIntent(
        activityClass: String,
        packageName: String,
        uid: Int,
    ): Intent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
        setClassName("com.miui.securitycenter", activityClass)
        putExtra("extra_pkgname", packageName)
        putExtra("extra_package_name", packageName)
        putExtra("extra_package_uid", uid)
    }
}
