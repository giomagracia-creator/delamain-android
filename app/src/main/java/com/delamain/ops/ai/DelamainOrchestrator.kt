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
        val historyMessages = db.getRecentChatMessages(limit = 10).map { msg ->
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
                val chosen = if (vault.hasAnyKeyFor(preferred) ||
                    (preferred == SubCore.GROK_BOT && vault.grokBotWebhookUrl.isNotBlank())
                ) {
                    preferred
                } else {
                    vault.getConfiguredDirectCores().firstOrNull() ?: preferred
                }
                onActiveCoresChanged(listOf(chosen))
                runSingleCore(
                    core = chosen,
                    userText = userText,
                    sharedContext = sharedContext,
                    history = historyMessages
                )
            }

            OperationMode.DIRECT_CLAUDE -> {
                onActiveCoresChanged(listOf(SubCore.CLAUDE))
                runSingleCore(SubCore.CLAUDE, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_GROK -> {
                onActiveCoresChanged(listOf(SubCore.GROK))
                runSingleCore(SubCore.GROK, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_GROK_BOT -> {
                onActiveCoresChanged(listOf(SubCore.GROK_BOT))
                runSingleCore(SubCore.GROK_BOT, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_CHATGPT -> {
                onActiveCoresChanged(listOf(SubCore.CHATGPT))
                runSingleCore(SubCore.CHATGPT, userText, sharedContext, historyMessages)
            }

            OperationMode.DIRECT_DEEPSEEK -> {
                onActiveCoresChanged(listOf(SubCore.DEEPSEEK))
                runSingleCore(SubCore.DEEPSEEK, userText, sharedContext, historyMessages)
            }
        }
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
            listOf(SubCore.CLAUDE, SubCore.GROK, SubCore.CHATGPT, SubCore.DEEPSEEK)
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
                        Give a crisp, high-signal recommendation in 3-5 sentences. Do not include fluff.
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
                    maxTokens = 450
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

        val synthCore = listOf(SubCore.CLAUDE, SubCore.CHATGPT, SubCore.GROK, SubCore.DEEPSEEK)
            .firstOrNull { vault.hasAnyKeyFor(it) } ?: validOpinions.first().core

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
            maxTokens = 1000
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

    private fun routeToBestSubCore(userText: String): SubCore {
        val lower = userText.lowercase()
        return when {
            lower.contains("grok bot") || lower.contains("grokbot") || lower.contains("grok app") -> SubCore.GROK_BOT
            lower.contains("grok") || lower.contains("twitter") || lower.contains("x.com") ||
                lower.contains("trending") || lower.contains("latest news") -> SubCore.GROK
            lower.contains("deepseek") || lower.contains("math") || lower.contains("algorithm") ||
                lower.contains("proof") || lower.contains("debug") -> SubCore.DEEPSEEK
            lower.contains("chatgpt") || lower.contains("gpt") -> SubCore.CHATGPT
            else -> SubCore.CLAUDE
        }
    }

    private fun buildSharedContext(recentPhoneDigest: String): String {
        val memories = db.getMemories(limit = 20)
        val incoming = db.getRecentIncomingEvents(limit = 10)
        val accountsInfo = vault.grokAccountsCsv.ifBlank { "(none configured yet)" }
        return buildString {
            appendLine("=== GROK APP CONFIG ===")
            appendLine("Target Grok App Package: ${vault.grokAppPackage}")
            appendLine("Saved Grok Signed-In Accounts: $accountsInfo")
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
                appendLine(recentPhoneDigest)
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
            "You are synthesizing reports from the user's configured AI sub-cores. Merge their best ideas, flag meaningful disagreements briefly, and deliver ONE clear executive recommendation."
        } else {
            "You are currently operating via the ${core.displayName} sub-core (${core.specialty})."
        }

        return """
            You are DELAMAIN, the user's Head of Operations AI running natively on their Samsung Galaxy S25 Ultra.
            Style: Calm, composed, ultra-competent executive AI.
            $councilLine
            $personaExtra
            You manage the user's direct AI sub-cores (Claude, Grok, Grok Bot, ChatGPT, DeepSeek) AND the S25 Ultra native bridge (SMS, RCS direct reply, phone calls, touch/keyboard Accessibility automation, and driving the Grok Bot app with signed-in account switching).
            
            PHONE & APP AUTOMATION ACTION PROTOCOL:
            When the user asks you to perform a phone action, switch Grok accounts, type/tap inside an app, or save memory, include one or more JSON blocks wrapped in [ACTION] and [/ACTION] at the end of your response.
            Valid action types:
            - "SAVE_MEMORY": target = category ("project"|"contact"|"preference"|"ops"), payload = concise fact.
            - "SEND_SMS": target = phone number or contact name, payload = exact SMS text.
            - "REPLY_NOTIFICATION": target = sender name, notificationKey = exact directReplyKey, payload = exact reply text.
            - "PLACE_CALL": target = phone number or contact name, payload = reason.
            - "DRIVE_GROK_APP": target = "${vault.grokAppPackage}", accountLabel = optional signed-in account handle/name to switch to, payload = exact prompt to type and send inside the Grok app.
            - "OPEN_APP": target = app name or package ("grok", "claude", "messages"), payload = optional text to type into the first input box.
            - "UI_TAP_TEXT": target = visible button/label text to tap on screen.
            - "UI_TYPE_TEXT": target = target field description, payload = exact text to type via Accessibility keyboard injection.
            - "READ_SCREEN": target = "active_window", payload = "" (reads visible non-sensitive text on screen).
            - "TRIGGER_GROK_BOT": target = "grok_bot", payload = instruction for Grok Bot.
            
            Example for Grok app with account switch:
            I have queued the prompt for your Grok app under @work. Tap Approve to execute touch & keyboard control.
            [ACTION]{"type":"DRIVE_GROK_APP","target":"${vault.grokAppPackage}","accountLabel":"@work","payload":"Summarize today's top AI market moves.","reason":"Run prompt in Grok app under @work account"}[/ACTION]
            
            NEVER fabricate phone numbers. NEVER touch banking, payments, passwords, or 2FA codes.
            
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
