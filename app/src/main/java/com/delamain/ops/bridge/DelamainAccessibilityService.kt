package com.delamain.ops.bridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

class DelamainAccessibilityService : AccessibilityService() {

    /** Screenshots, element map and gestures used by Claude's screen tools. */
    val screen: ScreenController by lazy { ScreenController(this) }

    private var overlay: DelOverlay? = null

    /** Tells the floating Del where the keyboard is, so he can get out of its way. */
    private fun updateKeyboardState() {
        val ime = windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        val top = ime?.let { w -> android.graphics.Rect().also { w.getBoundsInScreen(it) }.top }
        if (OverlayBus.keyboardTop.value != top) OverlayBus.keyboardTop.value = top
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching { overlay = DelOverlay(this).also { it.start() } }
        // A routine held while screen control was off runs now that it's back.
        runCatching { com.delamain.ops.data.RoutineReceiver.runPendingAfterUnlock(this) }
        // Routines that came due while the phone was locked run right after you unlock.
        runCatching {
            registerReceiver(unlockReceiver, android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT))
        }
    }

    private val unlockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            com.delamain.ops.data.RoutineReceiver.runPendingAfterUnlock(context)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            ) {
                updateKeyboardState()
            }
            event?.let { ScreenFeed.onEvent(this, it) }
            val pkg = event?.packageName?.toString() ?: return
            if (PolicyEngine.isPackageBlocked(pkg)) {
                latestScreenPackage = "BLOCKED_SENSITIVE_APP"
                latestScreenSummary = ""
                return
            }
            latestScreenPackage = pkg
        } catch (_: Exception) {
            // An odd event must never take the service down (Android then leaves it "stuck").
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlockReceiver) }
        runCatching { overlay?.stop() }
        overlay = null
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
    }

    // --- Real Touch & Gesture Control ---

    fun tapCoordinates(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun tapNodeByTextOrDesc(candidates: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (PolicyEngine.isPackageBlocked(pkg)) return false

        val normalized = candidates.map { it.trim().lowercase() }.filter { it.isNotBlank() }
        if (normalized.isEmpty()) return false

        val match = findMatchingNode(root, normalized) ?: fuzzyMatch(root, normalized.first()) ?: return false
        return clickOrGestureNode(match)
    }

    /** Screen centre of the button best matching [label] (exact, then close-enough), for pointing at it. */
    fun findNodeCenter(label: String): Pair<Int, Int>? {
        val root = rootInActiveWindow ?: return null
        if (PolicyEngine.isPackageBlocked(root.packageName?.toString().orEmpty())) return null
        val q = label.trim().lowercase()
        val node = findMatchingNode(root, listOf(q)) ?: fuzzyMatch(root, q) ?: return null
        val r = android.graphics.Rect().also { node.getBoundsInScreen(it) }
        return r.centerX() to r.centerY()
    }

    /**
     * Close-enough matching for spoken labels: "wallpaper and style" finds "Wallpapers and Style",
     * "color palette" finds "Colour palette". Picks the visible label with the best word/letter similarity.
     */
    private fun fuzzyMatch(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val q = words(query)
        if (q.isEmpty()) return null
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0.0
        fun visit(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 50 || !n.isVisibleToUser) return
            val label = "${n.text ?: ""} ${n.contentDescription ?: ""}".trim()
            if (label.isNotEmpty() && label.length < 80) {
                val l = words(label)
                val common = q.count { it in l }
                val tokenScore = common.toDouble() / maxOf(q.size, l.size)
                val a = q.joinToString(" "); val b = l.joinToString(" ")
                val charScore = 1.0 - levenshtein(a, b).toDouble() / maxOf(a.length, b.length, 1)
                val score = maxOf(tokenScore, charScore)
                if (score > bestScore) { bestScore = score; best = n }
            }
            for (i in 0 until n.childCount) visit(n.getChild(i), depth + 1)
        }
        visit(root, 0)
        return best?.takeIf { bestScore >= 0.72 }
    }

    private fun words(s: String): List<String> = s.lowercase()
        .replace("colour", "color").replace("&", " and ").replace(Regex("[^a-z0-9 ]"), " ")
        .split(' ').filter { it.isNotBlank() && it !in STOP }
        .map { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }

    private fun levenshtein(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private val STOP = setOf("the", "a", "an", "and", "of", "to", "my", "on", "button", "option")

    // --- Keyboard / Text Injection ---

    fun tryPasteIntoFirstInput(textToInsert: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (PolicyEngine.isPackageBlocked(pkg)) return false

        val editable = findFirstEditable(root) ?: return false
        editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        editable.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToInsert)
        }
        if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }

        // Clipboard paste fallback for custom Compose/WebView inputs
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("delamain_input", textToInsert))
        return editable.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun tapSendButton(): Boolean {
        return tapNodeByTextOrDesc(
            listOf("send", "submit", "ask", "post", "arrow up", "send message")
        )
    }

    fun captureVisibleText(maxChars: Int = 2200): String {
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString().orEmpty()
        if (PolicyEngine.isPackageBlocked(pkg)) {
            return "[Blocked: sensitive app]"
        }
        val sb = StringBuilder()
        collectText(root, sb, maxChars)
        latestScreenSummary = sb.toString().trim()
        return latestScreenSummary
    }

    /**
     * Multi-step on-device Grok app automation:
     * 1. Opens the target Grok/X package.
     * 2. Optionally switches between already signed-in accounts by matching visible account label.
     * 3. Injects the prompt into the input box via Accessibility keyboard/clipboard and taps Send.
     * 4. Captures visible screen output back to Delamain.
     */
    suspend fun driveGrokApp(
        targetPackage: String,
        accountLabel: String,
        prompt: String
    ): Result<String> {
        if (PolicyEngine.isPackageBlocked(targetPackage)) {
            return Result.failure(SecurityException("Package $targetPackage is blocked by Tier 3 safety policy."))
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)
            ?: return Result.failure(
                IllegalStateException("Grok app ($targetPackage) not found. Update package name in Delamain Setup.")
            )

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launchIntent)
        delay(1600L)

        val stepsLog = mutableListOf("Opened $targetPackage")

        // Optional signed-in account switching
        if (accountLabel.isNotBlank()) {
            val openedSwitcher = tapNodeByTextOrDesc(
                listOf("account", "profile", "switch", "menu", "navigation drawer", "settings")
            )
            if (openedSwitcher) {
                delay(900L)
                // If an explicit "Switch account" / "Accounts" sub-button appears, tap it first
                tapNodeByTextOrDesc(listOf("switch account", "accounts", "more accounts"))
                delay(700L)

                val switched = tapNodeByTextOrDesc(listOf(accountLabel))
                if (switched) {
                    stepsLog.add("Switched to signed-in account '$accountLabel'")
                    delay(1400L)
                } else {
                    stepsLog.add("Could not locate '$accountLabel' in account menu; continuing on active account")
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(600L)
                }
            } else {
                stepsLog.add("Account menu button not matched automatically; continuing on active account")
            }
        }

        // Type & Send prompt
        if (prompt.isNotBlank()) {
            // Focus prompt field if there is an "Ask anything" / "Ask Grok" trigger first
            tapNodeByTextOrDesc(listOf("ask anything", "ask grok", "message grok", "type a message"))
            delay(500L)

            val typed = tryPasteIntoFirstInput(prompt)
            if (typed) {
                stepsLog.add("Typed prompt into Grok input")
                delay(550L)
                val sent = tapSendButton()
                if (sent) {
                    stepsLog.add("Tapped Send")
                    delay(2800L)
                } else {
                    stepsLog.add("Prompt typed—tap Send manually if Grok used a custom icon")
                }
            } else {
                stepsLog.add("Could not focus editable prompt field—ensure Grok chat screen is open")
            }
        }

        val screenDigest = captureVisibleText(maxChars = 900)
        val summary = buildString {
            appendLine(stepsLog.joinToString(" → "))
            if (screenDigest.isNotBlank()) {
                appendLine()
                appendLine("Visible Grok screen:")
                append(screenDigest.take(500))
            }
        }
        return Result.success(summary.trim())
    }

    /**
     * Opens Google Play Store for an app (by name or package ID) and taps Install
     * after the user has explicitly approved the Tier-2 card inside Delamain.
     */
    suspend fun installFromPlayStore(
        phoneBridge: PhoneBridge,
        appQueryOrPackage: String
    ): Result<String> {
        val openRes = phoneBridge.openPlayStoreForApp(appQueryOrPackage)
        if (openRes.isFailure) return openRes

        val steps = mutableListOf(openRes.getOrDefault("Opened Play Store"))
        delay(2200L)

        // If Play Store already shows an Install button (exact package or top featured result), tap it.
        if (tapNodeByTextOrDesc(listOf("install"))) {
            steps.add("Tapped Install in Google Play Store")
            return Result.success(steps.joinToString(" → "))
        }

        // Otherwise tap the matching app card from search results, then tap Install.
        if (tapNodeByTextOrDesc(listOf(appQueryOrPackage))) {
            steps.add("Selected '$appQueryOrPackage' listing")
            delay(1800L)
            if (tapNodeByTextOrDesc(listOf("install"))) {
                steps.add("Tapped Install")
            } else {
                steps.add("Listing opened (already installed or tap Install manually)")
            }
        } else {
            steps.add("Play Store search ready — tap the app to finish install")
        }

        return Result.success(steps.joinToString(" → "))
    }

    /**
     * Triggers Android's native uninstall dialog and assists with confirming OK/Uninstall
     * after the user has already explicitly approved the Tier-2 card in Delamain.
     */
    suspend fun uninstallAppWithAssist(
        phoneBridge: PhoneBridge,
        appQueryOrPackage: String
    ): Result<String> {
        val reqRes = phoneBridge.requestUninstallApp(appQueryOrPackage)
        if (reqRes.isFailure) return reqRes

        delay(1200L)
        val confirmed = tapNodeByTextOrDesc(listOf("uninstall", "ok"))
        val note = if (confirmed) {
            "${reqRes.getOrDefault("Uninstall triggered")} → Confirmed system prompt"
        } else {
            "${reqRes.getOrDefault("Uninstall triggered")} → Tap OK on screen to confirm"
        }
        return Result.success(note)
    }

    // --- UI Tree Helpers ---

    private fun clickOrGestureNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            current = current.parent
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return if (!bounds.isEmpty) {
            tapCoordinates(bounds.exactCenterX(), bounds.exactCenterY())
        } else {
            false
        }
    }

    private fun findMatchingNode(
        node: AccessibilityNodeInfo?,
        candidates: List<String>
    ): AccessibilityNodeInfo? {
        if (node == null || !node.isVisibleToUser) return null
        val text = node.text?.toString()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (candidates.any { needle -> text.contains(needle) || desc.contains(needle) }) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findMatchingNode(node.getChild(i), candidates)
            if (found != null) return found
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: StringBuilder, maxChars: Int) {
        if (node == null || out.length >= maxChars) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrEmpty()) {
            out.append(txt).append('\n')
        }
        for (i in 0 until node.childCount) {
            if (out.length >= maxChars) break
            collectText(node.getChild(i), out, maxChars)
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val className = node.className?.toString().orEmpty()
        if ((node.isEditable || className.contains("EditText", ignoreCase = true)) && node.isVisibleToUser) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: DelamainAccessibilityService? = null
            private set

        @Volatile
        var latestScreenPackage: String = ""
            private set

        @Volatile
        var latestScreenSummary: String = ""
            private set

        val isConnected: Boolean
            get() = instance != null
    }
}
