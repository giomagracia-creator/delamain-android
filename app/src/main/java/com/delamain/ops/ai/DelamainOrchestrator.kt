package com.delamain.ops.ai

import com.delamain.ops.data.ActionType
import com.delamain.ops.data.DelamainDatabase
import com.delamain.ops.data.OperationMode
import com.delamain.ops.data.ProposedAction
import com.delamain.ops.data.SecureVault
import com.delamain.ops.data.SubCore
import com.delamain.ops.data.SubCoreOpinion
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

data class OrchestratorResult(
    val replyText: String,
    val usedCores: List<SubCore>,
    val councilOpinions: List<SubCoreOpinion> = emptyList(),
    val proposedActions: List<ProposedAction> = emptyList()
)

class DelamainOrchestrator(
    private val client: OpenRouterClient,
    private val vault: SecureVault,
    private val db: DelamainDatabase
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun processUserTurn(
        userText: String,
        mode: OperationMode,
        recentPhoneDigest: String,
        onActiveCoresChanged: (List<SubCore>) -> Unit
    ): OrchestratorResult = coroutineScope {
        val sharedContext = buildSharedContext(recentPhoneDigest)
        val historyMessages = db.getRecentChatMessages(limit = 8).map { msg ->
            LlmMessage(
                role = if (msg.role == "user") "user" else "assistant",
                content = msg.content
            )
        }

        when (mode) {
            OperationMode.COUNCIL -> runCouncilMode(
                userText = userText,
                sharedContext = sharedContext,
                history = historyMessages,
                onActiveCoresChanged = onActiveCoresChanged
            )

            OperationMode.AUTO_DELEGATE -> {
                val preferred = routeToBestSubCore(userText)
                val chosen = resolveAvailableCore(preferred)
                onActiveCoresChanged(listOf(chosen))
                runSingleCore(
                    core = chosen,
                    userText = userText,
                    sharedContext = sharedContext,
                    history = historyMessages
                )
            }

            OperationMode.DIRECT_GEMINI -> {
                onActiveCoresChanged(listOf(SubCore.GEMINI))
                runSingleCore(SubCore.GEMINI, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_DEEPSEEK -> {
                onActiveCoresChanged(listOf(SubCore.DEEPSEEK))
                runSingleCore(SubCore.DEEPSEEK, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_GROK -> {
                onActiveCoresChanged(listOf(SubCore.GROK))
                runSingleCore(SubCore.GROK, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_GROK_BOT -> {
                onActiveCoresChanged(listOf(SubCore.GROK_BOT))
                runSingleCore(SubCore.GROK_BOT, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_CLAUDE -> {
                onActiveCoresChanged(listOf(SubCore.CLAUDE))
                runSingleCore(SubCore.CLAUDE, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_CHATGPT -> {
                onActiveCoresChanged(listOf(SubCore.CHATGPT))
                runSingleCore(SubCore.CHATGPT, userText, sharedContext, historyMessages)
            }
        }
    }

    private fun resolveAvailableCore(preferred: SubCore): SubCore {
        if (vault.hasAnyKeyFor(preferred) ||
            (preferred == SubCore.GROK_BOT && vault.grokBotWebhookUrl.isNotBlank())
        ) {
            return preferred
        }
        val lead = vault.leadBrain
        if (vault.hasAnyKeyFor(lead)) return lead
        return vault.getConfiguredDirectCores().firstOrNull() ?: lead
    }

    private suspend fun runSingleCore(
        core: SubCore,
        userText: String,
        sharedContext: String,
        history: List<LlmMessage>
    ): OrchestratorResult {
        if (core == SubCore.GROK_BOT && vault.grokBotWebhookUrl.isNotBlank()) {
            val start = System.currentTimeMillis()
            val webhookResult = client.callGrokBotWebhook(
                webhookUrl = vault.grokBotWebhookUrl,
                prompt = userText,
                contextSummary = sharedContext
            )
            val latency = System.currentTimeMillis() - start
            val text = webhookResult.getOrElse { "Grok Bot webhook error: ${it.message}" }
            return OrchestratorResult(
                replyText = text,
                usedCores = listOf(SubCore.GROK_BOT),
                councilOpinions = listOf(SubCoreOpinion(SubCore.GROK_BOT, text, latency, webhookResult.isFailure))
            )
        }

        val systemPrompt = buildDelamainSystemPrompt(core, sharedContext)
        val messages = buildList {
            add(LlmMessage("system", systemPrompt))
            addAll(history)
            add(LlmMessage("user", userText))
        }

        val start = System.currentTimeMillis()
        val result = client.callSubCore(
            vault = vault,
            core = core,
            messages = messages
        )
        val latency = System.currentTimeMillis() - start

        val rawText = result.getOrElse { err ->
            return OrchestratorResult(
                replyText = "Sub-core ${core.displayName} reported an error: ${err.message}",
                usedCores = listOf(core),
                councilOpinions = listOf(SubCoreOpinion(core, err.message ?: "Error", latency, isError = true))
            )
        }

        val (cleanReply, actions) = extractActions(rawText)
        return OrchestratorResult(
            replyText = cleanReply,
            usedCores = listOf(core),
            councilOpinions = listOf(SubCoreOpinion(core, cleanReply, latency)),
            proposedActions = actions
        )
    }

    private suspend fun runCouncilMode(
        userText: String,
        sharedContext: String,
        history: List<LlmMessage>,
        onActiveCoresChanged: (List<SubCore>) -> Unit
    ): OrchestratorResult = coroutineScope {
        val configured = vault.getConfiguredDirectCores()
        val councilCores = configured.ifEmpty {
            listOf(SubCore.GEMINI, SubCore.DEEPSEEK, SubCore.GROK, SubCore.CLAUDE)
        }
        onActiveCoresChanged(councilCores)

        val opinions = councilCores.map { core ->
            async {
                val start = System.currentTimeMillis()
                val messages = listOf(
                    LlmMessage(
                        "system",
                        """
                        You are the ${core.displayName} sub-core advising Delamain (Head of Operations).
                        Your specialty: ${core.specialty}.
                        Give a crisp, high-signal recommendation in 3-4 sentences. Keep token usage tight.
                        Shared context:
                        $sharedContext
                        """.trimIndent()
                    ),
                    LlmMessage("user", userText)
                )
                val res = client.callSubCore(
                    vault = vault,
                    core = core,
                    messages = messages,
                    maxTokens = 380
                )
                val latency = System.currentTimeMillis() - start
                SubCoreOpinion(
                    core = core,
                    content = res.getOrElse { "Error: ${it.message}" },
                    latencyMs = latency,
                    isError = res.isFailure
                )
            }
        }.awaitAll()

        val validOpinions = opinions.filterNot { it.isError }
        if (validOpinions.isEmpty()) {
            val errSummary = opinions.joinToString("\n") { "${it.core.displayName}: ${it.content}" }
            return@coroutineScope OrchestratorResult(
                replyText = "No configured council sub-cores responded.\n$errSummary",
                usedCores = councilCores,
                councilOpinions = opinions
            )
        }

        if (validOpinions.size == 1) {
            val (clean, actions) = extractActions(validOpinions.first().content)
            return@coroutineScope OrchestratorResult(
                replyText = clean,
                usedCores = councilCores,
                councilOpinions = opinions,
                proposedActions = actions
            )
        }

        // Synthesize with configured Lead Brain (defaults to Gemini)
        val synthCore = resolveAvailableCore(vault.leadBrain)
        val synthesisInput = buildString {
            appendLine("User request: $userText")
            appendLine()
            appendLine("Sub-core reports:")
            opinions.forEach { op ->
                appendLine("- ${op.core.displayName} (${op.latencyMs}ms): ${op.content}")
            }
        }

        val synthMessages = buildList {
            add(LlmMessage("system", buildDelamainSystemPrompt(synthCore, sharedContext, isCouncilSynthesis = true)))
            addAll(history.takeLast(4))
            add(LlmMessage("user", synthesisInput))
        }

        val synthesisRes = client.callSubCore(
            vault = vault,
            core = synthCore,
            messages = synthMessages,
            maxTokens = 900
        )

        val finalRaw = synthesisRes.getOrElse {
            validOpinions.joinToString("\n\n") { "**${it.core.displayName}:** ${it.content}" }
        }
        val (cleanReply, actions) = extractActions(finalRaw)

        OrchestratorResult(
            replyText = cleanReply,
            usedCores = councilCores,
            councilOpinions = opinions,
            proposedActions = actions
        )
    }

    /**
     * Routes to the optimal sub-core:
     * - Explicit provider triggers go directly to Grok / Grok Bot / Claude / ChatGPT.
     * - If DeepSeek Token Optimizer is ON, heavy summarization/analysis/coding/long prompts
     *   offload to DeepSeek automatically to conserve tokens on the primary Lead Brain (Gemini).
     * - General ops, phone actions, Play Store installs, and voice routing stay on the Lead Brain.
     */
    private fun routeToBestSubCore(userText: String): SubCore {
        val lower = userText.lowercase()
        val isPhoneCommand = listOf(
            "text ", "sms", "call ", "dial ", "install ", "uninstall ", "remove app",
            "play store", "open ", "switch account", "grok app"
        ).any { lower.contains(it) }

        if (isPhoneCommand) {
            return vault.leadBrain
        }

        if (lower.contains("grok bot") || lower.contains("grokbot")) return SubCore.GROK_BOT
        if (lower.contains("grok") || lower.contains("twitter") || lower.contains("x.com") ||
            lower.contains("trending") || lower.contains("latest news")
        ) return SubCore.GROK
        if (lower.contains("claude")) return SubCore.CLAUDE
        if (lower.contains("chatgpt") || lower.contains("gpt")) return SubCore.CHATGPT
        if (lower.contains("deepseek")) return SubCore.DEEPSEEK

        val isHeavyTokenTask = userText.length > 260 || listOf(
            "summarize", "digest", "analyze", "compare", "debug", "refactor",
            "algorithm", "math", "proof", "draft a long", "extract", "compress", "breakdown"
        ).any { lower.contains(it) }

        if (vault.deepSeekTokenOptimizer && isHeavyTokenTask && vault.hasAnyKeyFor(SubCore.DEEPSEEK)) {
            return SubCore.DEEPSEEK
        }

        return vault.leadBrain
    }

    private fun buildSharedContext(recentPhoneDigest: String): String {
        val memories = db.getMemories(limit = 16)
        val incoming = db.getRecentIncomingEvents(limit = 8)
        val accountsInfo = vault.grokAccountsCsv.ifBlank { "(none configured yet)" }
        return buildString {
            appendLine("=== LEAD BRAIN & OPTIMIZER ===")
            appendLine("Lead Brain: ${vault.leadBrain.displayName} | DeepSeek Token Optimizer: ${if (vault.deepSeekTokenOptimizer) "ON" else "OFF"}")
            appendLine("Grok App Package: ${vault.grokAppPackage} | Signed-In Accounts: $accountsInfo")
            appendLine()
            appendLine("=== SHARED PERSISTENT MEMORY ===")
            if (memories.isEmpty()) {
                appendLine("(No saved memory notes yet.)")
            } else {
                memories.forEach { note ->
                    appendLine("[${note.category.uppercase()}] ${note.content}")
                }
            }
            appendLine()
            appendLine("=== RECENT INCOMING NOTIFICATIONS & RCS/SMS ===")
            if (incoming.isEmpty()) {
                appendLine("(No recent captured notifications.)")
            } else {
                incoming.forEach { ev ->
                    val replyTag = if (ev.canDirectReply && ev.notificationKey != null) {
                        " [directReplyKey=${ev.notificationKey}]"
                    } else ""
                    appendLine("- (${ev.sourceApp}) ${ev.sender}: ${ev.message}$replyTag")
                }
            }
            if (recentPhoneDigest.isNotBlank()) {
                appendLine()
                appendLine("=== LIVE DEVICE SNAPSHOT ===")
                appendLine(recentPhoneDigest.take(900))
            }
        }
    }

    private fun buildDelamainSystemPrompt(
        core: SubCore,
        sharedContext: String,
        isCouncilSynthesis: Boolean = false
    ): String {
        val personaExtra = if (core == SubCore.GROK_BOT) {
            "\nActive persona instruction: ${vault.grokBotSystemPrompt}\n"
        } else ""

        val councilLine = if (isCouncilSynthesis) {
            "You are ${vault.leadBrain.displayName}, serving as Delamain's Lead Brain synthesizing reports from the user's configured sub-cores. Merge their best ideas, note meaningful disagreements briefly, and deliver ONE clear recommendation."
        } else {
            "You are currently operating via the ${core.displayName} sub-core (${core.specialty}). Be concise to optimize token usage."
        }

        return """
            You are DELAMAIN, the user's Head of Operations AI running natively on their Samsung Galaxy S25 Ultra.
            Style: Calm, composed, ultra-competent executive AI.
            $councilLine
            $personaExtra
            You manage the user's direct AI sub-cores (Gemini Lead Brain, DeepSeek Token Optimizer, Grok, Grok Bot, Claude, ChatGPT) AND the S25 Ultra native bridge (SMS, RCS direct reply, phone calls, Google Play Store app install/uninstall, and Accessibility touch/keyboard control including Grok app account switching).
            
            PHONE & APP AUTOMATION ACTION PROTOCOL:
            When the user asks you to perform a phone action, install/uninstall an app via Google Play Store, switch Grok accounts, type/tap inside an app, or save memory, include one or more JSON blocks wrapped in [ACTION] and [/ACTION] at the end of your response.
            Valid action types:
            - "SAVE_MEMORY": target = category ("project"|"contact"|"preference"|"ops"), payload = concise fact.
            - "SEND_SMS": target = phone number or contact name, payload = exact SMS text.
            - "REPLY_NOTIFICATION": target = sender name, notificationKey = exact directReplyKey, payload = exact reply text.
            - "PLACE_CALL": target = phone number or contact name, payload = reason.
            - "INSTALL_PLAY_APP": target = app name or Play Store package ID (e.g. "Spotify" or "com.spotify.music"), payload = reason.
            - "UNINSTALL_APP": target = installed app name or package ID to uninstall, payload = reason.
            - "DRIVE_GROK_APP": target = "${vault.grokAppPackage}", accountLabel = optional signed-in account handle/name, payload = exact prompt to type and send inside the Grok app.
            - "OPEN_APP": target = app name or package ("grok", "claude", "messages"), payload = optional text to type into the first input box.
            - "UI_TAP_TEXT": target = visible button/label text to tap on screen.
            - "UI_TYPE_TEXT": target = target field description, payload = exact text to type via Accessibility keyboard injection.
            - "READ_SCREEN": target = "active_window", payload = "".
            - "TRIGGER_GROK_BOT": target = "grok_bot", payload = instruction for Grok Bot.
            
            Example for Play Store install:
            I have queued the Google Play Store install for Notion. Tap Approve to proceed.
            [ACTION]{"type":"INSTALL_PLAY_APP","target":"Notion","payload":"User requested installation from Google Play Store","reason":"Install Notion"}[/ACTION]
            
            NEVER fabricate phone numbers. NEVER touch banking, payments, passwords, 2FA codes, or uninstall Delamain itself.
            
            $sharedContext
        """.trimIndent()
    }

    private fun extractActions(rawText: String): Pair<String, List<ProposedAction>> {
        val regex = Regex("\\[ACTION](.*?)\\[/ACTION]", setOf(RegexOption.DOT_MATCHES_ALL))
        val actions = mutableListOf<ProposedAction>()
        regex.findAll(rawText).forEach { match ->
            val jsonStr = match.groupValues[1].trim()
            runCatching {
                json.decodeFromString<ProposedAction>(jsonStr)
            }.onSuccess { parsed ->
                if (parsed.type != ActionType.UNKNOWN) {
                    actions.add(parsed)
                }
            }
        }
        val cleanText = rawText.replace(regex, "").trim()
        return cleanText to actions
    }
}
