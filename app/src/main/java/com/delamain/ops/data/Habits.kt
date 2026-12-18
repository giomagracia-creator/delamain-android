package com.delamain.ops.data

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import com.delamain.ops.bridge.PolicyEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * Del's habit memory, kept only on the phone (app-private storage):
 *  - a step log of what you open and tap (app, button label — never typed text, message content, passwords,
 *    or anything in off-limits/messaging apps), auto-deleted after 30 days;
 *  - saved routes: request → the steps that worked, replayed next time with no model call;
 *  - frequent apps (from Android's own usage stats when allowed, plus the step log) for faster picks.
 * Everything is held in RAM while Del runs, so lookups are instant.
 */
class Habits(private val context: Context, private val vault: SecureVault) {

    @Serializable
    data class Step(val type: String, val target: String, val label: String = "")

    @Serializable
    data class Route(val request: String, val words: List<String>, val steps: List<Step>, val uses: Int = 1, val lastUsed: Long = System.currentTimeMillis())

    private val json = Json { ignoreUnknownKeys = true }
    private val logFile = File(context.filesDir, "habits.log")
    private val routeFile = File(context.filesDir, "routes.json")
    @Volatile private var routes: MutableList<Route> = load()
    private val appCounts = ConcurrentHashMap<String, IntArray>() // package → opens per hour of day (24)
    @Volatile private var lastPkg = ""

    init {
        runCatching { prune(); rebuildCounts() }
    }

    var recording: Boolean
        get() = !vault.flag("habits_paused")
        set(v) = vault.setFlag("habits_paused", !v)

    var fastest: Boolean
        get() = vault.flag("fastest_mode")
        set(v) = vault.setFlag("fastest_mode", v)

    // ---------------- Step log ----------------

    /** An app came to the front. */
    fun onAppOpened(pkg: String) {
        if (!recording || pkg == lastPkg || pkg.isBlank() || pkg == context.packageName || PolicyEngine.isPackageBlocked(pkg)) return
        if (pkg.contains("launcher") || pkg.contains("systemui") || pkg.contains("inputmethod") || pkg.contains("honeyboard")) { lastPkg = pkg; return }
        lastPkg = pkg
        append("open", pkg, "")
        appCounts.getOrPut(pkg) { IntArray(24) }[Calendar.getInstance().get(Calendar.HOUR_OF_DAY)]++
    }

    /** You tapped something (label only; skipped in messaging and off-limits apps). */
    fun onUserTap(pkg: String, label: String, sensitiveApp: Boolean) {
        if (!recording || pkg.isBlank() || PolicyEngine.isPackageBlocked(pkg) || sensitiveApp) return
        val l = label.replace(Regex("\\s+"), " ").trim()
        if (l.isEmpty() || l.length > 60 || l.any { it.isDigit() } && l.count { it.isDigit() } > 4) return
        append("tap", pkg, l)
    }

    private fun append(kind: String, pkg: String, label: String) = runCatching {
        logFile.appendText("${System.currentTimeMillis()}\t$kind\t$pkg\t${label.replace('\t', ' ')}\n")
    }

    fun stepCount(): Int = runCatching { logFile.useLines { it.count() } }.getOrDefault(0)

    fun forgetLastHour() {
        val cutoff = System.currentTimeMillis() - 3_600_000
        rewrite { ts -> ts < cutoff }
    }

    fun forgetAll() {
        logFile.delete()
        routes = mutableListOf(); saveRoutes()
        appCounts.clear()
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3_600_000
        rewrite { ts -> ts >= cutoff }
    }

    private fun rewrite(keep: (Long) -> Boolean) {
        if (!logFile.exists()) return
        val kept = logFile.readLines().filter { line -> line.substringBefore('\t').toLongOrNull()?.let(keep) == true }
        logFile.writeText(kept.joinToString("\n").let { if (it.isEmpty()) it else it + "\n" })
        rebuildCounts()
    }

    private fun rebuildCounts() {
        appCounts.clear()
        if (!logFile.exists()) return
        val cal = Calendar.getInstance()
        logFile.forEachLine { line ->
            val p = line.split('\t')
            if (p.size >= 3 && p[1] == "open") {
                cal.timeInMillis = p[0].toLongOrNull() ?: return@forEachLine
                appCounts.getOrPut(p[2]) { IntArray(24) }[cal.get(Calendar.HOUR_OF_DAY)]++
            }
        }
    }

    // ---------------- Frequent apps ----------------

    fun hasUsageAccess(): Boolean = runCatching {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Your most-used apps around this time of day (labels), best first. */
    fun frequentNow(limit: Int = 6): List<String> {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val score = HashMap<String, Double>()
        appCounts.forEach { (pkg, hours) ->
            score[pkg] = (score[pkg] ?: 0.0) + hours[hour] * 3.0 + hours[(hour + 23) % 24] + hours[(hour + 1) % 24] + hours.sum() * 0.2
        }
        if (hasUsageAccess()) runCatching {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 14L * 24 * 3_600_000, now)
                .filter { it.totalTimeInForeground > 60_000 }
                .forEach { u -> score[u.packageName] = (score[u.packageName] ?: 0.0) + u.totalTimeInForeground / 600_000.0 }
        }
        val pm = context.packageManager
        return score.entries.asSequence()
            .filter { (pkg, _) -> pkg != context.packageName && !PolicyEngine.isPackageBlocked(pkg) && pm.getLaunchIntentForPackage(pkg) != null }
            .sortedByDescending { it.value }
            .mapNotNull { (pkg, _) -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull() }
            .filterNot { it.contains("launcher", true) }
            .distinct().take(limit).toList()
    }

    // ---------------- Routes ----------------

    fun routes(): List<Route> = routes.toList()

    /** Saves the steps that just worked for a request (replacing an older route for the same request). */
    fun saveRoute(request: String, steps: List<Step>) {
        val w = words(request)
        if (w.isEmpty() || steps.isEmpty() || steps.size > 14) return
        val old = routes.firstOrNull { similarity(it.words, w) >= 0.9 }
        routes.remove(old)
        routes.add(0, Route(request.trim(), w, steps, (old?.uses ?: 0) + 1))
        if (routes.size > 150) routes = routes.sortedByDescending { it.lastUsed }.take(150).toMutableList()
        saveRoutes()
    }

    /** A saved route for this request (close enough in wording), if any. */
    fun findRoute(request: String): Route? {
        val w = words(request)
        if (w.size < 2) return null
        return routes.map { it to similarity(it.words, w) }.filter { it.second >= 0.8 }.maxByOrNull { it.second }?.first
    }

    fun markUsed(r: Route) {
        val i = routes.indexOfFirst { it.request == r.request }
        if (i >= 0) { routes[i] = r.copy(uses = r.uses + 1, lastUsed = System.currentTimeMillis()); saveRoutes() }
    }

    fun removeRoute(request: String) { routes.removeAll { it.request == request }; saveRoutes() }

    private fun load(): MutableList<Route> =
        runCatching { json.decodeFromString<List<Route>>(routeFile.readText()).toMutableList() }.getOrDefault(mutableListOf())

    private fun saveRoutes() = runCatching { routeFile.writeText(json.encodeToString(routes.toList())) }

    companion object {
        private val STOP = setOf("the", "a", "an", "and", "to", "my", "please", "del", "hey", "can", "you", "for", "me", "i", "it", "on", "in", "of", "go", "open", "then")
        fun words(s: String): List<String> = s.lowercase().replace("colour", "color").replace(Regex("[^a-z0-9 ]"), " ")
            .split(' ').filter { it.length > 1 && it !in STOP }.map { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }.distinct()

        fun similarity(a: List<String>, b: List<String>): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            val inter = a.count { it in b }
            return inter.toDouble() / (a.size + b.size - inter)
        }
    }
}
