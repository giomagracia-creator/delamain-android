package com.delamain.ops.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.delamain.ops.DelamainApp
import com.delamain.ops.MainActivity
import com.delamain.ops.R
import com.delamain.ops.bridge.OverlayBus
import com.delamain.ops.bridge.OverlayCommand
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Calendar

/** A request Del runs on a schedule ("every weekday at 8:00, give me my morning brief"). */
@Serializable
data class Routine(val id: Long, val prompt: String, val hour: Int, val minute: Int, val days: String)

/** Something to tell the user about when it shows up in a notification ("tell me when ChatGPT finishes"). */
@Serializable
data class Watch(val id: Long, val app: String, val contains: String, val note: String, val repeat: Boolean = false)

/** Routines (alarms) and notification watches, saved in settings. */
class Routines(private val context: Context, private val vault: SecureVault) {
    private val json = Json { ignoreUnknownKeys = true }

    fun routines(): List<Routine> = runCatching { json.decodeFromString<List<Routine>>(vault.text(KEY_ROUTINES)) }.getOrDefault(emptyList())
    fun watches(): List<Watch> = runCatching { json.decodeFromString<List<Watch>>(vault.text(KEY_WATCHES)) }.getOrDefault(emptyList())

    fun addRoutine(prompt: String, hour: Int, minute: Int, days: String): Routine {
        val r = Routine(System.currentTimeMillis(), prompt.trim(), hour.coerceIn(0, 23), minute.coerceIn(0, 59), normalizeDays(days))
        vault.setText(KEY_ROUTINES, json.encodeToString(routines() + r))
        schedule(r)
        return r
    }

    fun removeRoutine(id: Long) {
        cancelAlarm(id)
        vault.setText(KEY_ROUTINES, json.encodeToString(routines().filterNot { it.id == id }))
    }

    fun addWatch(app: String, contains: String, note: String, repeat: Boolean): Watch {
        val w = Watch(System.currentTimeMillis(), app.trim(), contains.trim(), note.trim(), repeat)
        vault.setText(KEY_WATCHES, json.encodeToString(watches() + w))
        return w
    }

    fun removeWatch(id: Long) = vault.setText(KEY_WATCHES, json.encodeToString(watches().filterNot { it.id == id }))

    /** Called for every notification: returns the heads-up lines for watches it matches. */
    fun matchNotification(pkg: String, title: String, text: String): List<String> {
        val hay = "$pkg $title $text".lowercase()
        val hits = watches().filter { w ->
            val appOk = w.app.isBlank() || appAliases(w.app).any { hay.contains(it) }
            val textOk = w.contains.isBlank() || hay.contains(w.contains.lowercase())
            appOk && textOk
        }
        hits.filterNot { it.repeat }.forEach { removeWatch(it.id) }
        return hits.map { w -> (w.note.ifBlank { "Heads up from ${w.app.ifBlank { "your phone" }}" }) + ": " + "$title — $text".take(140) }
    }

    fun rescheduleAll() = routines().forEach { schedule(it) }

    fun schedule(r: Routine) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val next = nextTime(r) ?: return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending(r.id))
    }

    private fun cancelAlarm(id: Long) {
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending(id))
    }

    private fun pending(id: Long): PendingIntent = PendingIntent.getBroadcast(
        context, (id % Int.MAX_VALUE).toInt(),
        Intent(context, RoutineReceiver::class.java).putExtra("routine_id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun nextTime(r: Routine): Long? {
        val allowed = dayNumbers(r.days)
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, r.hour); set(Calendar.MINUTE, r.minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        repeat(8) {
            if (cal.timeInMillis > System.currentTimeMillis() + 5_000 && cal.get(Calendar.DAY_OF_WEEK) in allowed) return cal.timeInMillis
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    companion object {
        private const val KEY_ROUTINES = "routines_v1"
        private const val KEY_WATCHES = "watches_v1"
        private val DAY_NAMES = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")

        fun normalizeDays(days: String): String {
            val d = days.trim().lowercase()
            return when {
                d.isBlank() || d.startsWith("every") || d == "daily" -> "daily"
                d.startsWith("weekday") -> "weekdays"
                d.startsWith("weekend") -> "weekends"
                else -> DAY_NAMES.filter { d.contains(it) }.joinToString(",").ifBlank { "daily" }
            }
        }

        fun dayNumbers(days: String): Set<Int> = when (days) {
            "daily" -> (1..7).toSet()
            "weekdays" -> (2..6).toSet()
            "weekends" -> setOf(1, 7)
            else -> days.split(",").mapNotNull { n -> DAY_NAMES.indexOf(n).takeIf { it >= 0 }?.plus(1) }.toSet()
        }

        private fun statusKey(prompt: String) = "routine_status:" + prompt.removePrefix("(Scheduled routine) ").trim().hashCode()
        private fun clock() = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date())

        /** Visible per-routine status ("✅ ran 8:01 PM", "⏸ waiting: phone locked since 8:00 PM"…). */
        fun setStatus(prompt: String, status: String) =
            DelamainApp.instance.vault.setText(statusKey(prompt), "$status · ${clock()}")

        fun status(prompt: String): String = DelamainApp.instance.vault.text(statusKey(prompt))

        fun describe(r: Routine) = "%02d:%02d %s — %s".format(r.hour, r.minute, r.days, r.prompt)

        private fun appAliases(app: String): List<String> {
            val a = app.lowercase().trim()
            return when {
                a.contains("gemini") -> listOf("gemini", "bard", "googlequicksearchbox")
                a.contains("chatgpt") || a.contains("openai") -> listOf("chatgpt", "openai")
                a.contains("grok") -> listOf("grok")
                a.contains("claude") -> listOf("claude", "anthropic")
                else -> listOf(a)
            }
        }

        private const val CHANNEL = "delamain_nudges"

        /** A notification that opens Android's Accessibility settings (to switch screen control on). */
        fun notifySettings(context: Context, title: String, text: String) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Del heads-ups", NotificationManager.IMPORTANCE_HIGH))
            }
            val open = PendingIntent.getActivity(
                context, 4242,
                Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_delamain_core)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .addAction(0, "Open Accessibility", open)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(4242, n) }
        }

        /** Shows a heads-up notification; tapping opens Del (and runs [prompt] if given). */
        fun notify(context: Context, title: String, text: String, prompt: String? = null) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Del heads-ups", NotificationManager.IMPORTANCE_HIGH))
            }
            val open = PendingIntent.getActivity(
                context, (System.currentTimeMillis() % 100000).toInt(),
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .apply { if (prompt != null) putExtra(MainActivity.EXTRA_PROMPT, prompt) },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_delamain_core)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify((System.currentTimeMillis() % 100000).toInt(), n) }
        }
    }
}

