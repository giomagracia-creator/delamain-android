package com.delamain.ops.bridge

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.ui.DelMascot
import com.delamain.ops.ui.moodColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Two floating windows drawn by the accessibility service over other apps:
 *
 *  - Del: just the mascot (no background), with his own speech bubble. He flies next to whatever he's
 *    about to tap or type, points at it, and shows his mood. He can't be touched, so he never blocks anything.
 *  - Control button: stays in thumb reach. Tap it for a panel with a text box, mic, send, stop,
 *    open-app and hide. It never shows Del's replies; Del says those himself.
 *
 * Both step aside while Del takes a screenshot or touches the screen.
 */
class DelOverlay(private val service: AccessibilityService) {

    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val owner = OverlayLifecycleOwner()

    private var mascotView: ComposeView? = null
    private var controlView: ComposeView? = null
    private val expanded = mutableStateOf(false)
    private val dismissed = mutableStateOf(false)

    // Del's window has a fixed size so moving it never makes him jump.
    private val mascotW get() = dp(220)
    private val mascotH get() = dp(176)
    /** Where Del's body centre sits inside his window. */
    private val bodyCx get() = dp(110)
    private val bodyCy get() = dp(124)

    private val mascotParams = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private val controlParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        COLLAPSED_FLAGS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private var flight: ValueAnimator? = null
    private val lean = mutableStateOf(0f)
    /** Degrees (0 = right) from Del toward the spot he's about to touch; null when not pointing. */
    private val pointAngle = mutableStateOf<Float?>(null)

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
                mascotView?.visibility = vis
                controlView?.visibility = vis
                setControlTouchable(!suppressed)
            }
        }
        scope.launch {
            OverlayBus.focus.collect { f -> if (mascotView != null) onFocus(f) }
        }
        scope.launch { OverlayBus.tapFx.collect { p -> showRipple(p) } }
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

        // Control button: bottom-right, in thumb reach.
        controlParams.x = w - dp(72)
        controlParams.y = h - dp(200)
        val control = newComposeView { ControlButton() }
        runCatching { wm.addView(control, controlParams) }.onSuccess {
            controlView = control
            control.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> keepControlOnScreen() }
        }

        // Del: resting just above the control button.
        mascotParams.width = mascotW
        mascotParams.height = mascotH
        val (hx, hy) = homeSpot()
        mascotParams.x = hx
        mascotParams.y = hy
        val mascot = newComposeView { FlyingDel() }
        runCatching { wm.addView(mascot, mascotParams) }.onSuccess {
            mascotView = mascot
            OverlayBus.focus.value?.let { onFocus(it) }
        }
    }

    private fun hide() {
        expanded.value = false
        flight?.cancel()
        listOf(mascotView, controlView).forEach { v -> v?.let { runCatching { wm.removeView(it) } } }
        mascotView = null
        controlView = null
    }

    private fun newComposeView(content: @Composable () -> Unit) = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent(content)
    }

    // ---------------- Del's flight ----------------

    /** Del rests just above the control button. */
    private fun homeSpot(): Pair<Int, Int> {
        val (w, h) = screenSize()
        val ctrlX = if (controlView != null) controlParams.x else w - dp(72)
        val ctrlY = if (controlView != null) controlParams.y else h - dp(200)
        val bodyX = (ctrlX + dp(28) - dp(36)).coerceIn(dp(50), w - dp(50))
        val bodyY = (ctrlY - dp(56)).coerceIn(dp(140), h - dp(60))
        return clampMascot(bodyX - bodyCx, bodyY - bodyCy)
    }

    private fun clampMascot(x: Int, y: Int): Pair<Int, Int> {
        val (w, h) = screenSize()
        // The empty margins of Del's window may hang off-screen, but his body stays visible.
        return x.coerceIn(-bodyCx + dp(40), w - bodyCx - dp(40)) to y.coerceIn(-bodyCy + dp(60), h - bodyCy - dp(50))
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
        val (bodyX, bodyY) = if (f.kind == "launch") {
            w / 2 to (h * 0.45f).toInt()
        } else {
            val bx = if (f.x < w / 2) f.x + gap else f.x - gap
            val by = if (f.y > h * 0.65f) f.y - gap else f.y + gap
            bx to by
        }
        val (x, y) = clampMascot(bodyX - bodyCx, bodyY - bodyCy)
        pointAngle.value = if (f.kind == "launch") null else {
            val cx = x + bodyCx
            val cy = y + bodyCy
            Math.toDegrees(atan2((f.y - cy).toDouble(), (f.x - cx).toDouble())).toFloat()
        }
        flyTo(x, y)
    }

    /** Glides Del's window to (x, y) with a bouncy overshoot, leaning into the motion. */
    private fun flyTo(x: Int, y: Int, durationMs: Long = 540L) {
        val v = mascotView ?: return
        flight?.cancel()
        val startX = mascotParams.x
        val startY = mascotParams.y
        if (abs(startX - x) < 4 && abs(startY - y) < 4) return
        val direction = (x - startX).toFloat()
        flight = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = OvershootInterpolator(1.25f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                mascotParams.x = (startX + (x - startX) * f).toInt()
                mascotParams.y = (startY + (y - startY) * f).toInt()
                lean.value = (direction / dp(10)).coerceIn(-18f, 18f) * (1f - a.animatedFraction)
                runCatching { wm.updateViewLayout(v, mascotParams) }
            }
            start()
        }
    }

    @Composable
    private fun FlyingDel() {
        val st by OverlayBus.state.collectAsState()
        val leanNow by lean
        val angle by pointAngle
        val tint = moodColor(st.mood)

        // What Del says: the current step while working, then his reply for a few seconds.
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
            st.isBusy && !st.liveStep.isNullOrBlank() -> st.liveStep.orEmpty()
            !st.isBusy -> shownReply
            else -> ""
        }.replace(Regex("[*_`#]"), "").trim()
        val bubbleAlpha by animateFloatAsState(if (speech.isNotBlank()) 1f else 0f, tween(220), label = "bubble")

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.size(220.dp, 176.dp)
        ) {
            // Speech bubble, in a fixed slot above Del so the window never changes size.
            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .height(72.dp)
                    .fillMaxWidth()
                    .alpha(bubbleAlpha)
            ) {
                if (speech.isNotBlank()) {
                    Text(
                        text = speech,
                        color = Color(0xFFEAF6FF),
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        maxLines = 3,
                        modifier = Modifier
                            .widthIn(max = 210.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xEE111726))
                            .border(1.dp, tint.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            // Del himself, no background, with a pointer aimed at the spot he's about to touch.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(104.dp)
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
                    state = st.mood,
                    emotion = st.emotion,
                    audioAmplitude = st.amplitude,
                    lean = leanNow,
                    modifier = Modifier.size(96.dp)
                )
            }
        }
    }

    // ---------------- control button ----------------

    private fun setControlTouchable(touchable: Boolean) {
        val v = controlView ?: return
        val base = if (expanded.value) EXPANDED_FLAGS else COLLAPSED_FLAGS
        controlParams.flags = if (touchable) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(v, controlParams) }
    }

    private fun setExpanded(open: Boolean) {
        expanded.value = open
        setControlTouchable(!OverlayBus.suppressed.value)
        keepControlOnScreen()
    }

    /** Keeps the control (especially the bigger open panel) fully on screen. */
    private fun keepControlOnScreen() {
        val v = controlView ?: return
        val (w, h) = screenSize()
        val nx = controlParams.x.coerceIn(dp(4), (w - v.width - dp(4)).coerceAtLeast(dp(4)))
        val ny = controlParams.y.coerceIn(dp(40), (h - v.height - dp(24)).coerceAtLeast(dp(40)))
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
        // Stay in the lower part of the screen, within thumb reach.
        controlParams.y = (controlParams.y + dy.toInt()).coerceIn((h * 0.4f).toInt(), (h - v.height - dp(16)).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(v, controlParams) }
    }

    private fun snapControl() {
        val v = controlView ?: return
        val (w, _) = screenSize()
        controlParams.x = if (controlParams.x + v.width / 2 < w / 2) dp(10) else w - v.width - dp(10)
        runCatching { wm.updateViewLayout(v, controlParams) }
        if (OverlayBus.focus.value == null) homeSpot().let { (x, y) -> flyTo(x, y, 380L) }
    }

    private fun openApp() {
        setExpanded(false)
        service.startActivity(
            Intent(service, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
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
        if (!isOpen) {
            val listening = st.liveConversation || st.mood == DelamainAvatarState.LISTENING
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
            ControlPanel(st, tint, drag)
        }
    }

    @Composable
    private fun ControlPanel(st: OverlaySnapshot, tint: Color, drag: Modifier) {
        var draft by remember { mutableStateOf("") }
        Column(
            modifier = Modifier
                .width(300.dp)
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
                Text("Del controls", color = Color(0xFF8FA3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (st.isBusy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x33FFB300))
                            .clickable { OverlayBus.commands.tryEmit(OverlayCommand.StopTask) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Stop, null, tint = Color(0xFFFFB300), modifier = Modifier.size(14.dp))
                        Text(" Stop", color = Color(0xFFFFB300), fontSize = 12.sp)
                    }
                }
                IconChip(Icons.AutoMirrored.Filled.OpenInNew, "Open Delamain") { openApp() }
                IconChip(Icons.Default.Remove, "Minimise") { setExpanded(false) }
                IconChip(Icons.Default.Close, "Hide") {
                    dismissed.value = true
                    hide()
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF111726))
                    .padding(2.dp)
            ) {
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            when {
                                st.partialTranscript.isNotBlank() -> "“${st.partialTranscript}”"
                                st.liveConversation -> "Listening — just talk"
                                st.isBusy -> "Add details for Del…"
                                else -> "Tell Del something…"
                            },
                            fontSize = 13.sp,
                            color = Color(0xFF8FA3B8),
                            maxLines = 2
                        )
                    },
                    maxLines = 4,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = Color(0xFFEAF6FF),
                        unfocusedTextColor = Color(0xFFEAF6FF)
                    ),
                    modifier = Modifier.weight(1f)
                )
                IconChip(
                    if (st.liveConversation) Icons.Default.Stop else Icons.Default.Mic,
                    "Talk",
                    highlight = if (st.liveConversation) tint else null
                ) { OverlayBus.commands.tryEmit(OverlayCommand.ToggleMic) }
                IconChip(Icons.AutoMirrored.Filled.Send, "Send", enabled = draft.isNotBlank()) {
                    OverlayBus.commands.tryEmit(OverlayCommand.SendText(draft))
                    draft = ""
                }
            }
        }
    }

    @Composable
    private fun IconChip(
        icon: ImageVector,
        label: String,
        enabled: Boolean = true,
        highlight: Color? = null,
        onClick: () -> Unit
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(highlight?.copy(alpha = 0.25f) ?: Color(0x1FFFFFFF))
                .clickable(enabled = enabled) { onClick() }
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = when {
                    !enabled -> Color(0xFF55606E)
                    highlight != null -> highlight
                    else -> Color(0xFFEAF6FF)
                },
                modifier = Modifier.size(18.dp)
            )
        }
    }

    // ---------------- tap ripple ----------------

    /** A short expanding ring where Del touched the screen. */
    private fun showRipple(p: FocusPoint) {
        if (mascotView == null) return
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

        private const val COLLAPSED_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        // Open panel: focusable so the text box can bring up the keyboard; touches outside still reach the app.
        private const val EXPANDED_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }
}
