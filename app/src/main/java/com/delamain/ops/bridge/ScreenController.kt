package com.delamain.ops.bridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.delamain.ops.ai.ImageAttachment
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** What Claude sees after looking at the phone: a screenshot plus a numbered list of on-screen elements. */
data class ScreenObservation(val description: String, val image: ImageAttachment?)

/**
 * Delamain's eyes and hands. All coordinates exchanged with Claude are in screenshot pixels,
 * which may be scaled down from the real display; this class converts them back.
 */
class ScreenController(private val service: DelamainAccessibilityService) {

    private data class Element(val node: AccessibilityNodeInfo, val bounds: Rect)

    private val elements = mutableMapOf<Int, Element>()
    /** Average brightness (0..1) of the last screenshot, to spot blank/black broken pages. */
    @Volatile private var lastBrightness = 1f
    /** Real display pixels per screenshot pixel. */
    private var scale = 1f

    // ---------------- Eyes ----------------

    suspend fun observe(includeScreenshot: Boolean = true): ScreenObservation {
        val root = service.rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && PolicyEngine.isPackageBlocked(pkg)) {
            elements.clear()
            return ScreenObservation(
                "A protected app ($pkg) is in front. I won't look at or touch it; the user must handle it.",
                null
            )
        }

        // Step the floating bubble aside so it isn't in the screenshot.
        val image = if (includeScreenshot) OverlayBus.withBubbleHidden { screenshot() } else null
        val list = buildElementList(service.rootInActiveWindow ?: root)
        val description = buildString {
            appendLine("App in front: ${pkg.ifBlank { "unknown" }}")
            if (image == null && includeScreenshot) appendLine("(Screenshot unavailable — this app may block screenshots. Use the element list.)")
            appendLine("Elements (use the [number] with tap_element; coordinates are screenshot pixels):")
            append(list.ifBlank { "(no readable elements)" })
            if (image != null && lastBrightness < 0.04f && list.lines().count { it.startsWith("[") } <= 2) {
                append("\n⚠️ BLANK SCREEN: this page is black/empty (a broken screen, e.g. Claude app Settings → Connectors). " +
                    "Don't tap around: press back once, then use another route (for connectors use Del's own Brain → Connectors).")
            }
        }
        return ScreenObservation(description, image)
    }

    private suspend fun screenshot(): ImageAttachment? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val bitmap = suspendCancellableCoroutine<Bitmap?> { cont ->
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                            val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                            val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            result.hardwareBuffer.close()
                            if (cont.isActive) cont.resume(soft)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        } ?: return null

        val longest = maxOf(bitmap.width, bitmap.height)
        scale = if (longest > MAX_EDGE) longest.toFloat() / MAX_EDGE else 1f
        val scaled = if (scale > 1f) {
            Bitmap.createScaledBitmap(bitmap, (bitmap.width / scale).toInt(), (bitmap.height / scale).toInt(), true)
        } else bitmap
        lastBrightness = runCatching {
            var sum = 0f; var n = 0
            val stepX = maxOf(1, scaled.width / 24); val stepY = maxOf(1, scaled.height / 48)
            var y = 0
            while (y < scaled.height) {
                var x = 0
                while (x < scaled.width) {
                    val c = scaled.getPixel(x, y)
                    sum += (((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255)) / 765f
                    n++; x += stepX
                }
                y += stepY
            }
            if (n == 0) 1f else sum / n
        }.getOrDefault(1f)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return ImageAttachment("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    private fun buildElementList(root: AccessibilityNodeInfo?): String {
        elements.clear()
        if (root == null) return ""
        val sb = StringBuilder()
        var nextId = 1

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || nextId > MAX_ELEMENTS) return
            if (!node.isVisibleToUser) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val interesting = node.isClickable || node.isLongClickable || node.isEditable ||
                node.isScrollable || node.isCheckable || text.isNotEmpty() || desc.isNotEmpty()
            if (interesting) {
                val b = Rect().also { node.getBoundsInScreen(it) }
                if (!b.isEmpty) {
                    val id = nextId++
                    elements[id] = Element(node, b)
                    val kind = node.className?.toString()?.substringAfterLast('.').orEmpty()
                    val flags = buildList {
                        if (node.isClickable) add("tap")
                        if (node.isEditable) add("input")
                        if (node.isScrollable) add("scroll")
                        if (node.isCheckable) add(if (node.isChecked) "on" else "off")
                        if (node.isFocused) add("focused")
                    }.joinToString(",")
                    val label = listOf(text, desc).filter { it.isNotEmpty() }.distinct().joinToString(" | ").take(80)
                    val cx = (b.exactCenterX() / scale).toInt()
                    val cy = (b.exactCenterY() / scale).toInt()
                    sb.append("[").append(id).append("] ").append(kind)
                    if (label.isNotEmpty()) sb.append(" \"").append(label).append('"')
                    if (flags.isNotEmpty()) sb.append(" {").append(flags).append('}')
                    sb.append(" @").append(cx).append(',').append(cy).append('\n')
                }
            }
            for (i in 0 until node.childCount) visit(node.getChild(i), depth + 1)
        }
        visit(root, 0)
        return sb.toString()
    }

    /**
     * Where on screen (real pixels) an action will land, so the floating Del can fly there first.
     * Returns null when it can't tell.
     */
    fun targetFor(type: com.delamain.ops.data.ActionType, target: String): Pair<Int, Int>? = runCatching {
        val metrics = service.resources.displayMetrics
        when (type) {
            com.delamain.ops.data.ActionType.UI_TAP_ELEMENT -> {
                val id = target.toDoubleOrNull()?.toInt() ?: return@runCatching null
                elements[id]?.bounds?.let { it.centerX() to it.centerY() }
            }
            com.delamain.ops.data.ActionType.UI_TAP_POINT, com.delamain.ops.data.ActionType.UI_SWIPE -> {
                val v = target.split(',').mapNotNull { it.trim().toFloatOrNull() }
                if (v.size >= 2) (v[0] * scale).toInt() to (v[1] * scale).toInt() else null
            }
            com.delamain.ops.data.ActionType.UI_SCROLL -> metrics.widthPixels / 2 to (metrics.heightPixels * 0.55f).toInt()
            com.delamain.ops.data.ActionType.UI_TYPE_TEXT -> {
                val root = service.rootInActiveWindow ?: return@runCatching null
                val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: firstEditable(root)
                field?.let { f -> Rect().also { f.getBoundsInScreen(it) }.let { it.centerX() to it.centerY() } }
            }
            com.delamain.ops.data.ActionType.UI_TAP_TEXT -> {
                val root = service.rootInActiveWindow ?: return@runCatching null
                root.findAccessibilityNodeInfosByText(target)?.firstOrNull { it.isVisibleToUser }
                    ?.let { n -> Rect().also { n.getBoundsInScreen(it) }.let { it.centerX() to it.centerY() } }
            }
            else -> null
        }
    }.getOrNull()

    /**
     * The visible label (text or description) of what an action would tap, plus the app in front.
     * Used to hold taps on buttons that act for real (Post, Delete, Pay…) until the user says go ahead.
     */
    fun tapLabelFor(type: com.delamain.ops.data.ActionType, target: String): Pair<String, String> {
        val pkg = service.rootInActiveWindow?.packageName?.toString().orEmpty()
        val label = runCatching {
            when (type) {
                com.delamain.ops.data.ActionType.UI_TAP_ELEMENT -> {
                    val id = target.toDoubleOrNull()?.toInt()
                    id?.let { elements[it] }?.let { describeWithParents(it.node) }
                }
                com.delamain.ops.data.ActionType.UI_TAP_POINT -> {
                    val v = target.split(',').mapNotNull { it.trim().toFloatOrNull() }
                    if (v.size >= 2) {
                        val x = (v[0] * scale).toInt()
                        val y = (v[1] * scale).toInt()
                        // Smallest known element under the point.
                        elements.values.filter { it.bounds.contains(x, y) }
                            .minByOrNull { it.bounds.width() * it.bounds.height() }
                            ?.let { describeWithParents(it.node) }
                    } else null
                }
                com.delamain.ops.data.ActionType.UI_TAP_TEXT -> target
                else -> null
            }
        }.getOrNull().orEmpty()
        return label to pkg
    }

    /** Text + description of a node and its nearest clickable parent (icons often carry the label on the parent). */
    private fun describeWithParents(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && hops < 3) {
            n.text?.toString()?.let { parts.add(it) }
            n.contentDescription?.toString()?.let { parts.add(it) }
            n.viewIdResourceName?.substringAfterLast('/')?.let { parts.add(it.replace('_', ' ')) }
            if (n.isClickable && parts.isNotEmpty()) break
            n = n.parent
            hops++
        }
        return parts.joinToString(" ").take(160)
    }

    // ---------------- Hands ----------------

    private fun guardForeground(): Result<Unit> {
        val pkg = service.rootInActiveWindow?.packageName?.toString().orEmpty()
        return if (pkg.isNotEmpty() && PolicyEngine.isPackageBlocked(pkg)) {
            Result.failure(IllegalStateException("A protected app ($pkg) is in front. I won't touch it."))
        } else Result.success(Unit)
    }

    fun tapElement(id: Int, longPress: Boolean = false): Result<String> = runCatching {
        guardForeground().getOrThrow()
        val el = elements[id] ?: error("No element [$id]. Look at the screen again; numbers change after every look.")
        if (!longPress && clickNode(el.node)) return@runCatching "Tapped [$id]."
        if (longPress && el.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return@runCatching "Long-pressed [$id]."
        check(gestureTap(el.bounds.exactCenterX(), el.bounds.exactCenterY(), longPress)) { "The tap gesture was rejected." }
        if (longPress) "Long-pressed [$id]." else "Tapped [$id]."
    }

    fun tapPoint(x: Float, y: Float, longPress: Boolean = false): Result<String> = runCatching {
        guardForeground().getOrThrow()
        check(gestureTap(x * scale, y * scale, longPress)) { "The tap gesture was rejected." }
        "${if (longPress) "Long-pressed" else "Tapped"} at ($x, $y)."
    }

    /** A whole-screen swipe by finger direction ("up" = finger moves up, like opening the app drawer). */
    fun swipeScreen(direction: String): Result<String> = runCatching {
        val m = service.resources.displayMetrics
        val w = m.widthPixels.toFloat(); val h = m.heightPixels.toFloat()
        val (x1, y1, x2, y2) = when (direction) {
            "up" -> listOf(w / 2, h * 0.78f, w / 2, h * 0.28f)
            "down" -> listOf(w / 2, h * 0.28f, w / 2, h * 0.78f)
            "left" -> listOf(w * 0.85f, h / 2, w * 0.15f, h / 2)
            else -> listOf(w * 0.15f, h / 2, w * 0.85f, h / 2)
        }
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        check(dispatch(path, 280L)) { "The swipe was rejected." }
        "Swiped $direction."
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 350L): Result<String> = runCatching {
        guardForeground().getOrThrow()
        val path = Path().apply { moveTo(x1 * scale, y1 * scale); lineTo(x2 * scale, y2 * scale) }
        check(dispatch(path, durationMs)) { "The swipe gesture was rejected." }
        "Swiped from ($x1, $y1) to ($x2, $y2)."
    }

    /** Scrolls the screen content by roughly 60% of its height/width. */
    fun scroll(direction: String): Result<String> = runCatching {
        guardForeground().getOrThrow()
        val metrics = service.resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        // A swipe moves content the opposite way: to scroll down, the finger moves up.
        val path = when (direction.lowercase()) {
            "down" -> Path().apply { moveTo(w / 2, h * 0.75f); lineTo(w / 2, h * 0.25f) }
            "up" -> Path().apply { moveTo(w / 2, h * 0.25f); lineTo(w / 2, h * 0.75f) }
            "right" -> Path().apply { moveTo(w * 0.85f, h / 2); lineTo(w * 0.15f, h / 2) }
            "left" -> Path().apply { moveTo(w * 0.15f, h / 2); lineTo(w * 0.85f, h / 2) }
            else -> error("Direction must be up, down, left or right.")
        }
        check(dispatch(path, 420L)) { "The scroll gesture was rejected." }
        "Scrolled $direction."
    }

    /** Types into the focused field (or the first input on screen). Replaces the field's text unless append = true. */
    suspend fun typeText(text: String, append: Boolean, pressEnter: Boolean): Result<String> = runCatching {
        guardForeground().getOrThrow()
        // Focus first: some apps (the Claude app among them) only turn their message box into a real text field
        // after it's tapped, so find it, tap it, wait, and look again before typing.
        var field = focusedOrEditable()
        if (field == null) {
            service.rootInActiveWindow?.let { inputPlaceholder(it) }?.let { p ->
                if (!clickNode(p)) Rect().also { p.getBoundsInScreen(it) }.let { gestureTap(it.exactCenterX(), it.exactCenterY(), false) }
            }
            repeat(4) { if (field == null) { delay(250); field = focusedOrEditable() } }
        }
        val f = field ?: error("No text box is focused. Tap the message box with tap_element (by number), then type again.")
        f.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val existing = if (append) f.text?.toString().orEmpty() else ""
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, existing + text) }
        f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        delay(200)
        // Verify the text landed; if not, paste it from the clipboard once.
        fun landed(): Boolean = focusedOrEditable()?.text?.toString().orEmpty().contains(text.take(40))
        if (!landed()) {
            val cm = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Del", text))
            (focusedOrEditable() ?: f).performAction(AccessibilityNodeInfo.ACTION_PASTE)
            delay(250)
            check(landed()) { "The text didn't go into the box. Tap the message box by number and try again." }
        }
        val field2 = focusedOrEditable() ?: f
        var note = "Typed the text (checked it's in the box)."
        if (pressEnter) {
            val entered = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                field2.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            note += if (entered) " Pressed enter." else " Couldn't press enter; tap the send button instead."
        }
        note
    }

    /**
     * Sends what's typed in a chat (AI apps, bot chats): taps the Send button if one is exposed, else presses enter,
     * else taps the bottom-right of the input row where Send lives. Verifies the input box emptied.
     */
    suspend fun sendInChat(): Result<String> = runCatching {
        guardForeground().getOrThrow()
        val root = service.rootInActiveWindow ?: error("Can't read the screen.")
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: firstEditable(root)
        val typed = field?.text?.toString().orEmpty()
        check(field == null || typed.isNotBlank()) { "The message box is empty; type the message first." }
        fun sent(): Boolean {
            val r = service.rootInActiveWindow ?: return false
            val f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: firstEditable(r)
            val now = f?.text?.toString().orEmpty()
            return f == null || now.isBlank() || now != typed
        }
        // 1. A button labelled send/submit.
        val sendNode = mutableListOf<AccessibilityNodeInfo>().also { out ->
            fun visit(n: AccessibilityNodeInfo?) {
                if (n == null) return
                val label = "${n.text ?: ""} ${n.contentDescription ?: ""} ${n.viewIdResourceName ?: ""}".lowercase()
                if (n.isVisibleToUser && Regex("\\b(send|submit)\\b|send_button|btn_send").containsMatchIn(label)) out.add(n)
                for (i in 0 until n.childCount) visit(n.getChild(i))
            }
            visit(root)
        }.firstOrNull()
        if (sendNode != null) {
            if (!clickNode(sendNode)) Rect().also { sendNode.getBoundsInScreen(it) }.let { gestureTap(it.exactCenterX(), it.exactCenterY(), false) }
            delay(450)
            if (sent()) return@runCatching "Sent (Send button). Message posted."
        }
        // 2. Enter key.
        field?.let { f ->
            if (f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                delay(450)
                if (sent()) return@runCatching "Sent (enter). Message posted."
            }
        }
        // 3. Bottom-right of the input row, where chat apps put Send.
        val m = service.resources.displayMetrics
        val y = field?.let { f -> Rect().also { f.getBoundsInScreen(it) }.centerY().toFloat() } ?: (m.heightPixels * 0.93f)
        val dp = m.density
        for (x in listOf(m.widthPixels - 36 * dp, m.widthPixels - 64 * dp)) {
            gestureTap(x, y, false)
            delay(450)
            if (sent()) return@runCatching "Sent (bottom-right tap). Message posted."
        }
        error("NOT SENT: Send didn't respond (button, enter and bottom-right tap all tried). Ask the user to tap Send.")
    }

    fun globalAction(name: String): Result<String> = runCatching {
        val action = when (name.lowercase()) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
            else -> error("Unknown button '$name'. Use back, home, recents, notifications or quick_settings.")
        }
        check(service.performGlobalAction(action)) { "The phone rejected '$name'." }
        "Pressed $name."
    }

    /** Lets the screen settle after an action before the next look. */
    suspend fun settle(ms: Long = 380L) = delay(ms)

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 6) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            hops++
        }
        return false
    }

    /** If an "Open with" chooser is up, picks [preferred] (e.g. Maps) and then "Just once". Returns what it did. */
    suspend fun resolveChooser(preferred: String): String? {
        val root = service.rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (!(pkg == "android" || pkg.contains("intentresolver") || pkg.contains("resolver"))) return null
        fun find(r: AccessibilityNodeInfo, label: Regex): AccessibilityNodeInfo? {
            val t = "${r.text ?: ""} ${r.contentDescription ?: ""}"
            if (r.isVisibleToUser && label.containsMatchIn(t)) return r
            for (i in 0 until r.childCount) r.getChild(i)?.let { c -> find(c, label)?.let { return it } }
            return null
        }
        fun clickUp(n: AccessibilityNodeInfo): Boolean {
            var cur: AccessibilityNodeInfo? = n
            while (cur != null) { if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK); cur = cur.parent }
            return false
        }
        val app = find(root, Regex("\\b${Regex.escape(preferred)}\\b", RegexOption.IGNORE_CASE)) ?: return "Chooser open, but no $preferred option."
        clickUp(app)
        delay(400)
        val r2 = service.rootInActiveWindow ?: return "Picked $preferred."
        find(r2, Regex("just once|only once", RegexOption.IGNORE_CASE))?.let { clickUp(it) }
        delay(500)
        return "Chooser: picked $preferred → Just once."
    }

    /** Every visible piece of text on screen, top to bottom, untruncated (for copying an AI's full answer). */
    fun allText(): String {
        val root = service.rootInActiveWindow ?: return ""
        val parts = mutableListOf<Pair<Int, String>>()
        fun visit(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60 || !n.isVisibleToUser) return
            val t = n.text?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && !n.isEditable) parts.add(Rect().also { n.getBoundsInScreen(it) }.top to t)
            for (i in 0 until n.childCount) visit(n.getChild(i), depth + 1)
        }
        visit(root, 0)
        return parts.sortedBy { it.first }.map { it.second }.distinct().joinToString("\n")
    }

    /** A direct gesture tap at screen pixels (fallback when an app ignores accessibility clicks). */
    fun tapRaw(x: Float, y: Float): Boolean = gestureTap(x, y, false)

    private fun gestureTap(x: Float, y: Float, longPress: Boolean): Boolean =
        dispatch(Path().apply { moveTo(x, y) }, if (longPress) 650L else 60L)

    private fun dispatch(path: Path, durationMs: Long): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun focusedOrEditable(): AccessibilityNodeInfo? {
        val root = service.rootInActiveWindow ?: return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: firstEditable(root)
    }

    /** A message box that isn't editable until tapped ("Reply to Claude", "Message", "Ask anything"...). */
    private fun inputPlaceholder(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null || !node.isVisibleToUser) return null
        val label = "${node.text ?: ""} ${node.contentDescription ?: ""} ${node.hintText ?: ""} ${node.viewIdResourceName ?: ""}".lowercase()
        if (Regex("reply to|message|ask anything|ask grok|ask gemini|type (a|your)|chat input|compose|write a").containsMatchIn(label) &&
            !Regex("more options|menu|settings").containsMatchIn(label)
        ) return node
        for (i in 0 until node.childCount) inputPlaceholder(node.getChild(i))?.let { return it }
        return null
    }

    private fun firstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) firstEditable(node.getChild(i))?.let { return it }
        return null
    }

    companion object {
        private const val MAX_EDGE = 1280
        private const val MAX_ELEMENTS = 150
    }
}