/** Fires a routine: runs it right away if Del is open, otherwise asks you with a notification. Also re-arms after reboot. */
class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val routines = DelamainApp.instance.routines
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            routines.rescheduleAll()
            return
        }
        val id = intent.getLongExtra("routine_id", -1)
        val r = routines.routines().firstOrNull { it.id == id } ?: return
        routines.schedule(r) // arm the next one
        // Run each routine once: a duplicate fire within 20 minutes of the last run is skipped.
        if (ranRecently(r.prompt)) return
        val prompt = "(Scheduled routine) ${r.prompt}"
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        val locked = km.isKeyguardLocked
        val bridge = com.delamain.ops.bridge.BridgeStatus.accessibility(context)
        val bridgeOn = bridge == com.delamain.ops.bridge.BridgeStatus.Level.ON

        // Routines that don't need taps (like the issue review) always run now — in Del if he's open,
        // otherwise in the background — and report back.
        if (!needsScreen(r.prompt)) {
            if (OverlayBus.brainAlive && OverlayBus.commands.tryEmit(OverlayCommand.SendText(prompt))) { Routines.setStatus(r.prompt, "▶ running in Del"); return }
            Routines.setStatus(r.prompt, "▶ running in the background")
            RoutineRunner.runInBackground(context, prompt, "Del's screen wasn't open")
            return
        }
        // Needs the screen and it's available: run in Del (opening him if he's closed).
        if (!locked && bridgeOn) {
            if (OverlayBus.brainAlive && OverlayBus.commands.tryEmit(OverlayCommand.SendText(prompt))) { Routines.setStatus(r.prompt, "▶ running in Del"); return }
            if (RoutineRunner.launchDel(context, prompt)) { Routines.setStatus(r.prompt, "▶ opened Del to run it"); return }
        }
        // Screen not available: hold it, say exactly why, and run it the moment that's fixed.
        queuePending(r)
        Routines.setStatus(r.prompt, if (!bridgeOn) "⏸ waiting: screen control is off" else "⏸ waiting: phone locked")
        if (!bridgeOn) {
            Routines.notifySettings(
                context, "Del routine on hold: screen control is off",
                "\"${r.prompt.take(60)}\" needs the screen. Turn on Delamain App Automation Bridge in Accessibility" +
                    (if (bridge == com.delamain.ops.bridge.BridgeStatus.Level.STUCK) " (switch it off and on)" else "") +
                    " and I'll run it right away."
            )
        } else {
            Routines.notify(context, "Del routine waiting for unlock", "Phone is locked. I'll run it as soon as you unlock: ${r.prompt.take(80)}")
        }
    }

    companion object {
        /** Routines that only read notifications/texts (like the morning brief) don't need the screen. */
        fun needsScreen(prompt: String): Boolean {
            if (prompt.startsWith("Morning brief")) return false
            val uiWork = Regex("\\b(tap|open|launch|swipe|scroll|turn on|turn off|set an? alarm|timer|route|directions|navigate|garage|myq|grok|chatgpt|gemini|morpheus|on screen)\\b", RegexOption.IGNORE_CASE)
            // Reading and reporting (issue review, summaries, triage) never needs the screen.
            val reportOnly = Regex("\\b(review|summar|report|brief|issue log|issues|triage|list|remind me|tell me)\\w*", RegexOption.IGNORE_CASE)
            return uiWork.containsMatchIn(prompt) && !(reportOnly.containsMatchIn(prompt) && !Regex("\\b(tap|swipe|scroll|garage|myq)\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt))
        }

        /** Called when the phone is unlocked or screen control comes back: runs a routine that was waiting. */
        /**
         * Puts an interrupted routine back in the queue — once. Combined "held routines" runs aren't re-queued as a
         * block (that's what caused repeated "Stopped" re-fires); each part keeps its own status instead.
         */
        fun requeue(prompt: String) {
            if (prompt.startsWith("(Scheduled routines held")) return
            val p = prompt.removePrefix("(Scheduled routine) ").lines().first().trim()
            val vault = DelamainApp.instance.vault
            val key = "routine_requeued:" + p.hashCode()
            if (vault.text(key) == "1") return
            vault.setText(key, "1")
            queuePending(Routine(0, p, 0, 0, "daily"))
        }

        private fun lastRunKey(p: String) = "routine_lastrun:" + p.removePrefix("(Scheduled routine) ").lines().first().trim().hashCode()

        fun ranRecently(prompt: String): Boolean =
            System.currentTimeMillis() - (DelamainApp.instance.vault.text(lastRunKey(prompt)).toLongOrNull() ?: 0L) < 20 * 60_000

        /** Called when a routine turn ends: releases the run lock; a finished run resets its one re-queue. */
        fun finishedRunning(prompt: String, ok: Boolean) {
            val vault = DelamainApp.instance.vault
            vault.setText("routine_running_until", "")
            if (ok) {
                prompt.removePrefix("(Scheduled routine) ").lines().filter { it.isNotBlank() }.forEach { line ->
                    val p = line.substringAfter(") ").trim()
                    vault.setText(lastRunKey(p), System.currentTimeMillis().toString())
                    vault.setText("routine_requeued:" + p.hashCode(), "")
                }
                vault.setText(lastRunKey(prompt), System.currentTimeMillis().toString())
            }
        }

        private fun queuePending(r: Routine) {
            val vault = DelamainApp.instance.vault
            val due = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date())
            val line = "$due|${r.prompt.replace('\n', ' ')}"
            val queue = vault.text("routine_queue").lines().filter { it.isNotBlank() && !it.endsWith("|${r.prompt}") }
            vault.setText("routine_queue", (queue + line).joinToString("\n"))
        }

        fun runPendingAfterUnlock(context: Context) {
            val vault = DelamainApp.instance.vault
            // Older single-slot format.
            vault.text("routine_pending").takeIf { it.isNotBlank() }?.let {
                vault.setText("routine_queue", (vault.text("routine_queue") + "\nearlier|$it").trim()); vault.setText("routine_pending", "")
            }
            // One at a time: if held routines are already running, don't start them again.
            if ((vault.text("routine_running_until").toLongOrNull() ?: 0L) > System.currentTimeMillis()) return
            val queue = vault.text("routine_queue").lines().filter { it.contains('|') }
                .distinctBy { it.substringAfter('|').trim().lowercase() }
                .filterNot { ranRecently(it.substringAfter('|')) }
            if (queue.isEmpty()) { vault.setText("routine_queue", ""); return }
            // Still locked? Keep waiting for the unlock.
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
            if (km.isKeyguardLocked) return
            vault.setText("routine_queue", "")
            vault.setText("routine_running_until", (System.currentTimeMillis() + 15 * 60_000).toString())
            val bridgeOn = com.delamain.ops.bridge.BridgeStatus.accessibility(context) == com.delamain.ops.bridge.BridgeStatus.Level.ON
            val now = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date())
            val list = queue.mapIndexed { i, q -> "${i + 1}. (due ${q.substringBefore('|')}) ${q.substringAfter('|')}" }
            val text = "(Scheduled routines held until now ($now) because the phone was locked or screen control was off. " +
                "Run each in order, then reply with one line per routine: what ran and the result.)\n" + list.joinToString("\n")
            val ran = (OverlayBus.brainAlive && OverlayBus.commands.tryEmit(OverlayCommand.SendText(text))) ||
                (bridgeOn && RoutineRunner.launchDel(context, text))
            queue.forEach { q -> Routines.setStatus(q.substringAfter('|'), if (ran) "▶ running now (was held)" else "▶ running in the background (screen unavailable)") }
            if (ran) {
                Routines.notify(context, "Del is running ${queue.size} held routine${if (queue.size > 1) "s" else ""} now",
                    list.joinToString("\n").take(300))
                return
            }
            // Screen still unavailable: don't hold them any longer — run without the screen and report what's waiting.
            RoutineRunner.runInBackground(context, text, if (bridgeOn) "Del's screen couldn't be opened" else "screen control is off")
        }
    }
}
