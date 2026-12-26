package com.delamain.ops.bridge

import com.delamain.ops.data.DelEmotion
import com.delamain.ops.data.DelamainAvatarState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicInteger

/** What the floating Del bubble shows. */
data class OverlaySnapshot(
    val mood: DelamainAvatarState = DelamainAvatarState.IDLE,
    val emotion: DelEmotion = DelEmotion.NEUTRAL,
    val amplitude: Float = 0f,
    val liveStep: String? = null,
    val partialTranscript: String = "",
    val lastReply: String = "",
    val isBusy: Boolean = false,
    val liveConversation: Boolean = false
)

/** A spot on screen Del is about to act on (real screen pixels). */
data class FocusPoint(val x: Int, val y: Int, val kind: String, val stamp: Long = System.nanoTime())

/** Things you can do from the floating bubble. */
sealed interface OverlayCommand {
    data class SendText(val text: String) : OverlayCommand
    data object ToggleMic : OverlayCommand
    data object StopTask : OverlayCommand
    /** Stop talking right now. */
    data object Hush : OverlayCommand
    /** Hand control back to Del after you took over. */
    data object Resume : OverlayCommand
    /** Live screen sharing on/off. */
    data object ToggleShare : OverlayCommand
}

/**
 * Connects the chat (view model) and the floating bubble (drawn by the accessibility service).
 */
object OverlayBus {
    /** Short heads-ups for the user (watched notifications, routine results). Collected by the view model. */
    val nudges = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** True while the main screen's view model is alive and can run requests. */
    @Volatile var brainAlive: Boolean = false

    /** Only one view model handles commands (so a routine can't run twice). */
    @Volatile var brainOwner: Int = 0

    val state = MutableStateFlow(OverlaySnapshot())
    val commands = MutableSharedFlow<OverlayCommand>(extraBufferCapacity = 8)

    /** Where Del should fly to next (null = go home to the corner). */
    val focus = MutableStateFlow<FocusPoint?>(null)

    /** A ripple to draw where Del just touched. */
    val tapFx = MutableSharedFlow<FocusPoint>(extraBufferCapacity = 4)

    /** Top edge (screen pixels) of the on-screen keyboard, or null when no keyboard is showing. */
    val keyboardTop = MutableStateFlow<Int?>(null)

    /** True while the Delamain app itself is on screen; the bubble stays hidden then. */
    val appVisible = MutableStateFlow(false)

    /** Time of the last task or conversation, so the bubble lingers a while afterwards. */
    val lastActivityAt = MutableStateFlow(0L)

    /** True while Del is taking a screenshot or touching the screen; the bubble steps aside. */
    val suppressed = MutableStateFlow(false)
    private val suppressCount = AtomicInteger(0)

    /** Hides the bubble while [block] runs (nesting-safe), giving the screen a moment to redraw first. */
    suspend fun <T> withBubbleHidden(block: suspend () -> T): T {
        if (suppressCount.incrementAndGet() == 1) {
            suppressed.value = true
            delay(120)
        }
        try {
            return block()
        } finally {
            if (suppressCount.decrementAndGet() == 0) suppressed.value = false
        }
    }
}
