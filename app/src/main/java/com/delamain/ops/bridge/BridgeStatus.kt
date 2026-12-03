package com.delamain.ops.bridge

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Live view of which phone permissions Del actually has right now. */
object BridgeStatus {

    enum class Level { ON, STUCK, OFF }

    /**
     * ON = running. STUCK = switched on in Settings but Android hasn't started it
     * (usually fixed by switching it off and on again). OFF = switched off.
     */
    fun accessibility(context: Context): Level {
        if (DelamainAccessibilityService.isConnected) return Level.ON
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return if (enabled.contains(context.packageName + "/", ignoreCase = true)) Level.STUCK else Level.OFF
    }

    fun notifications(context: Context): Level {
        if (DelamainNotificationListener.isConnected) return Level.ON
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        return if (enabled) Level.STUCK else Level.OFF
    }

    fun smsAndCalls(context: Context): Level {
        val perms = listOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS, Manifest.permission.CALL_PHONE)
        val granted = perms.count { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        return when (granted) {
            perms.size -> Level.ON
            0 -> Level.OFF
            else -> Level.STUCK
        }
    }
}
