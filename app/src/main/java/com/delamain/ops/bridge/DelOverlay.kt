package com.delamain.ops.bridge

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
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
import com.delamain.ops.ui.moodLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating Del: a draggable mascot bubble drawn over other apps by the accessibility service.
 * Tap it for a mini chat. It hides itself while Del screenshots or touches the screen.
 */
class DelOverlay(private val service: AccessibilityService) {

    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var view: ComposeView? = null
    private val owner = OverlayLifecycleOwner()
    private val expanded = mutableStateOf(false)
    private val dismissed = mutableStateOf(false)

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        COLLAPSED_FLAGS,
        PixelFormat.TRANSLUCENT
    ).apply {
        // Absolute positioning so Del can fly anywhere; "home" is the bottom-right thumb corner.
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
    }

    /** Del's resting spot (top-left of the bubble window). Updated when you drag it. */
    private var homeX = -1
    private var homeY = -1
    private var flight: android.animation.ValueAnimator? = null
    private val lean = mutableStateOf(0f)
    /** Angle (degrees, 0 = right) from Del toward the spot it's about to touch; null when not pointing. */
    private val pointAngle = mutableStateOf<Float?>(null)

    private fun screenSize(): Pair<Int, Int> {
        val b = runCatching { wm.currentWindowMetrics.bounds }.getOrNull()
        val m = service.resources.displayMetrics
        return (b?.width() ?: m.widthPixels) to (b?.height() ?: m.heightPixels)
    }

    private fun ensureHome(v: View) {
        if (homeX >= 0) return
        val (w, h) = screenSize()
        homeX = (w - v.width.coerceAtLeast(dp(72)) - dp(12)).coerceAtLeast(0)
        homeY = (h - v.height.coerceAtLeast(dp(72)) - dp(140)).coerceAtLeast(0)
    }

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).toInt()

    fun start() {
        owner.start()
        watchFocus()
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
                view?.visibility = if (suppressed) View.INVISIBLE else View.VISIBLE
                setTouchable(!suppressed)
            }
        }
    }

    private fun watchFocus() {
        scope.launch {
            OverlayBus.focus.collect { f ->
                val v = view ?: return@collect
                if (expanded.value) return@collect
                ensureHome(v)
                if (f == null) {
                    pointAngle.value = null
                    flyTo(homeX, homeY)
                } else {
                    val (x, y) = spotNear(f)
                    // Point from where Del will land toward the target.
                    val cx = x + v.width / 2f
                    val cy = y + v.height / 2f
                    pointAngle.value = if (f.kind == "launch") null
                    else Math.toDegrees(kotlin.math.atan2((f.y - cy).toDouble(), (f.x - cx).toDouble())).toFloat()
                    flyTo(x, y)
                }
            }
        }
        scope.launch {
            OverlayBus.tapFx.collect { p -> showRipple(p) }
        }
    }

    /** A short expanding ring where Del touched the screen. */
    private fun showRipple(p: FocusPoint) {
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
        val ripple = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent { Ripple(moodColor(OverlayBus.state.value.mood)) }
        }
        runCatching { wm.addView(ripple, lp) }.onSuccess {
            ripple.postDelayed({ runCatching { wm.removeView(ripple) } }, 650)
        }
    }

    @Composable
    private fun Ripple(color: Color) {
        val progress = remember { androidx.compose.animation.core.Animatable(0f) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            progress.animateTo(1f, androidx.compose.animation.core.tween(600))
        }
        androidx.compose.foundation.Canvas(modifier = Modifier.size(84.dp)) {
            val p = progress.value
            val r = size.minDimension / 2f
            drawCircle(color.copy(alpha = (1f - p) * 0.9f), radius = r * (0.25f + 0.75f * p), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 6f * (1f - p) + 2f))
            drawCircle(color.copy(alpha = (1f - p) * 0.35f), radius = r * 0.25f * (1f - p) + 4f)
        }
    }

    fun stop() {
        flight?.cancel()
        hide()
        scope.cancel()
        owner.destroy()
    }

    private fun show() {
        if (view != null) return
        val composeView = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent { Bubble() }
        }
        if (homeX < 0) {
            val (w, h) = screenSize()
            params.x = w - dp(84)
            params.y = h - dp(212)
        }
        runCatching { wm.addView(composeView, params) }.onSuccess { v ->
            view = composeView
            composeView.post {
                ensureHome(composeView)
                if (OverlayBus.focus.value == null) flyTo(homeX, homeY)
            }
        }
    }

    /** Glides the bubble window to (x, y) with a bouncy overshoot, leaning into the motion. */
    private fun flyTo(x: Int, y: Int, durationMs: Long = 520L) {
        val v = view ?: return
        flight?.cancel()
        val startX = params.x
        val startY = params.y
        if (abs(startX - x) < 4 && abs(startY - y) < 4) return
        val direction = (x - startX).toFloat()
        flight = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = android.view.animation.OvershootInterpolator(1.15f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                params.x = (startX + (x - startX) * f).toInt()
                params.y = (startY + (y - startY) * f).toInt()
                // Lean forward while moving, settle upright as it lands.
                lean.value = (direction / dp(12)).coerceIn(-16f, 16f) * (1f - a.animatedFraction)
                runCatching { wm.updateViewLayout(v, params) }
            }
            start()
        }
    }

    /** Picks a spot near (but not covering) the target, preferring below-left/below-right, kept on screen. */
    private fun spotNear(target: FocusPoint): Pair<Int, Int> {
        val v = view ?: return homeX to homeY
        val (w, h) = screenSize()
        val bw = v.width.coerceAtLeast(dp(72))
        val bh = v.height.coerceAtLeast(dp(72))
        val gap = dp(64)
        val toRight = target.x < w / 2
        var x = if (toRight) target.x + gap else target.x - gap - bw
        var y = if (target.y > h * 0.7f) target.y - gap - bh else target.y + gap
        if (target.kind == "launch") {
            x = (w - bw) / 2
            y = (h * 0.42f).toInt()
        }
        x = x.coerceIn(dp(4), (w - bw - dp(4)).coerceAtLeast(dp(4)))
        y = y.coerceIn(dp(40), (h - bh - dp(40)).coerceAtLeast(dp(40)))
        return x to y
    }

    private fun hide() {
        expanded.value = false
        view?.let { v -> runCatching { wm.removeView(v) } }
        view = null
    }

    private fun setTouchable(touchable: Boolean) {
        val v = view ?: return
        val base = if (expanded.value) EXPANDED_FLAGS else COLLAPSED_FLAGS
        params.flags = if (touchable) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(v, params) }
    }

    private fun setExpanded(open: Boolean) {
        expanded.value = open
        setTouchable(!OverlayBus.suppressed.value)
    }

    private fun moveBy(dx: Float, dy: Float) {
        val v = view ?: return
        flight?.cancel()
        val (w, h) = screenSize()
        params.x = (params.x + dx.toInt()).coerceIn(0, (w - v.width).coerceAtLeast(0))
        // Keep Del's home in the lower part of the screen, where a thumb can reach.
        params.y = (params.y + dy.toInt()).coerceIn((h * 0.4f).toInt(), (h - v.height - dp(16)).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(v, params) }
    }

    /** After a drag, slide to whichever side edge is closer and make that the new home. */
    private fun snapToEdge() {
        val v = view ?: return
        val (w, _) = screenSize()
        val center = params.x + v.width / 2
        homeX = if (center < w / 2) dp(12) else (w - v.width - dp(12)).coerceAtLeast(0)
        homeY = params.y
        flyTo(homeX, homeY, 320L)
    }

    private fun openApp() {
        setExpanded(false)
        service.startActivity(
            Intent(service, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
    }

    @Composable
    private fun Bubble() {
        val st by OverlayBus.state.collectAsState()
        val isOpen by expanded
        val tint = moodColor(st.mood)
        val dragModifier = Modifier.pointerInput(Unit) {
            detectDragGestures(onDragEnd = { if (!expanded.value) snapToEdge() }) { change, drag ->
                change.consume()
                moveBy(drag.x, drag.y)
            }
        }

        if (!isOpen) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = dragModifier) {
                val line = st.partialTranscript.ifBlank { st.liveStep.orEmpty() }
                AnimatedVisibility(visible = line.isNotBlank()) {
                    Text(
                        text = line,
                        color = Color(0xFFEAF6FF),
                        fontSize = 12.sp,
                        maxLines = 2,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .widthIn(max = 220.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xE6111726))
                            .border(1.dp, tint.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                val leanNow by lean
                val angle by pointAngle
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .drawWithContent {
                            drawContent()
                            // A small glowing pointer on the rim, aimed at the spot Del is about to touch.
                            angle?.let { deg ->
                                val rad = Math.toRadians(deg.toDouble())
                                val r = size.minDimension / 2f
                                val c = center
                                val tip = androidx.compose.ui.geometry.Offset(
                                    (c.x + kotlin.math.cos(rad) * (r + 2f)).toFloat(),
                                    (c.y + kotlin.math.sin(rad) * (r + 2f)).toFloat()
                                )
                                val back = r - 12f
                                val side = Math.toRadians(16.0)
                                val p = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(tip.x, tip.y)
                                    lineTo((c.x + kotlin.math.cos(rad + side) * back).toFloat(), (c.y + kotlin.math.sin(rad + side) * back).toFloat())
                                    lineTo((c.x + kotlin.math.cos(rad - side) * back).toFloat(), (c.y + kotlin.math.sin(rad - side) * back).toFloat())
                                    close()
                                }
                                drawPath(p, tint)
                            }
                        }
                        .clip(CircleShape)
                        .background(Color(0xE60B1020))
                        .border(1.5.dp, tint.copy(alpha = 0.8f), CircleShape)
                        .clickable { setExpanded(true) }
                ) {
                    DelMascot(state = st.mood, emotion = st.emotion, audioAmplitude = st.amplitude, lean = leanNow, modifier = Modifier.size(66.dp))
                }
            }
        } else {
            MiniChat(st, tint, dragModifier)
        }
    }

    @Composable
    private fun MiniChat(st: OverlaySnapshot, tint: Color, dragModifier: Modifier) {
        var draft by remember { mutableStateOf("") }
        Column(
            modifier = Modifier
                .width(310.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF20B1020))
                .border(1.dp, tint.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                .padding(12.dp)
        ) {
            // Header: drag handle, mascot, mood, buttons.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = dragModifier) {
                DelMascot(state = st.mood, emotion = st.emotion, audioAmplitude = st.amplitude, modifier = Modifier.size(44.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(moodLabel(st.mood), color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconChip(Icons.AutoMirrored.Filled.OpenInNew, "Open Del") { openApp() }
                IconChip(Icons.Default.Remove, "Minimise") { setExpanded(false) }
                IconChip(Icons.Default.Close, "Hide") {
                    dismissed.value = true
                    hide()
                }
            }

            val line = st.partialTranscript.ifBlank { st.liveStep.orEmpty() }
            if (line.isNotBlank()) {
                Spacer(modifier = Modifier.padding(top = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(line, color = Color(0xFFEAF6FF), fontSize = 12.sp, maxLines = 2, modifier = Modifier.weight(1f))
                    if (st.isBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x33FFB300))
                                .clickable { OverlayBus.commands.tryEmit(OverlayCommand.StopTask) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Icon(Icons.Default.Stop, null, tint = Color(0xFFFFB300), modifier = Modifier.size(14.dp))
                            Text(" Stop", color = Color(0xFFFFB300), fontSize = 12.sp)
                        }
                    }
                }
            }

            if (st.lastReply.isNotBlank()) {
                Text(
                    text = st.lastReply,
                    color = Color(0xFFEAF6FF),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .heightIn(max = 170.dp)
                        .verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x14FFFFFF))
                        .padding(10.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF111726))
                    .padding(2.dp)
            ) {
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(if (st.liveConversation) "Live chat on — just talk" else "Tell Del more…", fontSize = 13.sp, color = Color(0xFF8FA3B8)) },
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
                IconChip(if (st.liveConversation) Icons.Default.Stop else Icons.Default.Mic, "Talk") {
                    OverlayBus.commands.tryEmit(OverlayCommand.ToggleMic)
                }
                IconChip(Icons.AutoMirrored.Filled.Send, "Send", enabled = draft.isNotBlank()) {
                    OverlayBus.commands.tryEmit(OverlayCommand.SendText(draft))
                    draft = ""
                }
            }
        }
    }

    @Composable
    private fun IconChip(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        label: String,
        enabled: Boolean = true,
        onClick: () -> Unit
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color(0x1FFFFFFF))
                .clickable(enabled = enabled) { onClick() }
        ) {
            Icon(icon, contentDescription = label, tint = if (enabled) Color(0xFFEAF6FF) else Color(0xFF55606E), modifier = Modifier.size(18.dp))
        }
    }

    /** Minimal lifecycle so Compose can run inside a service window. */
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
        /** How long the bubble stays around after Del finishes, so you can follow up. */
        private const val LINGER_MS = 10 * 60 * 1000L

        private const val COLLAPSED_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        // Expanded: focusable so the text box can bring up the keyboard; touches outside still reach the app.
        private const val EXPANDED_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }
}
