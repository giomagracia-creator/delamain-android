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

    /** Every contact whose name contains [nameQuery]: display name to first number. */
    fun matchContacts(nameQuery: String): List<Pair<String, String>> {
        if (!hasPermission(Manifest.permission.READ_CONTACTS) || nameQuery.isBlank()) return emptyList()
        val direct = matchContactsLike(nameQuery)
        if (direct.isNotEmpty()) return direct
        // Looser: every word you said starts a word of the name ("K Wagner" → "Karen Wagner", "Mark W" → "Mark Wong").
        val words = nameQuery.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        val longest = words.maxByOrNull { it.length } ?: return emptyList()
        return matchContactsLike(longest).filter { (name, _) ->
            val parts = name.lowercase().split(Regex("[\\s.-]+"))
            words.all { w -> parts.any { it.startsWith(w) } }
        }
    }

    private fun matchContactsLike(nameQuery: String): List<Pair<String, String>> {
        return runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%${nameQuery.trim()}%"),
                null
            )?.use { c ->
                val out = linkedMapOf<String, String>()
                while (c.moveToNext()) { val n = c.getString(0).orEmpty(); if (n.isNotBlank() && n !in out) out[n] = c.getString(1).orEmpty() }
                out.toList()
            }.orEmpty()
        }.getOrDefault(emptyList())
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
        val pm = context.packageManager
        fun launchable(pkg: String) = pm.getLaunchIntentForPackage(pkg) != null

        // Direct package id.
        if (trimmed.contains(".") && !trimmed.contains(" ") && launchable(trimmed)) return trimmed

        val query = normalizeAppName(trimmed)
        KNOWN_APPS[query]?.firstOrNull { launchable(it) }?.let { return it }

        // Score every launchable app by how well its label matches.
        return runCatching {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName to normalizeAppName(it.loadLabel(pm).toString()) }
                .distinctBy { it.first }
                .mapNotNull { (pkg, label) ->
                    val score = when {
                        label == query -> 100
                        query.length < 3 -> 0
                        label.startsWith(query) || (label.length >= 3 && query.startsWith(label)) -> 80
                        label.contains(query) || (label.length >= 4 && query.contains(label)) -> 60
                        pkg.lowercase().contains(query.replace(" ", "")) -> 40
                        else -> 0
                    }
                    if (score > 0 && label.isNotBlank()) Triple(pkg, label, score) else null
                }
                .maxWithOrNull(compareBy<Triple<String, String, Int>> { it.third }.thenBy { -it.second.length })
                ?.first
        }.getOrNull()
    }

    /** Only an exact app-name match (no fuzzy guessing), for opening apps instantly from a bare name. */
    fun exactAppPackage(appQuery: String): String? {
        val query = normalizeAppName(appQuery.trim())
        if (query.length < 2) return null
        val pm = context.packageManager
        fun launchable(pkg: String) = pm.getLaunchIntentForPackage(pkg) != null
        KNOWN_APPS[query]?.firstOrNull { launchable(it) }?.let { return it }
        return runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .firstOrNull { normalizeAppName(it.loadLabel(pm).toString()) == query }?.activityInfo?.packageName
        }.getOrNull()
    }

    private fun normalizeAppName(name: String): String =
        name.lowercase()
            .replace(Regex("^(google|samsung|microsoft|the|my)\\s+"), "")
            .replace(Regex("\\s+app$"), "")
            .trim()

    /** Opens a link or map/search URI (https, geo, google.navigation, mailto, sms, tel, market) in the right app. */
    fun openLink(uri: String): Result<String> = runCatching {
        val parsed = Uri.parse(uri.trim())
        val scheme = parsed.scheme?.lowercase().orEmpty()
        require(scheme in setOf("http", "https", "geo", "google.navigation", "mailto", "sms", "smsto", "tel", "market", "delamain")) {
            "Only web, map, email, SMS-compose, dialer and Play links can be opened."
        }
        val intent = Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Map links go straight to Google Maps so no "Open with Maps / Uber" chooser appears.
        val isMapsWeb = (scheme == "https" || scheme == "http") &&
            (parsed.host.orEmpty().endsWith("google.com") && parsed.path.orEmpty().startsWith("/maps") || parsed.host == "maps.google.com")
        if (scheme == "geo" || scheme == "google.navigation" || isMapsWeb) {
            val maps = "com.google.android.apps.maps"
            if (context.packageManager.getLaunchIntentForPackage(maps) != null) intent.setPackage(maps)
        }
        context.startActivity(intent)
        "Opened $uri"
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

    companion object {
        /** Common names → package ids (first installed one wins). Keys are normalized names. */
        private val KNOWN_APPS = mapOf(
            "grok" to listOf("ai.x.grok"),
            "x" to listOf("com.twitter.android"), "twitter" to listOf("com.twitter.android"),
            "claude" to listOf("com.anthropic.claude"),
            "chatgpt" to listOf("com.openai.chatgpt"),
            "gemini" to listOf("com.google.android.apps.bard"),
            "deepseek" to listOf("com.deepseek.chat"),
            "maps" to listOf("com.google.android.apps.maps"),
            "gmail" to listOf("com.google.android.gm"),
            "chrome" to listOf("com.android.chrome"),
            "youtube" to listOf("com.google.android.youtube"),
            "drive" to listOf("com.google.android.apps.docs"),
            "messages" to listOf("com.samsung.android.messaging", "com.google.android.apps.messaging"),
            "phone" to listOf("com.samsung.android.dialer", "com.google.android.dialer"),
            "contacts" to listOf("com.samsung.android.app.contacts", "com.google.android.contacts"),
            "camera" to listOf("com.sec.android.app.camera"),
            "gallery" to listOf("com.sec.android.gallery3d"),
            "calendar" to listOf("com.samsung.android.calendar", "com.google.android.calendar"),
            "settings" to listOf("com.android.settings"),
            "play store" to listOf("com.android.vending"),
            "teams" to listOf("com.microsoft.teams"),
            "outlook" to listOf("com.microsoft.office.outlook"),
            "sharepoint" to listOf("com.microsoft.sharepoint"),
            "onedrive" to listOf("com.microsoft.skydrive"),
            "excel" to listOf("com.microsoft.office.excel"),
            "word" to listOf("com.microsoft.office.word")
        )
    }
}
