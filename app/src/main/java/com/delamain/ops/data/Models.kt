package com.delamain.ops.data

import kotlinx.serialization.Serializable

/** Del's emotional colouring, layered on top of what it's doing. */
enum class DelEmotion { NEUTRAL, HAPPY, EXCITED, SAD, LOVE, CURIOUS, SURPRISED }

enum class DelamainAvatarState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    APPROVAL_REQUIRED,
    /** Acting on the phone (tapping, typing, scrolling). */
    WORKING,
    /** Just finished a task. */
    HAPPY,
    /** Something failed or was blocked. */
    CONFUSED
}

enum class ActionTier(val label: String) {
    TIER_1_AUTO("Tier 1 - Auto"),
    TIER_2_CONFIRM("Tier 2 - Confirm Required"),
    TIER_3_BLOCKED("Tier 3 - Hard Blocked")
}

@Serializable
enum class ActionType {
    READ_RECENT_SMS,
    READ_CALL_LOG,
    SAVE_MEMORY,
    SEND_SMS,
    REPLY_NOTIFICATION,
    PLACE_CALL,
    OPEN_APP,
    TRIGGER_GROK_BOT,
    DRIVE_GROK_APP,
    INSTALL_PLAY_APP,
    UNINSTALL_APP,
    UI_TAP_TEXT,
    UI_TYPE_TEXT,
    READ_SCREEN,
    LOOK_AT_SCREEN,
    OPEN_LINK,
    DRAFT_MESSAGE,
    READ_APP_SKILL,
    READ_NOTIFICATIONS,
    LOG_FEEDBACK,
    SAVE_APP_SKILL,
    UI_TAP_ELEMENT,
    UI_TAP_POINT,
    UI_SWIPE,
    UI_SCROLL,
    UI_PRESS_BUTTON,
    UI_WAIT,
    UNKNOWN
}

@Serializable
data class ProposedAction(
    val id: String = java.util.UUID.randomUUID().toString(),
    val type: ActionType = ActionType.UNKNOWN,
    val target: String = "",
    val payload: String = "",
    val accountLabel: String = "",
    val reason: String = "",
    val notificationKey: String? = null,
    /** Claude tool_use id this action answers; empty for actions not created by a tool call. */
    val toolUseId: String = ""
)

data class EvaluatedAction(
    val action: ProposedAction,
    val tier: ActionTier,
    val policyReason: String
)

data class ChatMessage(
    val id: Long = 0L,
    val role: String,
    val content: String,
    /** Number of photos the user attached to this message (images themselves are not persisted). */
    val attachmentCount: Int = 0,
    /** Short record of the tools Del used to produce this reply (shown small, and fed back to Claude). */
    val actionSummary: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

data class MemoryNote(
    val id: Long = 0L,
    val category: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class IncomingMessageEvent(
    val id: Long = 0L,
    val sourceApp: String,
    val sender: String,
    val message: String,
    val notificationKey: String? = null,
    val canDirectReply: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

data class AuditEntry(
    val id: Long = 0L,
    val actionType: String,
    val tier: String,
    val target: String,
    val status: String,
    val detail: String,
    val timestamp: Long = System.currentTimeMillis()
)
