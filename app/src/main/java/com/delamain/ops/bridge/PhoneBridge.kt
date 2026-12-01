package com.delamain.ops.bridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhoneBridge(private val context: Context) {

    private val timeFormat = SimpleDateFormat("MMM d h:mm a", Locale.US)

    fun buildLiveDeviceSnapshot(): String {
        val parts = mutableListOf<String>()
        val sms = readRecentSms(limit = 5)
        if (sms.isNotBlank()) {
            parts.add("Recent SMS:\n$sms")
        }
        val calls = readRecentCalls(limit = 5)
        if (calls.isNotBlank()) {
            parts.add("Recent Calls:\n$calls")
        }
        return parts.joinToString("\n\n")
    }

    fun readRecentSms(limit: Int = 8): String {
        if (!hasPermission(Manifest.permission.READ_SMS)) return ""
        val lines = mutableListOf<String>()
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                var count = 0
                while (cursor.moveToNext() && count < limit) {
                    val address = cursor.getString(0).orEmpty()
                    val body = cursor.getString(1).orEmpty().take(160)
                    val date = timeFormat.format(Date(cursor.getLong(2)))
                    val dir = if (cursor.getInt(3) == Telephony.Sms.MESSAGE_TYPE_SENT) "OUT" else "IN"
                    lines.add("[$dir $date] $address: $body")
                    count++
                }
            }
        }
        return lines.joinToString("\n")
    }

    fun readRecentCalls(limit: Int = 8): String {
        if (!hasPermission(Manifest.permission.READ_CALL_LOG)) return ""
        val lines = mutableListOf<String>()
        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE),
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                var count = 0
                while (cursor.moveToNext() && count < limit) {
                    val name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "Unknown"
                    val number = cursor.getString(1).orEmpty()
                    val kind = when (cursor.getInt(2)) {
                        CallLog.Calls.MISSED_TYPE -> "MISSED"
                        CallLog.Calls.INCOMING_TYPE -> "INCOMING"
                        CallLog.Calls.OUTGOING_TYPE -> "OUTGOING"
                        else -> "CALL"
                    }
                    val date = timeFormat.format(Date(cursor.getLong(3)))
                    lines.add("[$kind $date] $name ($number)")
                    count++
                }
            }
        }
        return lines.joinToString("\n")
    }

    fun lookupContactPhone(nameQuery: String): String? {
        if (!hasPermission(Manifest.permission.READ_CONTACTS) || nameQuery.isBlank()) return null
        return runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$nameQuery%"),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(1) else null
            }
        }.getOrNull()
    }

    fun sendSms(target: String, message: String): Result<String> {
        if (!hasPermission(Manifest.permission.SEND_SMS)) {
            return Result.failure(IllegalStateException("SEND_SMS permission not granted."))
        }
        val phoneNumber = if (target.any { it.isDigit() }) {
            target
        } else {
            lookupContactPhone(target) ?: return Result.failure(
                IllegalArgumentException("No phone number found for '$target'.")
            )
        }
        return runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(message)
            smsManager.sendMultipartTextMessage(phoneNumber, null, parts, null, null)
            "SMS dispatched to $phoneNumber"
        }
    }

    fun placeCall(target: String): Result<String> {
        val phoneNumber = if (target.any { it.isDigit() }) {
            target
        } else {
            lookupContactPhone(target) ?: return Result.failure(
                IllegalArgumentException("No phone number found for '$target'.")
            )
        }
        val action = if (hasPermission(Manifest.permission.CALL_PHONE)) {
            Intent.ACTION_CALL
        } else {
            Intent.ACTION_DIAL
        }
        return runCatching {
            val intent = Intent(action, Uri.parse("tel:${Uri.encode(phoneNumber)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (action == Intent.ACTION_CALL) "Calling $phoneNumber" else "Opened dialer for $phoneNumber"
        }
    }

    fun findInstalledPackage(appQuery: String): String? {
        val trimmed = appQuery.trim()
        if (trimmed.isBlank()) return null

        val knownPackages = mapOf(
            "grok" to "ai.x.grok",
            "x" to "com.twitter.android",
            "claude" to "com.anthropic.claude",
            "chatgpt" to "com.openai.chatgpt",
            "deepseek" to "com.deepseek.chat",
            "messages" to "com.google.android.apps.messaging",
            "samsung messages" to "com.samsung.android.messaging",
            "phone" to "com.samsung.android.dialer"
        )
        val lower = trimmed.lowercase()
        val mapped = knownPackages[lower]
        if (mapped != null && context.packageManager.getLaunchIntentForPackage(mapped) != null) {
            return mapped
        }

        // Direct package check
        if (trimmed.contains(".") && context.packageManager.getLaunchIntentForPackage(trimmed) != null) {
            return trimmed
        }

        // Match by installed app display label
        return runCatching {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            apps.firstOrNull { appInfo ->
                val label = pm.getApplicationLabel(appInfo)?.toString()?.lowercase().orEmpty()
                label == lower || label.contains(lower) || appInfo.packageName.lowercase() == lower
            }?.packageName
        }.getOrNull()
    }

    fun openApp(appQuery: String): Result<String> {
        val pkg = findInstalledPackage(appQuery)
            ?: return Result.failure(IllegalStateException("App '$appQuery' is not installed on this device."))

        if (PolicyEngine.isPackageBlocked(pkg)) {
            return Result.failure(SecurityException("Opening '$pkg' is blocked by Tier 3 safety policy."))
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return Result.failure(IllegalStateException("No launch activity found for '$pkg'."))

        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            "Launched $pkg"
        }
    }

    fun openPlayStoreForApp(appQueryOrPackage: String): Result<String> {
        val target = appQueryOrPackage.trim()
        if (target.isBlank()) {
            return Result.failure(IllegalArgumentException("No app name or package ID specified."))
        }
        val isPackageId = target.contains(".") && !target.contains(" ")
        val marketUri = if (isPackageId) {
            Uri.parse("market://details?id=${Uri.encode(target)}")
        } else {
            Uri.parse("market://search?q=${Uri.encode(target)}&c=apps")
        }

        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, marketUri).apply {
                setPackage("com.android.vending")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened Google Play Store for '$target'"
        }.recoverCatching {
            val webUrl = if (isPackageId) {
                "https://play.google.com/store/apps/details?id=${Uri.encode(target)}"
            } else {
                "https://play.google.com/store/search?q=${Uri.encode(target)}&c=apps"
            }
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
            "Opened Play Store web listing for '$target'"
        }
    }

    fun requestUninstallApp(appQueryOrPackage: String): Result<String> {
        val pkg = findInstalledPackage(appQueryOrPackage)
            ?: return Result.failure(IllegalStateException("Installed app '$appQueryOrPackage' was not found on this device."))

        if (PolicyEngine.isUninstallProtected(pkg)) {
            return Result.failure(SecurityException("Uninstalling '$pkg' is blocked by Tier 3 safety policy."))
        }

        return runCatching {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Launched Android uninstall prompt for $pkg"
        }
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}
