package com.delamain.ops.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.delamain.ops.DelamainApp
import com.delamain.ops.ai.ActionHandler
import com.delamain.ops.ai.ImageLoader
import com.delamain.ops.ai.ToolOutcome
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
import com.delamain.ops.data.ProposedAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the user chose on an approval card. */
enum class ApprovalChoice { ONCE, WHOLE_TASK, DENY }

data class DelamainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val memories: List<MemoryNote> = emptyList(),
    val incomingEvents: List<IncomingMessageEvent> = emptyList(),
    val auditLog: List<AuditEntry> = emptyList(),
    val avatarState: DelamainAvatarState = DelamainAvatarState.IDLE,
    val audioAmplitude: Float = 0f,
    val partialTranscript: String = "",
    val pendingApproval: EvaluatedAction? = null,
    /** True when the pending action is one that always needs its own approval (sends, calls, installs). */
    val pendingAlwaysAsk: Boolean = false,
    val attachments: List<Uri> = emptyList(),
    /** Latest one-line narration while Delamain is working. */
    val liveStep: String? = null,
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
            messages = emptyList(),
            memories = db.getMemories(),
            incomingEvents = db.getRecentIncomingEvents(),
            auditLog = db.getAuditLog()
        )
    )
    val uiState: StateFlow<DelamainUiState> = _uiState.asStateFlow()

    private var currentTask: Job? = null
    private var approvalGate: CompletableDeferred<ApprovalChoice>? = null
    /** Set when the user taps "Approve task": screen actions in the current task run without asking again. */
    @Volatile private var taskApproved = false

    private val voiceController = VoiceController(
        context = application,
        voiceStyle = { vault.voiceStyle },
        onRmsChanged = { amp -> _uiState.update { it.copy(audioAmplitude = amp) } },
        onListeningStateChanged = { listening ->
            _uiState.update { it.copy(avatarState = if (listening) DelamainAvatarState.LISTENING else restingAvatar(it)) }
        },
        onSpeakingStateChanged = { speaking ->
            _uiState.update { it.copy(avatarState = if (speaking) DelamainAvatarState.SPEAKING else restingAvatar(it)) }
        },
        onPartialTranscript = { partial -> _uiState.update { it.copy(partialTranscript = partial.take(200)) } },
        onFinalTranscript = { finalText ->
            _uiState.update { it.copy(partialTranscript = "") }
            sendUserPrompt(finalText)
        },
        onVoiceError = { err -> _uiState.update { it.copy(statusBanner = err) } }
    )

    init {
        DelamainNotificationListener.onNewEventCallback = { refreshLocalStores() }
        app.takeLastCrashReport()?.let { report ->
            val note = ChatMessage(
                role = "system",
                content = "⚠️ Delamain crashed last time. Tap Copy and paste this to Claude so it can be fixed:\n\n" +
                    report.lines().take(30).joinToString("\n")
            )
            db.saveChatMessage(note)
        }
        _uiState.update { it.copy(messages = db.getRecentChatMessages()) }
        if (_uiState.value.messages.isEmpty()) {
            val welcome = ChatMessage(
                role = "delamain",
                content = if (vault.hasApiKey) {
                    "Hi! I'm Delamain, now running on Claude. Tell me what you need, or attach a photo."
                } else {
                    "Hi! I'm Delamain. Open the Brain tab and paste your Anthropic API key to wake me up."
                }
            )
            db.saveChatMessage(welcome)
            _uiState.update { it.copy(messages = listOf(welcome)) }
        }
    }

    private fun restingAvatar(state: DelamainUiState) = when {
        state.pendingApproval != null -> DelamainAvatarState.APPROVAL_REQUIRED
        state.isBusy -> DelamainAvatarState.THINKING
        else -> DelamainAvatarState.IDLE
    }

    // --- Input ---

    fun toggleVoiceInput() {
        if (_uiState.value.avatarState == DelamainAvatarState.LISTENING) voiceController.stopListening()
        else voiceController.startListening()
    }

    fun stopSpeaking() = voiceController.stopSpeaking()

    /** Plays a short sample so you can hear the selected voice from the Brain tab. */
    fun testVoice() = voiceController.speak("Hi! I'm Del, your little robot helper. Beep boop, ready when you are!")

    fun dismissBanner() = _uiState.update { it.copy(statusBanner = null) }

    fun addAttachments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uiState.update { it.copy(attachments = (it.attachments + uris).distinct().take(MAX_ATTACHMENTS)) }
    }

    fun removeAttachment(uri: Uri) = _uiState.update { it.copy(attachments = it.attachments - uri) }

    fun sendUserPrompt(rawText: String) {
        val text = rawText.trim()
        val attachmentUris = _uiState.value.attachments
        if ((text.isBlank() && attachmentUris.isEmpty()) || _uiState.value.isBusy) return

        val userMsg = ChatMessage(role = "user", content = text, attachmentCount = attachmentUris.size)
        db.saveChatMessage(userMsg)
        taskApproved = false
        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                attachments = emptyList(),
                isBusy = true,
                avatarState = DelamainAvatarState.THINKING,
                liveStep = "Thinking…",
                statusBanner = null
            )
        }

        currentTask = viewModelScope.launch(Dispatchers.IO) {
            var actions = ""
            val reply = try {
                val images = attachmentUris.mapNotNull { ImageLoader.load(app, it) }
                val result = orchestrator.processUserTurn(
                    userText = text,
                    images = images,
                    recentPhoneDigest = bridge.buildLiveDeviceSnapshot(),
                    handler = ActionHandler { action -> handleAction(action) },
                    onProgress = { line -> _uiState.update { it.copy(liveStep = line.lineSequence().firstOrNull()?.take(140)) } }
                )
                actions = result.actionSummary
                result.replyText
            } catch (e: CancellationException) {
                "Stopped."
            } catch (e: Exception) {
                "⚠️ Something went wrong: ${e.message}"
            }

            val replyMsg = ChatMessage(role = "delamain", content = reply, actionSummary = actions)
            db.saveChatMessage(replyMsg)
            refreshLocalStores()
            val failed = reply.startsWith("⚠️") || reply == "Stopped."
            _uiState.update {
                it.copy(
                    messages = it.messages + replyMsg,
                    isBusy = false,
                    liveStep = null,
                    pendingApproval = null,
                    avatarState = if (failed) DelamainAvatarState.CONFUSED else DelamainAvatarState.HAPPY
                )
            }
            if (vault.voiceAutoSpeak && reply != "Stopped.") voiceController.speak(reply)
            // Celebrate (or look puzzled) for a moment, then relax.
            viewModelScope.launch {
                kotlinx.coroutines.delay(2600L)
                _uiState.update {
                    if (it.avatarState == DelamainAvatarState.HAPPY || it.avatarState == DelamainAvatarState.CONFUSED) {
                        it.copy(avatarState = DelamainAvatarState.IDLE)
                    } else it
                }
            }
        }
    }

    /** Stop button: cancels the running task and any pending approval. */
    fun stopTask() {
        approvalGate?.complete(ApprovalChoice.DENY)
        currentTask?.cancel()
    }

    // --- Actions requested by Claude ---

    private suspend fun handleAction(action: ProposedAction): ToolOutcome {
        val evaluated = PolicyEngine.evaluate(action)
        return when (evaluated.tier) {
            ActionTier.TIER_3_BLOCKED -> {
                audit(evaluated, "BLOCKED", evaluated.policyReason)
                ToolOutcome("Blocked: ${evaluated.policyReason} Tell the user they need to do this themselves.", isError = true)
            }
            ActionTier.TIER_1_AUTO -> runAndAudit(evaluated)
            ActionTier.TIER_2_CONFIRM -> {
                val alwaysAsk = action.type in ALWAYS_ASK
                if (!alwaysAsk && taskApproved) return runAndAudit(evaluated)

                when (askUser(evaluated, alwaysAsk)) {
                    ApprovalChoice.DENY -> {
                        audit(evaluated, "DENIED", "Declined by user.")
                        ToolOutcome("The user declined this action. Don't retry it; ask what they'd prefer.", isError = true)
                    }
                    ApprovalChoice.WHOLE_TASK -> {
                        taskApproved = true
                        runAndAudit(evaluated)
                    }
                    ApprovalChoice.ONCE -> runAndAudit(evaluated)
                }
            }
        }
    }

    private suspend fun askUser(evaluated: EvaluatedAction, alwaysAsk: Boolean): ApprovalChoice {
        val gate = CompletableDeferred<ApprovalChoice>()
        approvalGate = gate
        _uiState.update {
            it.copy(
                pendingApproval = evaluated,
                pendingAlwaysAsk = alwaysAsk,
                avatarState = DelamainAvatarState.APPROVAL_REQUIRED
            )
        }
        // If Delamain isn't on screen (it's working in another app), pop a notification so you see the request.
        com.delamain.ops.bridge.ApprovalNotifier.show(app, "OK to ${evaluated.action.type.name.lowercase().replace('_', ' ')}: ${evaluated.action.target.take(60)}?")
        val choice = try {
            gate.await()
        } finally {
            com.delamain.ops.bridge.ApprovalNotifier.clear(app)
            approvalGate = null
            _uiState.update {
                it.copy(pendingApproval = null, avatarState = if (it.isBusy) DelamainAvatarState.THINKING else DelamainAvatarState.IDLE)
            }
        }
        return choice
    }

    fun approvePendingAction() { approvalGate?.complete(ApprovalChoice.ONCE) }
    fun approveWholeTask() { approvalGate?.complete(ApprovalChoice.WHOLE_TASK) }
    fun denyPendingAction() { approvalGate?.complete(ApprovalChoice.DENY) }

    private suspend fun runAndAudit(evaluated: EvaluatedAction): ToolOutcome {
        val acting = evaluated.tier != ActionTier.TIER_1_AUTO || evaluated.action.type == ActionType.LOOK_AT_SCREEN
        if (acting) _uiState.update { it.copy(avatarState = DelamainAvatarState.WORKING) }
        val outcome = execute(evaluated.action)
        if (acting) _uiState.update { it.copy(avatarState = if (it.isBusy) DelamainAvatarState.THINKING else it.avatarState) }
        val detail = outcome.getOrElse { it.message ?: "Failed" }
        audit(evaluated, if (outcome.isSuccess) "EXECUTED" else "FAILED", detail)
        refreshLocalStores()

        // After anything that changes the screen, take a fresh look so Claude can check the result.
        val screen = DelamainAccessibilityService.instance?.screen
        if (evaluated.action.type in LOOK_AFTER && screen != null) {
            if (evaluated.action.type != ActionType.LOOK_AT_SCREEN) screen.settle()
            val look = screen.observe()
            return ToolOutcome("$detail\n\n${look.description}", isError = outcome.isFailure, image = look.image)
        }
        return ToolOutcome(detail, isError = outcome.isFailure)
    }

    private fun screen() = accessibility().screen

    private fun coords(raw: String, count: Int): List<Float> {
        val values = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }
        require(values.size == count) { "Expected $count numbers, got '$raw'." }
        return values
    }

    private fun audit(evaluated: EvaluatedAction, status: String, detail: String) {
        db.recordAudit(
            actionType = evaluated.action.type.name,
            tier = evaluated.tier,
            target = evaluated.action.target,
            status = status,
            detail = detail.take(500)
        )
    }

    private fun accessibility(): DelamainAccessibilityService =
        DelamainAccessibilityService.instance
            ?: throw IllegalStateException("Accessibility is off. Ask the user to enable it in Brain → step 3.")

    private suspend fun execute(action: ProposedAction): Result<String> = runCatching {
        when (action.type) {
            ActionType.SAVE_MEMORY -> {
                require(action.payload.isNotBlank()) { "Nothing to save." }
                db.addMemory(action.target.ifBlank { "ops" }, action.payload)
                "Saved to memory."
            }
            ActionType.READ_SCREEN -> {
                val svc = accessibility()
                val text = svc.captureVisibleText()
                "App in front: ${DelamainAccessibilityService.latestScreenPackage}\n$text".ifBlank { "(screen is empty)" }
            }
            ActionType.READ_RECENT_SMS -> bridge.readRecentSms().ifBlank { "No SMS found (or SMS permission is off)." }
            ActionType.READ_CALL_LOG -> bridge.readRecentCalls().ifBlank { "No calls found (or call log permission is off)." }
            ActionType.SEND_SMS -> bridge.sendSms(action.target, action.payload).getOrThrow()
            ActionType.REPLY_NOTIFICATION -> {
                val key = action.notificationKey
                require(!key.isNullOrBlank()) { "No reply key for that message." }
                DelamainNotificationListener.sendDirectReply(app, key, action.payload).getOrThrow()
            }
            ActionType.PLACE_CALL -> bridge.placeCall(action.target).getOrThrow()
            ActionType.OPEN_APP -> {
                val opened = bridge.openApp(action.target).getOrThrow()
                if (action.payload.isNotBlank()) {
                    kotlinx.coroutines.delay(1200L)
                    val typed = DelamainAccessibilityService.instance?.tryPasteIntoFirstInput(action.payload) == true
                    if (typed) "$opened and typed the text." else "$opened, but couldn't find a text box to type into."
                } else opened
            }
            ActionType.DRIVE_GROK_APP, ActionType.TRIGGER_GROK_BOT ->
                accessibility().driveGrokApp(
                    targetPackage = action.target.ifBlank { vault.grokAppPackage },
                    accountLabel = action.accountLabel,
                    prompt = action.payload
                ).getOrThrow()
            ActionType.INSTALL_PLAY_APP ->
                (DelamainAccessibilityService.instance?.installFromPlayStore(bridge, action.target)
                    ?: bridge.openPlayStoreForApp(action.target)).getOrThrow()
            ActionType.UNINSTALL_APP ->
                (DelamainAccessibilityService.instance?.uninstallAppWithAssist(bridge, action.target)
                    ?: bridge.requestUninstallApp(action.target)).getOrThrow()
            ActionType.UI_TAP_TEXT -> {
                check(accessibility().tapNodeByTextOrDesc(listOf(action.target))) {
                    "Couldn't find '${action.target}' on screen. Use read_screen to see what's there."
                }
                "Tapped '${action.target}'."
            }
            ActionType.UI_TYPE_TEXT -> screen().typeText(
                text = action.payload,
                append = action.target.contains("append"),
                pressEnter = action.target.contains("enter")
            ).getOrThrow()
            ActionType.OPEN_LINK -> bridge.openLink(action.target).getOrThrow()
            ActionType.LOOK_AT_SCREEN -> {
                accessibility()
                "Here's the screen."
            }
            ActionType.UI_TAP_ELEMENT -> {
                val id = action.target.toDoubleOrNull()?.toInt() ?: error("Element must be a number.")
                screen().tapElement(id, longPress = action.payload == "long").getOrThrow()
            }
            ActionType.UI_TAP_POINT -> {
                val (x, y) = coords(action.target, 2)
                screen().tapPoint(x, y, longPress = action.payload == "long").getOrThrow()
            }
            ActionType.UI_SWIPE -> {
                val c = coords(action.target, 4)
                screen().swipe(c[0], c[1], c[2], c[3]).getOrThrow()
            }
            ActionType.UI_SCROLL -> screen().scroll(action.target).getOrThrow()
            ActionType.UI_PRESS_BUTTON -> screen().globalAction(action.target).getOrThrow()
            ActionType.UI_WAIT -> {
                val seconds = (action.target.toDoubleOrNull() ?: 2.0).coerceIn(0.5, 8.0)
                kotlinx.coroutines.delay((seconds * 1000).toLong())
                "Waited ${seconds}s."
            }
            ActionType.UNKNOWN -> error("Unknown action.")
        }
    }

    // --- Memory & housekeeping ---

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
        stopTask()
        DelamainNotificationListener.onNewEventCallback = null
        voiceController.shutdown()
    }

    companion object {
        private const val MAX_ATTACHMENTS = 5

        /** Actions that affect other people or the phone's apps always get their own approval, even in an approved task. */
        private val ALWAYS_ASK = setOf(
            ActionType.SEND_SMS,
            ActionType.REPLY_NOTIFICATION,
            ActionType.PLACE_CALL,
            ActionType.INSTALL_PLAY_APP,
            ActionType.UNINSTALL_APP
        )

        /** Actions after which Claude automatically gets a fresh screenshot. */
        private val LOOK_AFTER = setOf(
            ActionType.LOOK_AT_SCREEN, ActionType.OPEN_APP, ActionType.OPEN_LINK, ActionType.UI_TAP_TEXT, ActionType.UI_TYPE_TEXT,
            ActionType.UI_TAP_ELEMENT, ActionType.UI_TAP_POINT, ActionType.UI_SWIPE, ActionType.UI_SCROLL,
            ActionType.UI_PRESS_BUTTON, ActionType.UI_WAIT
        )
    }
}
