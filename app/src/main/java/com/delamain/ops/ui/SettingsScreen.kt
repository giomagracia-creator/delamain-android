package com.delamain.ops.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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

    // Direct provider API keys
    var anthropicKey by remember { mutableStateOf(vault.anthropicApiKey) }
    var xaiKey by remember { mutableStateOf(vault.xaiApiKey) }
    var openAiKey by remember { mutableStateOf(vault.openAiApiKey) }
    var deepSeekKey by remember { mutableStateOf(vault.deepSeekApiKey) }
    var openRouterKey by remember { mutableStateOf(vault.openRouterApiKey) }

    // Grok App & Account Switcher
    var grokAppPackage by remember { mutableStateOf(vault.grokAppPackage) }
    var grokAccounts by remember { mutableStateOf(vault.grokAccountsCsv) }
    var grokWebhook by remember { mutableStateOf(vault.grokBotWebhookUrl) }
    var grokPrompt by remember { mutableStateOf(vault.grokBotSystemPrompt) }

    // Model IDs
    var claudeModel by remember { mutableStateOf(vault.getModelId(SubCore.CLAUDE)) }
    var grokModel by remember { mutableStateOf(vault.getModelId(SubCore.GROK)) }
    var grokBotModel by remember { mutableStateOf(vault.getModelId(SubCore.GROK_BOT)) }
    var gptModel by remember { mutableStateOf(vault.getModelId(SubCore.CHATGPT)) }
    var deepseekModel by remember { mutableStateOf(vault.getModelId(SubCore.DEEPSEEK)) }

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
            SectionCard(title = "DIRECT AI PROVIDER API KEYS (0% MIDDLEMAN FEE)") {
                Text(
                    text = "Paste your direct API keys below. Stored encrypted in Android Keystore on your Galaxy S25 Ultra. Council Mode automatically uses every provider you configure.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecretKeyField("Claude (Anthropic API Key)", anthropicKey) { anthropicKey = it; savedNotice = false }
                SecretKeyField("Grok / Grok Bot (xAI API Key)", xaiKey) { xaiKey = it; savedNotice = false }
                SecretKeyField("ChatGPT (OpenAI API Key)", openAiKey) { openAiKey = it; savedNotice = false }
                SecretKeyField("DeepSeek API Key", deepSeekKey) { deepSeekKey = it; savedNotice = false }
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
                ModelField("Claude Model", claudeModel) { claudeModel = it; savedNotice = false }
                ModelField("Grok Model", grokModel) { grokModel = it; savedNotice = false }
                ModelField("Grok Bot Model", grokBotModel) { grokBotModel = it; savedNotice = false }
                ModelField("ChatGPT Model", gptModel) { gptModel = it; savedNotice = false }
                ModelField("DeepSeek Model", deepseekModel) { deepseekModel = it; savedNotice = false }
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
                    vault.anthropicApiKey = anthropicKey
                    vault.xaiApiKey = xaiKey
                    vault.openAiApiKey = openAiKey
                    vault.deepSeekApiKey = deepSeekKey
                    vault.openRouterApiKey = openRouterKey
                    vault.grokAppPackage = grokAppPackage
                    vault.grokAccountsCsv = grokAccounts
                    vault.grokBotWebhookUrl = grokWebhook
                    vault.grokBotSystemPrompt = grokPrompt
                    vault.setModelId(SubCore.CLAUDE, claudeModel)
                    vault.setModelId(SubCore.GROK, grokModel)
                    vault.setModelId(SubCore.GROK_BOT, grokBotModel)
                    vault.setModelId(SubCore.CHATGPT, gptModel)
                    vault.setModelId(SubCore.DEEPSEEK, deepseekModel)
                    savedNotice = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = ObsidianBg),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (savedNotice) "Saved to Secure Vault ✓" else "Save Keys & Grok App Settings", fontWeight = FontWeight.Bold)
            }
        }

        item {
            SectionCard(title = "GALAXY S25 ULTRA BRIDGE SETUP") {
                StatusLine("Notification / RCS Bridge", DelamainNotificationListener.isConnected)
                StatusLine("Accessibility Touch & Keyboard Bridge", DelamainAccessibilityService.isConnected)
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
                    Text("3. Enable Accessibility (Touch, Keyboard & Grok App)", color = DelamainCyan)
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
