package com.delamain.ops.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.delamain.ops.DelamainApp
import com.delamain.ops.bridge.DelamainAccessibilityService
import com.delamain.ops.bridge.DelamainNotificationListener
import com.delamain.ops.data.SubCore
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainEmerald
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary
import com.delamain.ops.ui.theme.ObsidianBg
import com.delamain.ops.ui.theme.ObsidianCard
import com.delamain.ops.ui.theme.ObsidianSurface

@Composable
fun SettingsScreen(
    onRequestCorePermissions: () -> Unit,
    onClearChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val vault = remember { DelamainApp.instance.vault }

    // Lead brain & optimizer
    var leadBrain by remember { mutableStateOf(vault.leadBrain) }
    var deepSeekOptimizer by remember { mutableStateOf(vault.deepSeekTokenOptimizer) }

    // Direct provider API keys
    var geminiKey by remember { mutableStateOf(vault.geminiApiKey) }
    var deepSeekKey by remember { mutableStateOf(vault.deepSeekApiKey) }
    var xaiKey by remember { mutableStateOf(vault.xaiApiKey) }
    var anthropicKey by remember { mutableStateOf(vault.anthropicApiKey) }
    var openAiKey by remember { mutableStateOf(vault.openAiApiKey) }
    var openRouterKey by remember { mutableStateOf(vault.openRouterApiKey) }

    // Grok App & Account Switcher
    var grokAppPackage by remember { mutableStateOf(vault.grokAppPackage) }
    var grokAccounts by remember { mutableStateOf(vault.grokAccountsCsv) }
    var grokWebhook by remember { mutableStateOf(vault.grokBotWebhookUrl) }
    var grokPrompt by remember { mutableStateOf(vault.grokBotSystemPrompt) }

    // Model IDs
    var geminiModel by remember { mutableStateOf(vault.getModelId(SubCore.GEMINI)) }
    var deepseekModel by remember { mutableStateOf(vault.getModelId(SubCore.DEEPSEEK)) }
    var grokModel by remember { mutableStateOf(vault.getModelId(SubCore.GROK)) }
    var grokBotModel by remember { mutableStateOf(vault.getModelId(SubCore.GROK_BOT)) }
    var claudeModel by remember { mutableStateOf(vault.getModelId(SubCore.CLAUDE)) }
    var gptModel by remember { mutableStateOf(vault.getModelId(SubCore.CHATGPT)) }

    var autoSpeak by remember { mutableStateOf(vault.voiceAutoSpeak) }
    var savedNotice by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        item {
            SectionCard(title = "LEAD BRAIN & DEEPSEEK TOKEN OPTIMIZER") {
                Text(
                    text = "Choose Delamain's primary Head-of-Operations brain (default: Gemini). Enable DeepSeek Token Optimizer to automatically offload heavy summaries, research, and coding to DeepSeek.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    listOf(
                        SubCore.GEMINI,
                        SubCore.DEEPSEEK,
                        SubCore.GROK,
                        SubCore.CLAUDE,
                        SubCore.CHATGPT
                    ).forEach { core ->
                        val selected = leadBrain == core
                        FilterChip(
                            selected = selected,
                            onClick = { leadBrain = core; savedNotice = false },
                            label = { Text(core.displayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                                selectedLabelColor = DelamainCyan,
                                containerColor = ObsidianSurface
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("DeepSeek Token Optimizer", color = DelamainTextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Routes long/heavy prompts to DeepSeek to save Gemini tokens",
                            color = DelamainTextMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = deepSeekOptimizer,
                        onCheckedChange = {
                            deepSeekOptimizer = it
                            vault.deepSeekTokenOptimizer = it
                        }
                    )
                }
            }
        }

        item {
            SectionCard(title = "DIRECT AI PROVIDER API KEYS (0% MIDDLEMAN FEE)") {
                Text(
                    text = "Paste your direct keys below (encrypted in Android Keystore). Get your Gemini API key at aistudio.google.com.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecretKeyField("Google Gemini API Key (Lead Brain)", geminiKey) { geminiKey = it; savedNotice = false }
                SecretKeyField("DeepSeek API Key (Token Optimizer)", deepSeekKey) { deepSeekKey = it; savedNotice = false }
                SecretKeyField("xAI API Key (Grok & Grok Bot)", xaiKey) { xaiKey = it; savedNotice = false }
                SecretKeyField("Anthropic API Key (Claude - Optional)", anthropicKey) { anthropicKey = it; savedNotice = false }
                SecretKeyField("OpenAI API Key (ChatGPT - Optional)", openAiKey) { openAiKey = it; savedNotice = false }
                Spacer(modifier = Modifier.height(6.dp))
                SecretKeyField("Optional: OpenRouter Fallback Key", openRouterKey) { openRouterKey = it; savedNotice = false }
            }
        }

        item {
            SectionCard(title = "GROK BOT APP & ACCOUNT SWITCHER (TOUCH + KEYBOARD)") {
                Text(
                    text = "Allows Delamain to open your Grok app, switch between already signed-in accounts, type prompts via Accessibility keyboard injection, and tap Send.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = grokAppPackage == "ai.x.grok",
                        onClick = { grokAppPackage = "ai.x.grok"; savedNotice = false },
                        label = { Text("Grok App") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                            selectedLabelColor = DelamainCyan,
                            containerColor = ObsidianSurface
                        )
                    )
                    FilterChip(
                        selected = grokAppPackage == "com.twitter.android",
                        onClick = { grokAppPackage = "com.twitter.android"; savedNotice = false },
                        label = { Text("X App") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                            selectedLabelColor = DelamainCyan,
                            containerColor = ObsidianSurface
                        )
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = grokAppPackage,
                    onValueChange = { grokAppPackage = it; savedNotice = false },
                    label = { Text("Target Grok App Package") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = grokAccounts,
                    onValueChange = { grokAccounts = it; savedNotice = false },
                    label = { Text("Signed-In Account Handles / Names (comma-separated)") },
                    placeholder = { Text("@personal, @work") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = grokWebhook,
                    onValueChange = { grokWebhook = it; savedNotice = false },
                    label = { Text("Optional Grok Bot Webhook URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = grokPrompt,
                    onValueChange = { grokPrompt = it; savedNotice = false },
                    label = { Text("Grok Bot System Persona") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            SectionCard(title = "DIRECT MODEL IDS") {
                ModelField("Gemini Lead Model", geminiModel) { geminiModel = it; savedNotice = false }
                ModelField("DeepSeek Optimizer Model", deepseekModel) { deepseekModel = it; savedNotice = false }
                ModelField("Grok Model", grokModel) { grokModel = it; savedNotice = false }
                ModelField("Grok Bot Model", grokBotModel) { grokBotModel = it; savedNotice = false }
                ModelField("Claude Model", claudeModel) { claudeModel = it; savedNotice = false }
                ModelField("ChatGPT Model", gptModel) { gptModel = it; savedNotice = false }
            }
        }

        item {
            SectionCard(title = "VOICE & BEHAVIOR") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Speak Delamain Responses Aloud", color = DelamainTextPrimary)
                        Text(
                            "Automatically reads replies with voice-synced avatar",
                            color = DelamainTextMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = autoSpeak,
                        onCheckedChange = {
                            autoSpeak = it
                            vault.voiceAutoSpeak = it
                        }
                    )
                }
            }
        }

        item {
            Button(
                onClick = {
                    vault.leadBrain = leadBrain
                    vault.deepSeekTokenOptimizer = deepSeekOptimizer
                    vault.geminiApiKey = geminiKey
                    vault.deepSeekApiKey = deepSeekKey
                    vault.xaiApiKey = xaiKey
                    vault.anthropicApiKey = anthropicKey
                    vault.openAiApiKey = openAiKey
                    vault.openRouterApiKey = openRouterKey
                    vault.grokAppPackage = grokAppPackage
                    vault.grokAccountsCsv = grokAccounts
                    vault.grokBotWebhookUrl = grokWebhook
                    vault.grokBotSystemPrompt = grokPrompt
                    vault.setModelId(SubCore.GEMINI, geminiModel)
                    vault.setModelId(SubCore.DEEPSEEK, deepseekModel)
                    vault.setModelId(SubCore.GROK, grokModel)
                    vault.setModelId(SubCore.GROK_BOT, grokBotModel)
                    vault.setModelId(SubCore.CLAUDE, claudeModel)
                    vault.setModelId(SubCore.CHATGPT, gptModel)
                    savedNotice = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = ObsidianBg),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (savedNotice) "Saved to Secure Vault ✓" else "Save Brain, Keys & Grok Settings", fontWeight = FontWeight.Bold)
            }
        }

        item {
            SectionCard(title = "GALAXY S25 ULTRA BRIDGE SETUP") {
                StatusLine("Notification / RCS Bridge", DelamainNotificationListener.isConnected)
                StatusLine("Accessibility (Touch, Grok & Play Store)", DelamainAccessibilityService.isConnected)
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = onRequestCorePermissions,
                    border = BorderStroke(1.dp, DelamainCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("1. Grant SMS, Call, Contacts & Mic Permissions", color = DelamainCyan)
                }
                Spacer(modifier = Modifier.height(6.dp))

                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    border = BorderStroke(1.dp, DelamainCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("2. Enable Notification Access (RCS & Messages)", color = DelamainCyan)
                }
                Spacer(modifier = Modifier.height(6.dp))

                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    border = BorderStroke(1.dp, DelamainCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("3. Enable Accessibility (Grok App & Play Store)", color = DelamainCyan)
                }
                Spacer(modifier = Modifier.height(6.dp))

                OutlinedButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    },
                    border = BorderStroke(1.dp, DelamainAmber),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("4. Set One UI Battery -> Unrestricted", color = DelamainAmber)
                }
                Spacer(modifier = Modifier.height(6.dp))

                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    },
                    border = BorderStroke(1.dp, DelamainTextMuted),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("5. Optional: Set Delamain as Digital Assistant", color = DelamainTextPrimary)
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onClearChat,
                border = BorderStroke(1.dp, DelamainAmber.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clear Local Chat Transcript", color = DelamainAmber)
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
        border = BorderStroke(1.dp, DelamainCyan.copy(alpha = 0.25f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                color = DelamainCyan,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun SecretKeyField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
    )
}

@Composable
private fun ModelField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
    )
}

@Composable
private fun StatusLine(label: String, active: Boolean) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Text(label, color = DelamainTextPrimary, style = MaterialTheme.typography.bodySmall)
        Text(
            text = if (active) "CONNECTED" else "INACTIVE",
            color = if (active) DelamainEmerald else DelamainAmber,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold
        )
    }
}
