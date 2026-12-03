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
        // Anchored to the bottom-right corner, in easy one-handed thumb reach. x/y count from the right/bottom.
        gravity = Gravity.BOTTOM or Gravity.END
        x = dp(12)
        y = dp(110)
    }

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).toInt()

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
                view?.visibility = if (suppressed) View.INVISIBLE else View.VISIBLE
                setTouchable(!suppressed)
            }
        }
    }

    fun stop() {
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
        runCatching { wm.addView(composeView, params) }.onSuccess { view = composeView }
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
        val metrics = service.resources.displayMetrics
        // Gravity is bottom-right, so dragging right/down means smaller x/y.
        params.x = (params.x - dx.toInt()).coerceIn(0, (metrics.widthPixels - v.width).coerceAtLeast(0))
        // Keep Del in the lower part of the screen, where a thumb can reach.
        params.y = (params.y - dy.toInt()).coerceIn(dp(16), (metrics.heightPixels * 0.6f).toInt())
        runCatching { wm.updateViewLayout(v, params) }
    }

    /** After a drag, slide to whichever side edge is closer. */
    private fun snapToEdge() {
        val v = view ?: return
        val width = service.resources.displayMetrics.widthPixels
        val centerFromRight = params.x + v.width / 2
        params.x = if (centerFromRight < width / 2) dp(12) else (width - v.width - dp(12)).coerceAtLeast(0)
        runCatching { wm.updateViewLayout(v, params) }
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
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0xE60B1020))
                        .border(1.5.dp, tint.copy(alpha = 0.8f), CircleShape)
                        .clickable { setExpanded(true) }
                ) {
                    DelMascot(state = st.mood, emotion = st.emotion, audioAmplitude = st.amplitude, modifier = Modifier.size(66.dp))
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
