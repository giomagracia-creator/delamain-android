package com.delamain.ops.bridge

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.delamain.ops.MainActivity
import com.delamain.ops.QuickInputActivity
import com.delamain.ops.data.DelEmotion
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.ui.DelMascot
import com.delamain.ops.ui.moodColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Del's floating windows over other apps (drawn by the accessibility service):
 *
 *  - Del's body: the mascot alone, no background. He flies beside whatever he's about to touch and points at it.
 *    You can tap him (he reacts) or drag/toss him somewhere else (he reacts and stays there).
 *  - Del's speech bubble: a separate window that touches pass straight through. Shows what Del is saying.
 *  - Control button: stays in thumb reach. Opens a small panel (Type, Talk, Stop, open app, minimise, hide).
 *
 * Del scoots away from the keyboard with an apology, and everything steps aside while Del screenshots or taps.
 */
class DelOverlay(private val service: AccessibilityService) {

    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val owner = OverlayLifecycleOwner()

    private var bodyView: ComposeView? = null
    private var bubbleView: ComposeView? = null
    private var controlView: ComposeView? = null
    private val expanded = mutableStateOf(false)
    private val dismissed = mutableStateOf(false)

    private val bodySize get() = dp(104)
    private val bubbleW get() = dp(220)
    private val bubbleH get() = dp(76)

    private val bodyParams = overlayParams(touchable = true)
    private val bubbleParams = overlayParams(touchable = false)
    private val controlParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        CONTROL_FLAGS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun overlayParams(touchable: Boolean) = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private var flight: ValueAnimator? = null
    private val lean = mutableStateOf(0f)
    /** Degrees (0 = right) from Del toward the spot he's about to touch; null when not pointing. */
    private val pointAngle = mutableStateOf<Float?>(null)

