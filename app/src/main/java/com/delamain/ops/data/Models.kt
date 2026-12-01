package com.delamain.ops.data

import kotlinx.serialization.Serializable

enum class SubCore(
    val displayName: String,
    val shortCode: String,
    val specialty: String,
    val directModelId: String,
    val openRouterModelId: String
) {
    GEMINI(
        displayName = "Gemini",
        shortCode = "GEM",
        specialty = "Head of Operations lead brain, fast multimodal orchestration & planning",
        directModelId = "gemini-2.5-flash",
        openRouterModelId = "google/gemini-2.5-flash"
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        shortCode = "DSK",
        specialty = "Token-optimized heavy lifting, long summarization, coding & deep reasoning",
        directModelId = "deepseek-chat",
        openRouterModelId = "deepseek/deepseek-chat"
    ),
    GROK(
        displayName = "Grok",
        shortCode = "GRK",
        specialty = "Real-time news, X context & fast direct analysis",
        directModelId = "grok-3",
        openRouterModelId = "x-ai/grok-3"
    ),
    GROK_BOT(
        displayName = "Grok Bot",
        shortCode = "GBOT",
        specialty = "Custom Grok bot persona, webhook, or on-device Grok app automation",
        directModelId = "grok-3-mini",
        openRouterModelId = "x-ai/grok-3-mini"
    ),
    CLAUDE(
        displayName = "Claude",
        shortCode = "CLD",
        specialty = "High-nuance strategy, writing & complex architecture",
        directModelId = "claude-sonnet-4-20250514",
        openRouterModelId = "anthropic/claude-sonnet-4"
    ),
    CHATGPT(
        displayName = "ChatGPT",
        shortCode = "GPT",
        specialty = "General operations, structured drafts & multimodal ops",
        directModelId = "gpt-4o",
        openRouterModelId = "openai/gpt-4o"
    )
}

enum class OperationMode(val label: String) {
    AUTO_DELEGATE("Auto-Delegate"),
    COUNCIL("Council Consensus"),
    DIRECT_GEMINI("Gemini Brain"),
    DIRECT_DEEPSEEK("DeepSeek (Saver)"),
    DIRECT_GROK("Grok"),
    DIRECT_GROK_BOT("Grok Bot"),
    DIRECT_CLAUDE("Claude"),
    DIRECT_CHATGPT("ChatGPT")
}

enum class DelamainAvatarState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    APPROVAL_REQUIRED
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
    val notificationKey: String? = null
)

data class EvaluatedAction(
    val action: ProposedAction,
    val tier: ActionTier,
    val policyReason: String
)

data class SubCoreOpinion(
    val core: SubCore,
    val content: String,
    val latencyMs: Long,
    val isError: Boolean = false
)

data class ChatMessage(
    val id: Long = 0L,
    val role: String,
    val content: String,
    val activeCores: List<SubCore> = emptyList(),
    val councilOpinions: List<SubCoreOpinion> = emptyList(),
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
