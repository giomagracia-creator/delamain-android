package com.delamain.ops.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.delamain.ops.DelamainApp
import com.delamain.ops.bridge.DelamainAccessibilityService
import com.delamain.ops.bridge.DelamainNotificationListener
import com.delamain.ops.bridge.PolicyEngine
import com.delamain.ops.bridge.VoiceController
import com.delamain.ops.data.ActionTier
import com.delamain.ops.data.ActionType
import com.delamain.ops.data.AuditEntry
import com.delamain.ops.data.ChatMessage
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.data.EvaluatedAction
import com.delamain.ops.data.IncomingMessageEvent
import com.delamain.ops.data.MemoryNote
import com.delamain.ops.data.OperationMode
import com.delamain.ops.data.SubCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DelamainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val memories: List<MemoryNote> = emptyList(),
    val incomingEvents: List<IncomingMessageEvent> = emptyList(),
    val auditLog: List<AuditEntry> = emptyList(),
    val operationMode: OperationMode = OperationMode.AUTO_DELEGATE,
    val avatarState: DelamainAvatarState = DelamainAvatarState.IDLE,
    val activeCores: List<SubCore> = emptyList(),
    val audioAmplitude: Float = 0f,
    val partialTranscript: String = "",
    val pendingApproval: EvaluatedAction? = null,
    val statusBanner: String? = null,
    val isBusy: Boolean = false
)

class DelamainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DelamainApp
    private val vault = app.vault
    private val db = app.database
    private val bridge = app.phoneBridge
    private val orchestrator = app.orchestrator

    private val _uiState = MutableStateFlow(
        DelamainUiState(
            messages = db.getRecentChatMessages(),
            memories = db.getMemories(),
            incomingEvents = db.getRecentIncomingEvents(),
            auditLog = db.getAuditLog(),
            operationMode = vault.defaultMode
        )
    )
    val uiState: StateFlow<DelamainUiState> = _uiState.asStateFlow()

    private val voiceController = VoiceController(
        context = application,
        onRmsChanged = { amp -> _uiState.update { it.copy(audioAmplitude = amp) } },
        onListeningStateChanged = { listening ->
            _uiState.update { state ->
                val nextAvatar = when {
                    listening -> DelamainAvatarState.LISTENING
                    state.pendingApproval != null -> DelamainAvatarState.APPROVAL_REQUIRED
                    state.isBusy -> DelamainAvatarState.THINKING
                    else -> DelamainAvatarState.IDLE
                }
                state.copy(avatarState = nextAvatar)
            }
        },
        onSpeakingStateChanged = { speaking ->
            _uiState.update { state ->
                val nextAvatar = when {
                    speaking -> DelamainAvatarState.SPEAKING
                    state.pendingApproval != null -> DelamainAvatarState.APPROVAL_REQUIRED
                    state.isBusy -> DelamainAvatarState.THINKING
                    else -> DelamainAvatarState.IDLE
                }
                state.copy(avatarState = nextAvatar)
            }
        },
        onPartialTranscript = { partial ->
            _uiState.update { it.copy(partialTranscript = partial) }
        },
        onFinalTranscript = { finalText ->
            _uiState.update { it.copy(partialTranscript = "") }
            sendUserPrompt(finalText)
        },
        onVoiceError = { err ->
            _uiState.update { it.copy(statusBanner = err) }
        }
    )

    init {
        DelamainNotificationListener.onNewEventCallback = {
            refreshLocalStores()
        }
        if (_uiState.value.messages.isEmpty()) {
            val welcome = ChatMessage(
                role = "delamain",
                content = "Good day. Delamain Operations Core v1.2 is online on your Galaxy S25 Ultra. Open Setup to paste your Google Gemini (Lead Brain) and DeepSeek (Token Optimizer) API keys—plus optional Grok, Claude, and ChatGPT keys—and enable Accessibility for Grok app & Play Store controls.",
                activeCores = listOf(SubCore.GEMINI)
            )
            db.saveChatMessage(welcome)
            _uiState.update { it.copy(messages = listOf(welcome)) }
        }
    }

    fun setOperationMode(mode: OperationMode) {
        vault.defaultMode = mode
        _uiState.update { it.copy(operationMode = mode) }
    }

    fun toggleVoiceInput() {
        if (_uiState.value.avatarState == DelamainAvatarState.LISTENING) {
            voiceController.stopListening()
        } else {
            voiceController.startListening()
        }
    }

    fun stopSpeaking() {
        voiceController.stopSpeaking()
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun sendUserPrompt(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || _uiState.value.isBusy) return

        val userMsg = ChatMessage(role = "user", content = text)
        db.saveChatMessage(userMsg)
        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                isBusy = true,
                avatarState = DelamainAvatarState.THINKING,
                statusBanner = null
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val phoneSnapshot = bridge.buildLiveDeviceSnapshot()
            val result = orchestrator.processUserTurn(
                userText = text,
                mode = _uiState.value.operationMode,
                recentPhoneDigest = phoneSnapshot,
                onActiveCoresChanged = { cores ->
                    _uiState.update { it.copy(activeCores = cores) }
                }
            )

            val replyMsg = ChatMessage(
                role = "delamain",
                content = result.replyText,
                activeCores = result.usedCores,
                councilOpinions = result.councilOpinions
            )
            db.saveChatMessage(replyMsg)

            var queuedApproval: EvaluatedAction? = null
            for (proposed in result.proposedActions) {
                val evaluated = PolicyEngine.evaluate(proposed)
                when (evaluated.tier) {
                    ActionTier.TIER_1_AUTO -> executeTier1Action(evaluated)
                    ActionTier.TIER_2_CONFIRM -> {
                        if (queuedApproval == null) {
                            queuedApproval = evaluated
                        }
                    }
                    ActionTier.TIER_3_BLOCKED -> {
                        db.recordAudit(
                            actionType = proposed.type.name,
                            tier = ActionTier.TIER_3_BLOCKED,
                            target = proposed.target,
                            status = "BLOCKED",
                            detail = evaluated.policyReason
                        )
                    }
                }
            }

            refreshLocalStores()
            _uiState.update {
                it.copy(
                    messages = it.messages + replyMsg,
                    isBusy = false,
                    pendingApproval = queuedApproval ?: it.pendingApproval,
                    avatarState = if (queuedApproval != null) {
                        DelamainAvatarState.APPROVAL_REQUIRED
                    } else {
                        DelamainAvatarState.IDLE
                    }
                )
            }

            if (vault.voiceAutoSpeak) {
                voiceController.speak(result.replyText)
            }
        }
    }

    private fun executeTier1Action(evaluated: EvaluatedAction) {
        val action = evaluated.action
        when (action.type) {
            ActionType.SAVE_MEMORY -> {
                if (action.payload.isNotBlank()) {
                    db.addMemory(action.target.ifBlank { "ops" }, action.payload)
                    db.recordAudit(
                        actionType = action.type.name,
                        tier = ActionTier.TIER_1_AUTO,
                        target = action.target,
                        status = "EXECUTED",
                        detail = action.payload
                    )
                }
            }
            ActionType.READ_SCREEN -> {
                val screenText = DelamainAccessibilityService.instance?.captureVisibleText()
                    ?: "Accessibility service not active."
                db.recordAudit(
                    actionType = action.type.name,
                    tier = ActionTier.TIER_1_AUTO,
                    target = DelamainAccessibilityService.latestScreenPackage,
                    status = "EXECUTED",
                    detail = screenText.take(200)
                )
            }
            else -> {
                db.recordAudit(
                    actionType = action.type.name,
                    tier = ActionTier.TIER_1_AUTO,
                    target = action.target,
                    status = "EXECUTED",
                    detail = "Read-only query completed."
                )
            }
        }
    }

    fun approvePendingAction() {
        val pending = _uiState.value.pendingApproval ?: return
        _uiState.update { it.copy(pendingApproval = null, avatarState = DelamainAvatarState.IDLE) }

        viewModelScope.launch(Dispatchers.IO) {
            val action = pending.action
            val outcome: Result<String> = when (action.type) {
                ActionType.SEND_SMS -> bridge.sendSms(action.target, action.payload)
                ActionType.REPLY_NOTIFICATION -> {
                    val key = action.notificationKey
                    if (key.isNullOrBlank()) {
                        Result.failure(IllegalStateException("No notification reply key available."))
                    } else {
                        DelamainNotificationListener.sendDirectReply(app, key, action.payload)
                    }
                }
                ActionType.PLACE_CALL -> bridge.placeCall(action.target)
                ActionType.OPEN_APP -> {
                    val openRes = bridge.openApp(action.target)
                    if (openRes.isSuccess && action.payload.isNotBlank()) {
                        DelamainAccessibilityService.instance?.tryPasteIntoFirstInput(action.payload)
                    }
                    openRes
                }
                ActionType.DRIVE_GROK_APP -> {
                    val svc = DelamainAccessibilityService.instance
                    if (svc == null) {
                        Result.failure(
                            IllegalStateException("Accessibility Service is inactive. Enable it in Setup → step 3 for touch & keyboard control.")
                        )
                    } else {
                        val pkg = action.target.ifBlank { vault.grokAppPackage }
                        svc.driveGrokApp(
                            targetPackage = pkg,
                            accountLabel = action.accountLabel,
                            prompt = action.payload
                        )
                    }
                }
                ActionType.INSTALL_PLAY_APP -> {
                    val svc = DelamainAccessibilityService.instance
                    if (svc != null) {
                        svc.installFromPlayStore(bridge, action.target)
                    } else {
                        bridge.openPlayStoreForApp(action.target)
                    }
                }
                ActionType.UNINSTALL_APP -> {
                    val svc = DelamainAccessibilityService.instance
                    if (svc != null) {
                        svc.uninstallAppWithAssist(bridge, action.target)
                    } else {
                        bridge.requestUninstallApp(action.target)
                    }
                }
                ActionType.UI_TAP_TEXT -> {
                    val svc = DelamainAccessibilityService.instance
                    if (svc == null) {
                        Result.failure(IllegalStateException("Accessibility Service is inactive."))
                    } else if (svc.tapNodeByTextOrDesc(listOf(action.target))) {
                        Result.success("Tapped '${action.target}' on screen.")
                    } else {
                        Result.failure(IllegalStateException("Could not find visible button '${action.target}' on screen."))
                    }
                }
                ActionType.UI_TYPE_TEXT -> {
                    val svc = DelamainAccessibilityService.instance
                    if (svc == null) {
                        Result.failure(IllegalStateException("Accessibility Service is inactive."))
                    } else if (svc.tryPasteIntoFirstInput(action.payload)) {
                        Result.success("Typed text into active input field.")
                    } else {
                        Result.failure(IllegalStateException("No editable input field found on screen."))
                    }
                }
                ActionType.TRIGGER_GROK_BOT -> {
                    val svc = DelamainAccessibilityService.instance
                    when {
                        vault.grokBotWebhookUrl.isNotBlank() -> {
                            sendUserPrompt("Ask Grok Bot: ${action.payload}")
                            Result.success("Dispatched to Grok Bot webhook.")
                        }
                        svc != null -> svc.driveGrokApp(vault.grokAppPackage, action.accountLabel, action.payload)
                        else -> bridge.openApp(vault.grokAppPackage)
                    }
                }
                else -> Result.failure(IllegalArgumentException("Unsupported action ${action.type}"))
            }

            val status = if (outcome.isSuccess) "APPROVED" else "FAILED"
            val detail = outcome.getOrElse { it.message ?: "Execution failed" }
            db.recordAudit(
                actionType = action.type.name,
                tier = pending.tier,
                target = action.target,
                status = status,
                detail = detail
            )

            val sysMsg = ChatMessage(
                role = "system",
                content = "[${action.type.name}] $detail"
            )
            db.saveChatMessage(sysMsg)
            refreshLocalStores()
            _uiState.update {
                it.copy(
                    messages = it.messages + sysMsg,
                    statusBanner = detail
                )
            }
        }
    }

    fun denyPendingAction() {
        val pending = _uiState.value.pendingApproval ?: return
        db.recordAudit(
            actionType = pending.action.type.name,
            tier = pending.tier,
            target = pending.action.target,
            status = "DENIED",
            detail = "Cancelled by user."
        )
        refreshLocalStores()
        _uiState.update {
            it.copy(
                pendingApproval = null,
                avatarState = DelamainAvatarState.IDLE,
                statusBanner = "Action cancelled."
            )
        }
    }

    fun addManualMemory(category: String, content: String) {
        if (content.isBlank()) return
        db.addMemory(category, content)
        refreshLocalStores()
    }

    fun deleteMemory(id: Long) {
        db.deleteMemory(id)
        refreshLocalStores()
    }

    fun clearChat() {
        db.clearChatHistory()
        _uiState.update { it.copy(messages = emptyList()) }
    }

    fun refreshLocalStores() {
        _uiState.update {
            it.copy(
                memories = db.getMemories(),
                incomingEvents = db.getRecentIncomingEvents(),
                auditLog = db.getAuditLog()
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        DelamainNotificationListener.onNewEventCallback = null
        voiceController.shutdown()
    }
}