    /** Where you parked Del (top-left of his body window); null = rest above the control button. */
    private var parkedAt: Pair<Int, Int>? = null
    /** Del's own reactions (to taps, pushes, the keyboard): a line + a feeling, shown for a moment. */
    private val reactionLine = mutableStateOf("")
    private val reactionEmotion = mutableStateOf<DelEmotion?>(null)
    private var reactionJob: Job? = null
    private var controlBeforeKeyboard: Pair<Int, Int>? = null

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).toInt()

    private fun screenSize(): Pair<Int, Int> {
        val b = runCatching { wm.currentWindowMetrics.bounds }.getOrNull()
        val m = service.resources.displayMetrics
        return (b?.width() ?: m.widthPixels) to (b?.height() ?: m.heightPixels)
    }

    // ---------------- lifecycle ----------------

    fun start() {
        owner.start()
        scope.launch {
            combine(
                OverlayBus.state,
                OverlayBus.appVisible,
                OverlayBus.lastActivityAt,
                OverlayBus.suppressed
            ) { st, appVisible, lastAt, suppressed ->
                val recent = System.currentTimeMillis() - lastAt < LINGER_MS
                val wanted = !appVisible && (st.isBusy || st.liveConversation || recent)
                wanted to suppressed
            }.collect { (wanted, suppressed) ->
                if (!wanted) dismissed.value = false
                if (wanted && !dismissed.value) show() else hide()
                val vis = if (suppressed) View.INVISIBLE else View.VISIBLE
                listOf(bodyView, bubbleView, controlView).forEach { it?.visibility = vis }
                setTouchable(bodyView, bodyParams, !suppressed, NOT_FOCUSABLE_BASE)
                setTouchable(controlView, controlParams, !suppressed, CONTROL_FLAGS)
            }
        }
        scope.launch { OverlayBus.focus.collect { f -> if (bodyView != null) onFocus(f) } }
        scope.launch { OverlayBus.tapFx.collect { p -> showRipple(p) } }
        // While Del works, keep the screen awake so it can't time out to black mid-task (e.g. waiting for an AI's answer).
        scope.launch {
            OverlayBus.state.map { it.isBusy }.distinctUntilChanged().collect { busy ->
                val v = bodyView ?: return@collect
                bodyParams.flags = if (busy) bodyParams.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    else bodyParams.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                runCatching { wm.updateViewLayout(v, bodyParams) }
            }
        }
        scope.launch { OverlayBus.keyboardTop.collect { top -> onKeyboard(top) } }
    }

    fun stop() {
        flight?.cancel()
        hide()
        scope.cancel()
        owner.destroy()
    }

    private fun show() {
        if (controlView != null) return
        val (w, h) = screenSize()

        controlParams.x = w - dp(72)
        controlParams.y = h - dp(200)
        val control = newComposeView { ControlButton() }
        runCatching { wm.addView(control, controlParams) }.onSuccess {
            controlView = control
            control.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> keepControlOnScreen() }
        }

        val (hx, hy) = homeSpot()
        bubbleParams.width = bubbleW
        bubbleParams.height = bubbleH
        bodyParams.width = bodySize
        bodyParams.height = bodySize
        bodyParams.x = hx
        bodyParams.y = hy
        placeBubble()
        val bubble = newComposeView { SpeechBubble() }
        runCatching { wm.addView(bubble, bubbleParams) }.onSuccess { bubbleView = bubble }
        val body = newComposeView { DelBody() }
        runCatching { wm.addView(body, bodyParams) }.onSuccess {
            bodyView = body
            OverlayBus.focus.value?.let { onFocus(it) }
        }
    }

    private fun hide() {
        expanded.value = false
        flight?.cancel()
        listOf(bodyView, bubbleView, controlView).forEach { v -> v?.let { runCatching { wm.removeView(it) } } }
        bodyView = null
        bubbleView = null
        controlView = null
    }

    private fun newComposeView(content: @Composable () -> Unit) = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent(content)
    }

    private fun setTouchable(v: View?, p: WindowManager.LayoutParams, touchable: Boolean, base: Int) {
        v ?: return
        p.flags = if (touchable) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(v, p) }
    }

    // ---------------- positions & flight ----------------

    /** Del rests where you parked him, or just above the control button. */
    private fun homeSpot(): Pair<Int, Int> {
        parkedAt?.let { return clampBody(it.first, it.second) }
        val (w, h) = screenSize()
        val ctrlX = if (controlView != null) controlParams.x else w - dp(72)
        val ctrlY = if (controlView != null) controlParams.y else h - dp(200)
        return clampBody(ctrlX - dp(30), ctrlY - bodySize - dp(6))
    }

    private fun clampBody(x: Int, y: Int): Pair<Int, Int> {
        val (w, h) = screenSize()
        val kb = OverlayBus.keyboardTop.value
        val maxY = (kb ?: h) - bodySize - dp(8)
        return x.coerceIn(-dp(12), w - bodySize + dp(12)) to y.coerceIn(dp(90), maxY.coerceAtLeast(dp(90)))
    }

    /** Keeps the speech bubble just above Del (or below him near the top of the screen). */
    private fun placeBubble() {
        val (w, _) = screenSize()
        bubbleParams.x = (bodyParams.x + bodySize / 2 - bubbleW / 2).coerceIn(dp(4), w - bubbleW - dp(4))
        val above = bodyParams.y - bubbleH + dp(10)
        bubbleParams.y = if (above < dp(40)) bodyParams.y + bodySize - dp(8) else above
        bubbleView?.let { runCatching { wm.updateViewLayout(it, bubbleParams) } }
    }

    private fun moveBodyTo(x: Int, y: Int) {
        bodyParams.x = x
        bodyParams.y = y
        bodyView?.let { runCatching { wm.updateViewLayout(it, bodyParams) } }
        placeBubble()
    }

    private fun onFocus(f: FocusPoint?) {
        if (f == null) {
            pointAngle.value = null
            val (x, y) = homeSpot()
            flyTo(x, y)
            return
        }
        val (w, h) = screenSize()
        val gap = dp(92)
        val (cx, cy) = if (f.kind == "launch") {
            w / 2 to (h * 0.42f).toInt()
        } else {
            (if (f.x < w / 2) f.x + gap else f.x - gap) to (if (f.y > h * 0.6f) f.y - gap else f.y + gap)
        }
        val (x, y) = clampBody(cx - bodySize / 2, cy - bodySize / 2)
        pointAngle.value = if (f.kind == "launch") null else {
            Math.toDegrees(atan2((f.y - (y + bodySize / 2)).toDouble(), (f.x - (x + bodySize / 2)).toDouble())).toFloat()
        }
        flyTo(x, y)
    }

    /** Glides Del to (x, y) with a bouncy overshoot, leaning into the motion. */
    private fun flyTo(x: Int, y: Int, durationMs: Long = 540L, bouncy: Boolean = true) {
        bodyView ?: return
        flight?.cancel()
        val startX = bodyParams.x
        val startY = bodyParams.y
        if (abs(startX - x) < 4 && abs(startY - y) < 4) return
        val direction = (x - startX).toFloat()
        flight = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = if (bouncy) OvershootInterpolator(1.25f) else DecelerateInterpolator(2f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                moveBodyTo((startX + (x - startX) * f).toInt(), (startY + (y - startY) * f).toInt())
                lean.value = (direction / dp(10)).coerceIn(-18f, 18f) * (1f - a.animatedFraction)
            }
            start()
        }
    }

    // ---------------- Del's feelings ----------------

    private fun react(line: String, emotion: DelEmotion, holdMs: Long = 2600L) {
        reactionJob?.cancel()
        reactionLine.value = line
        reactionEmotion.value = emotion
        reactionJob = scope.launch {
            delay(holdMs)
            reactionLine.value = ""
            reactionEmotion.value = null
        }
    }

    private fun onTapDel() {
        if (OverlayBus.state.value.mood == DelamainAvatarState.SPEAKING) {
            // Tapping Del while he talks = "shh".
            OverlayBus.commands.tryEmit(OverlayCommand.Hush)
            react(HUSH_LINES.random(), DelEmotion.SURPRISED, 1800)
            return
        }
        react(TAP_LINES.random(), listOf(DelEmotion.LOVE, DelEmotion.HAPPY, DelEmotion.EXCITED).random())
        // A happy little hop.
        val (x, y) = bodyParams.x to bodyParams.y
        flight?.cancel()
        flight = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 420
            addUpdateListener { a -> moveBodyTo(x, y - (dp(22) * (a.animatedValue as Float)).toInt()) }
            start()
        }
    }

    private fun onDragDel(dx: Float, dy: Float) {
        flight?.cancel()
        moveBodyTo(bodyParams.x + dx.toInt(), bodyParams.y + dy.toInt())
        lean.value = (dx / 2f).coerceIn(-25f, 25f)
    }

    /** You let go of Del: he slides a little further, spins if tossed hard, and stays put. */
    private fun onDropDel(vx: Float, vy: Float) {
        val speed = hypot(vx, vy)
        val (tx, ty) = clampBody(bodyParams.x + (vx * 0.12f).toInt(), bodyParams.y + (vy * 0.12f).toInt())
        parkedAt = tx to ty
        val tossed = speed > dp(1400)
        val startX = bodyParams.x
        val startY = bodyParams.y
        flight?.cancel()
        flight = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (tossed) 700 else 320
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                moveBodyTo((startX + (tx - startX) * f).toInt(), (startY + (ty - startY) * f).toInt())
                lean.value = if (tossed) 360f * f * (if (vx >= 0) 1 else -1) else lean.value * (1f - f)
            }
            start()
        }
        if (tossed) react(TOSS_LINES.random(), DelEmotion.SURPRISED, 3000)
        else react(PUSH_LINES.random(), listOf(DelEmotion.CURIOUS, DelEmotion.HAPPY, DelEmotion.SURPRISED).random())
    }

    /** The keyboard came up: get off it (with an apology) and lift the control button above it. */
    private fun onKeyboard(top: Int?) {
        val control = controlView
        if (top == null) {
            // Keyboard gone: bring the control button back where it was.
            control?.visibility = android.view.View.VISIBLE
            controlBeforeKeyboard = null
            if (bodyView != null && OverlayBus.focus.value == null) homeSpot().let { (x, y) -> flyTo(x, y) }
            return
        }
        // While you type, the control button steps away entirely so it never sits on an input box or Send button.
        control?.visibility = android.view.View.GONE
        if (bodyView != null && bodyParams.y + bodySize > dp(140)) {
            val (w, _) = screenSize()
            // Float up to the top corner, out of the way of the text you're typing and the app's buttons.
            val x = if (bodyParams.x > w / 2) w - bodySize - dp(8) else dp(8)
            flyTo(x, dp(56), 620L)
            react(KEYBOARD_LINES.random(), DelEmotion.SAD, 2800)
        }
    }

    // ---------------- Del (body + bubble) ----------------

    @Composable
    private fun DelBody() {
        val st by OverlayBus.state.collectAsState()
        val leanNow by lean
        val angle by pointAngle
        val reaction by reactionEmotion
        val tint = moodColor(st.mood)
        val touch = Modifier
            .pointerInput(Unit) { detectTapGestures(onTap = { onTapDel() }) }
            .pointerInput(Unit) {
                var lastDx = 0f
                var lastDy = 0f
                var lastTime = 0L
                var vx = 0f
                var vy = 0f
                detectDragGestures(
                    onDragStart = { lastTime = System.nanoTime(); react("Whoa—!", DelEmotion.SURPRISED, 10_000) },
                    onDragEnd = { onDropDel(vx, vy) },
                    onDragCancel = { onDropDel(0f, 0f) }
                ) { change, d ->
                    change.consume()
                    val now = System.nanoTime()
                    val dt = ((now - lastTime) / 1e9f).coerceAtLeast(0.001f)
                    vx = d.x / dt
                    vy = d.y / dt
                    lastTime = now
                    lastDx = d.x
                    lastDy = d.y
                    onDragDel(d.x, d.y)
                }
            }

        Box(
            contentAlignment = Alignment.Center,
            modifier = touch
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    angle?.let { deg ->
                        val rad = Math.toRadians(deg.toDouble())
                        val c = center
                        val r = size.minDimension / 2f
                        val tip = Offset((c.x + cos(rad) * r).toFloat(), (c.y + sin(rad) * r).toFloat())
                        val back = r - 16f
                        val side = Math.toRadians(14.0)
                        val p = Path().apply {
                            moveTo(tip.x, tip.y)
                            lineTo((c.x + cos(rad + side) * back).toFloat(), (c.y + sin(rad + side) * back).toFloat())
                            lineTo((c.x + cos(rad - side) * back).toFloat(), (c.y + sin(rad - side) * back).toFloat())
                            close()
                        }
                        drawPath(p, tint)
                    }
                }
        ) {
            DelMascot(
                state = if (reaction != null) DelamainAvatarState.IDLE else st.mood,
                emotion = reaction ?: st.emotion,
                audioAmplitude = st.amplitude,
                lean = leanNow,
                modifier = Modifier.size(96.dp)
            )
            com.delamain.ops.ui.EmojiPopView(Modifier.align(Alignment.TopEnd), size = 38.dp)
        }
    }

    @Composable
    private fun SpeechBubble() {
        val st by OverlayBus.state.collectAsState()
        val reactLine by reactionLine
        val tint = moodColor(st.mood)

        var shownReply by remember { mutableStateOf("") }
        val replyWhenShown = remember { st.lastReply } // don't replay an old reply when Del first appears
        LaunchedEffect(st.lastReply) {
            if (st.lastReply.isNotBlank() && st.lastReply != replyWhenShown) {
                shownReply = st.lastReply
                delay(8000)
                shownReply = ""
            }
        }
        val speech = when {
            reactLine.isNotBlank() -> reactLine
            st.isBusy && !st.liveStep.isNullOrBlank() -> shortLine(st.liveStep.orEmpty())
            !st.isBusy && ScreenFeed.sharing.value -> "👁 Watching with you"
            !st.isBusy -> shownReply
            else -> ""
        }.replace(Regex("[*_`#]"), "").trim()
        val alpha by animateFloatAsState(if (speech.isNotBlank()) 1f else 0f, tween(200), label = "bubble")

        Box(contentAlignment = Alignment.BottomCenter, modifier = Modifier.fillMaxSize().alpha(alpha)) {
            if (speech.isNotBlank()) {
                Text(
                    text = speech,
                    color = Color(0xFFEAF6FF),
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    maxLines = 3,
                    modifier = Modifier
                        .widthIn(max = 212.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xEE111726))
                        .border(1.dp, tint.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }

    // ---------------- control button ----------------

    private fun setExpanded(open: Boolean) {
        expanded.value = open
        keepControlOnScreen()
    }

    private fun keepControlOnScreen() {
        val v = controlView ?: return
        val (w, h) = screenSize()
        val bottomLimit = (OverlayBus.keyboardTop.value ?: h) - v.height - dp(12)
        val nx = controlParams.x.coerceIn(dp(4), (w - v.width - dp(4)).coerceAtLeast(dp(4)))
        val ny = controlParams.y.coerceIn(dp(40), bottomLimit.coerceAtLeast(dp(40)))
        if (nx != controlParams.x || ny != controlParams.y) {
            controlParams.x = nx
            controlParams.y = ny
            runCatching { wm.updateViewLayout(v, controlParams) }
        }
    }

    private fun moveControlBy(dx: Float, dy: Float) {
        val v = controlView ?: return
        val (w, h) = screenSize()
        controlParams.x = (controlParams.x + dx.toInt()).coerceIn(0, (w - v.width).coerceAtLeast(0))
        controlParams.y = (controlParams.y + dy.toInt()).coerceIn((h * 0.4f).toInt(), (h - v.height - dp(16)).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(v, controlParams) }
    }

    private fun snapControl() {
        val v = controlView ?: return
        val (w, _) = screenSize()
        controlParams.x = if (controlParams.x + v.width / 2 < w / 2) dp(10) else w - v.width - dp(10)
        runCatching { wm.updateViewLayout(v, controlParams) }
        if (OverlayBus.focus.value == null && parkedAt == null) homeSpot().let { (x, y) -> flyTo(x, y, 380L) }
    }

    private fun openApp() {
        setExpanded(false)
        service.startActivity(
            Intent(service, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
    }

    /** Opens Delamain's own pop-up text box, so the keyboard types to Del and not the app underneath. */
    private fun openTyping() {
        setExpanded(false)
        service.startActivity(
            Intent(service, QuickInputActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }

    @Composable
    private fun ControlButton() {
        val st by OverlayBus.state.collectAsState()
        val isOpen by expanded
        val tint = moodColor(st.mood)
        val drag = Modifier.pointerInput(Unit) {
            detectDragGestures(onDragEnd = { if (!expanded.value) snapControl() }) { change, d ->
                change.consume()
                moveControlBy(d.x, d.y)
            }
        }
        val listening = st.liveConversation || st.mood == DelamainAvatarState.LISTENING
        if (!isOpen) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = drag
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0xEE0B1020))
                    .border(if (listening) 2.5.dp else 1.5.dp, if (listening) tint else Color(0x66FFFFFF), CircleShape)
                    .clickable { setExpanded(true) }
            ) {
                Icon(
                    imageVector = if (listening) Icons.Default.Mic else Icons.Default.Keyboard,
                    contentDescription = "Open Del controls",
                    tint = if (listening) tint else Color(0xFFEAF6FF),
                    modifier = Modifier.size(24.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .width(260.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xF20B1020))
                    .border(1.dp, tint.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                    .padding(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = drag.fillMaxWidth()
                ) {
                    Text("Del", color = Color(0xFF8FA3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconChip(Icons.AutoMirrored.Filled.OpenInNew, "Open Delamain") { openApp() }
                    IconChip(Icons.Default.Remove, "Minimise") { setExpanded(false) }
                    IconChip(Icons.Default.Close, "Hide") {
                        dismissed.value = true
                        hide()
                    }
                }
                if (st.partialTranscript.isNotBlank()) {
                    Text(
                        "“${st.partialTranscript}”",
                        color = Color(0xFFEAF6FF),
                        fontSize = 13.sp,
                        maxLines = 2,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    BigButton(Icons.Default.Keyboard, if (st.isBusy) "Add details" else "Type", Modifier.weight(1f)) { openTyping() }
                    BigButton(
                        if (st.liveConversation) Icons.Default.Stop else Icons.Default.Mic,
                        if (st.liveConversation) "Stop mic" else "Talk",
                        Modifier.weight(1f),
                        highlight = if (listening) tint else null
                    ) { OverlayBus.commands.tryEmit(OverlayCommand.ToggleMic) }
                }
                val sharing by ScreenFeed.sharing.collectAsState()
                val tookOver by ScreenFeed.userTookOver.collectAsState()
                Spacer(modifier = Modifier.height(8.dp))
                BigButton(
                    Icons.Default.Visibility, if (sharing) "Stop sharing screen" else "Share screen", Modifier.fillMaxWidth(),
                    highlight = if (sharing) Color(0xFF00E5FF) else null
                ) { OverlayBus.commands.tryEmit(OverlayCommand.ToggleShare) }
                if (tookOver && st.isBusy) {
                    Spacer(modifier = Modifier.height(8.dp))
                    BigButton(Icons.Default.PlayArrow, "Del, go", Modifier.fillMaxWidth(), highlight = Color(0xFF00E676)) {
                        OverlayBus.commands.tryEmit(OverlayCommand.Resume)
                    }
                }
                if (st.isBusy) {
                    Spacer(modifier = Modifier.height(8.dp))
                    BigButton(Icons.Default.Stop, "Stop task", Modifier.fillMaxWidth(), highlight = Color(0xFFFFB300)) {
                        OverlayBus.commands.tryEmit(OverlayCommand.StopTask)
                    }
                }
            }
        }
    }

    @Composable
    private fun BigButton(icon: ImageVector, label: String, modifier: Modifier, highlight: Color? = null, onClick: () -> Unit) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .clip(RoundedCornerShape(18.dp))
                .background(highlight?.copy(alpha = 0.22f) ?: Color(0x1FFFFFFF))
                .clickable { onClick() }
                .padding(vertical = 12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = highlight ?: Color(0xFFEAF6FF), modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(label, color = highlight ?: Color(0xFFEAF6FF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    private fun IconChip(icon: ImageVector, label: String, onClick: () -> Unit) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0x1FFFFFFF))
                .clickable { onClick() }
        ) {
            Icon(icon, contentDescription = label, tint = Color(0xFFEAF6FF), modifier = Modifier.size(17.dp))
        }
    }

    // ---------------- tap ripple ----------------

    private fun showRipple(p: FocusPoint) {
        if (bodyView == null) return
        val size = dp(84)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = p.x - size / 2
            y = p.y - size / 2
        }
        val color = moodColor(OverlayBus.state.value.mood)
        val ripple = newComposeView { Ripple(color) }
        runCatching { wm.addView(ripple, lp) }.onSuccess {
            ripple.postDelayed({ runCatching { wm.removeView(ripple) } }, 650)
        }
    }

    @Composable
    private fun Ripple(color: Color) {
        val progress = remember { Animatable(0f) }
        LaunchedEffect(Unit) { progress.animateTo(1f, tween(600)) }
        Canvas(modifier = Modifier.size(84.dp)) {
            val p = progress.value
            val r = size.minDimension / 2f
            drawCircle(color.copy(alpha = (1f - p) * 0.9f), radius = r * (0.25f + 0.75f * p), style = Stroke(width = 6f * (1f - p) + 2f))
            drawCircle(color.copy(alpha = (1f - p) * 0.35f), radius = r * 0.25f * (1f - p) + 4f)
        }
    }

    /** Minimal lifecycle so Compose can run inside service windows. */
    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

        fun start() {
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    companion object {
        /** How long Del stays around after a task, so you can follow up. */
        private const val LINGER_MS = 10 * 60 * 1000L

        private const val NOT_FOCUSABLE_BASE =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        private const val CONTROL_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        private val KEYBOARD_LINES = listOf(
            "Oops! Beep-boop, scooting off your keys!",
            "Sorry! Didn't mean to sit on your keyboard.",
            "Whoops, making room. Type away!",
            "Pardon my circuits, moving over!",
            "My bad! I'll float up here."
        )
        private val TAP_LINES = listOf(
            "Hehe, that tickles!",
            "Boop! You found my button.",
            "Hi! Need something?",
            "Beep? Beep beep!",
            "*happy robot noises*"
        )
        private val HUSH_LINES = listOf("Oops, zipping it!", "Shh, got it.", "Okay, quiet mode.", "Mm-hm, listening.")
        private val PUSH_LINES = listOf(
            "Okay okay, I'll hang out here!",
            "New spot unlocked!",
            "Hey! …Fine, it's a nice view.",
            "Scooting!",
            "Got it, out of your way."
        )
        private val TOSS_LINES = listOf(
            "Wheeeee!",
            "Whoa, I'm dizzy…",
            "Was that a robot toss?!",
            "Zoom! Okay, I landed."
        )
    }
}

/** Del's speech bubble shows one short line: the first sentence, cut at ~70 characters. */
private fun shortLine(text: String): String {
    val first = text.trim().split(Regex("(?<=[.!?])\\s+")).firstOrNull().orEmpty()
    return if (first.length <= 70) first else first.take(68).substringBeforeLast(' ') + "…"
}
