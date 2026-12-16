package com.delamain.ops.bridge

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Keeps Del's screen control (Delamain App Automation Bridge) switched on. Android sometimes turns accessibility
 * services off for sideloaded apps. If you've granted Del WRITE_SECURE_SETTINGS once (a single adb command),
 * he switches it back on himself; otherwise the app shows how to do it by hand.
 */
object BridgeKeeper {

    const val ADB_COMMAND = "adb shell pm grant com.delamain.ops android.permission.WRITE_SECURE_SETTINGS"

    fun canSelfHeal(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Re-enables screen control if it's off or stuck. Returns true if it tried. */
    fun heal(context: Context): Boolean {
        if (BridgeStatus.accessibility(context) == BridgeStatus.Level.ON || !canSelfHeal(context)) return false
        return runCatching {
            val cr = context.contentResolver
            val me = "${context.packageName}/${DelamainAccessibilityService::class.java.name}"
            val others = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').filter { it.isNotBlank() && !it.startsWith(context.packageName + "/") }
            // Writing the list without and then with Del makes Android (re)start a stuck service.
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me).joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        }.getOrDefault(false)
    }
}
