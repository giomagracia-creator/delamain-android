package com.delamain.ops.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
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
import com.delamain.ops.data.SecureVault
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainEmerald
import com.delamain.ops.ui.theme.DelamainAlertRed
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary
import com.delamain.ops.ui.theme.ObsidianBg
import com.delamain.ops.ui.theme.ObsidianCard
import com.delamain.ops.ui.theme.ObsidianSurface

@Composable
fun SettingsScreen(
    onRequestCorePermissions: () -> Unit,
    onClearChat: () -> Unit,
    onTestVoice: () -> Unit,
    loadSkills: () -> List<com.delamain.ops.data.AppSkill> = { emptyList() },
    onSaveSkill: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteSkill: (String) -> Unit = {},
    earsReady: Boolean = false,
    earsProgress: Float? = null,
    onDownloadEars: () -> Unit = {},
    accurateReady: Boolean = false,
    accurateProgress: Float? = null,
    onDownloadAccurate: () -> Unit = {},
    speakerReady: Boolean = false,
    voiceTaught: Boolean = false,
    speakerProgress: Float? = null,
    voiceLesson: String? = null,
    onDownloadSpeaker: () -> Unit = {},
    onTeachVoice: () -> Unit = {},
    onForgetVoice: () -> Unit = {},
    listenEngine: String = "del",
    onSetListenEngine: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val vault = remember { DelamainApp.instance.vault }

    var anthropicKey by remember { mutableStateOf(vault.anthropicApiKey) }
    var claudeModel by remember { mutableStateOf(vault.claudeModel) }
    var grokAppPackage by remember { mutableStateOf(vault.grokAppPackage) }
    var grokAccounts by remember { mutableStateOf(vault.grokAccountsCsv) }
    var autoSpeak by remember { mutableStateOf(vault.voiceAutoSpeak) }
    var voiceStyle by remember { mutableStateOf(vault.voiceStyle) }
    var wakeWord by remember { mutableStateOf(vault.wakeWordWhileWorking) }
    var blockedPackages by remember { mutableStateOf(vault.blockedPackagesCsv) }
    var savedNotice by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        item { ScreenControlCard() }
        item {
            SectionCard(title = "BRAIN · CLAUDE") {
                Text(
                    text = "Delamain thinks with Claude. Paste your Anthropic API key from console.anthropic.com. It is encrypted on this phone and only ever sent to Anthropic.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecretKeyField("Anthropic API key", anthropicKey) { anthropicKey = it; savedNotice = false }
                if (vault.encryptionUnavailable) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Secure storage isn't available on this phone right now, so your key is kept in memory only and won't be saved. You'll need to paste it again after Del restarts.",
                        color = DelamainAmber,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Model", color = DelamainTextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    SecureVault.MODEL_CHOICES.forEach { (id, label) ->
                        FilterChip(
                            selected = claudeModel == id,
                            onClick = { claudeModel = id; savedNotice = false },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                                selectedLabelColor = DelamainCyan,
                                containerColor = ObsidianSurface
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = claudeModel,
                    onValueChange = { claudeModel = it; savedNotice = false },
                    label = { Text("Model ID (advanced)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            SectionCard(title = "AI APPS ON THIS PHONE") {
                Text(
                    text = "Delamain drives your other AI apps (Grok, ChatGPT, Gemini) through the screen using the accounts you're already signed into. No extra API keys.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ai.x.grok" to "Grok app", "com.twitter.android" to "X app").forEach { (pkg, label) ->
                        FilterChip(
                            selected = grokAppPackage == pkg,
                            onClick = { grokAppPackage = pkg; savedNotice = false },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                                selectedLabelColor = DelamainCyan,
                                containerColor = ObsidianSurface
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = grokAccounts,
                    onValueChange = { grokAccounts = it; savedNotice = false },
                    label = { Text("Grok accounts you're signed into (comma-separated)") },
                    placeholder = { Text("@personal, @work") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            var skillsVersion by remember { mutableStateOf(0) }
            val skillList = remember(skillsVersion) { loadSkills() }
            var openSkill by remember { mutableStateOf<String?>(null) }
            SectionCard(title = "APP SKILLS") {
                Text(
                    text = "Del's playbooks for driving your apps. Del reads one whenever it opens that app and adds tips as it learns. Tip: say \"Learn Grok\" and Del will explore the app and write its playbook.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                skillList.forEach { skill ->
                    val isOpen = openSkill == skill.packageName
                    Text(
                        text = (if (isOpen) "▾ " else "▸ ") + skill.title,
                        color = if (isOpen) DelamainCyan else DelamainTextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openSkill = if (isOpen) null else skill.packageName }
                            .padding(vertical = 8.dp)
                    )
                    if (isOpen) {
                        var body by remember(skill.packageName, skillsVersion) { mutableStateOf(skill.content) }
                        OutlinedTextField(
                            value = body,
                            onValueChange = { body = it },
                            label = { Text(skill.packageName) },
                            minLines = 6,
                            maxLines = 18,
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onSaveSkill(skill.packageName, skill.title, body)
                                    skillsVersion++
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = ObsidianBg)
                            ) { Text("Save") }
                            OutlinedButton(
                                onClick = {
                                    onDeleteSkill(skill.packageName)
                                    openSkill = null
                                    skillsVersion++
                                },
                                border = BorderStroke(1.dp, DelamainAmber)
                            ) { Text("Delete", color = DelamainAmber) }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                if (skillList.isEmpty()) {
                    Text("No playbooks yet.", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            SectionCard(title = "CONNECTORS") { ConnectorsPanel() }
        }

        item {
            SectionCard(title = "SPEED & HABITS") { HabitsPanel() }
        }

        item {
            SectionCard(title = "ROUTINES & WATCHES") { RoutinesPanel() }
        }

        item {
            SectionCard(title = "CREDITS") {
                Text(
                    "Speech: k2-fsa/sherpa-onnx (Apache-2.0), Silero VAD (MIT), NVIDIA Parakeet TDT 0.6B v2 (CC-BY-4.0). " +
                        "Animated emoji: Google Noto Emoji Animation (CC BY 4.0). Lottie by Airbnb (Apache-2.0).",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        item {
            SectionCard(title = "OFF-LIMITS APPS") {
                Text(
                    text = "Delamain never looks at or touches banking, payment, crypto, password-manager or authenticator apps. Add any other app's package name here (one per line or comma-separated).",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = blockedPackages,
                    onValueChange = { blockedPackages = it; savedNotice = false },
                    label = { Text("Extra blocked packages") },
                    placeholder = { Text("com.example.myhealthapp") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            SectionCard(title = "VOICE") {
                Text("Del's voice", color = DelamainTextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("boy" to "Robot boy", "chibi" to "Chibi", "natural" to "Natural").forEach { (id, label) ->
                        FilterChip(
                            selected = voiceStyle == id,
                            onClick = {
                                voiceStyle = id
                                vault.voiceStyle = id
                            },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                                selectedLabelColor = DelamainCyan,
                                containerColor = ObsidianSurface
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onTestVoice,
                    border = BorderStroke(1.dp, DelamainCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("▶ Test Del's voice", color = DelamainCyan)
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Listening engine", color = DelamainTextPrimary)
                Row(modifier = Modifier.padding(top = 4.dp)) {
                    listOf("del" to "Del's ears", "google" to "Google on-device").forEach { (key, label) ->
                        val on = listenEngine == key
                        OutlinedButton(
                            onClick = { onSetListenEngine(key) },
                            border = BorderStroke(1.dp, if (on) DelamainCyan else DelamainTextMuted),
                            modifier = Modifier.padding(end = 8.dp)
                        ) { Text((if (on) "✓ " else "") + label, color = if (on) DelamainCyan else DelamainTextMuted) }
                    }
                }
                Text(
                    if (listenEngine == "google") "Google's on-device recogniser: very accurate words. You can't talk over Del, and it can't tell your voice from others."
                    else "Del's ears: talk over him any time, ignores his own voice, can learn your voice. Commands fire the moment you finish them.",
                    color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text("Conversation engine", color = DelamainTextPrimary)
                Text(
                    if (earsReady) "On-device ears ready: no beeps, talk over Del any time and he stops."
                    else "Download Del's on-device ears (~70 MB, once, use Wi-Fi) so you can interrupt him naturally.",
                    color = DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                if (earsProgress != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { earsProgress },
                        color = DelamainCyan,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Downloading… ${(earsProgress * 100).toInt()}%", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
                } else if (!earsReady) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onDownloadEars,
                        border = BorderStroke(1.dp, DelamainCyan),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("⬇ Download conversation engine", color = DelamainCyan)
                    }
                }
                if (earsReady) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        if (accurateReady) "Accurate speech on: NVIDIA Parakeet re-reads each sentence you say (with punctuation)."
                        else "Accurate speech: a stronger model (NVIDIA Parakeet, ~660 MB, Wi-Fi) re-reads each sentence so Del catches your words.",
                        color = DelamainTextMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (accurateProgress != null) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { accurateProgress },
                            color = DelamainCyan,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                        )
                        Text("Downloading… ${(accurateProgress * 100).toInt()}%", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
                    } else if (!accurateReady) {
                        OutlinedButton(
                            onClick = onDownloadAccurate,
                            border = BorderStroke(1.dp, DelamainCyan),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                        ) { Text("⬇ Download accurate speech", color = DelamainCyan) }
                    }
                }
                if (earsReady) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Only my voice", color = DelamainTextPrimary)
                    Text(
                        when {
                            voiceTaught -> "✓ Del only listens to you: his own voice, videos and other people are ignored."
                            speakerReady -> "Teach Del your voice (3 short sentences) so he ignores videos, the TV and other people."
                            else -> "Download the voice model (~26 MB) so Del can learn your voice and ignore everything else."
                        },
                        color = DelamainTextMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    voiceLesson?.let { Text(it, color = DelamainCyan, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
                    when {
                        speakerProgress != null -> {
                            androidx.compose.material3.LinearProgressIndicator(progress = { speakerProgress }, color = DelamainCyan,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                        }
                        !speakerReady -> OutlinedButton(onClick = onDownloadSpeaker, border = BorderStroke(1.dp, DelamainCyan),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("⬇ Download voice model", color = DelamainCyan) }
                        voiceLesson == null -> Row(modifier = Modifier.padding(top = 6.dp)) {
                            OutlinedButton(onClick = onTeachVoice, border = BorderStroke(1.dp, DelamainCyan)) {
                                Text(if (voiceTaught) "Re-teach my voice" else "🎙 Teach Del my voice", color = DelamainCyan)
                            }
                            if (voiceTaught) androidx.compose.material3.TextButton(onClick = onForgetVoice) { Text("Forget", color = DelamainTextMuted) }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("\"Hey Del\" while working", color = DelamainTextPrimary)
                        Text(
                            "While a task runs, say \"Hey Del, …\" to add details or \"Hey Del, stop\".",
                            color = DelamainTextMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = wakeWord,
                        onCheckedChange = {
                            wakeWord = it
                            vault.wakeWordWhileWorking = it
                        }
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Speak replies aloud", color = DelamainTextPrimary)
                        Text(
                            "Reads Delamain's replies with the voice-synced avatar",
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
                    vault.claudeModel = claudeModel
                    vault.grokAppPackage = grokAppPackage
                    vault.grokAccountsCsv = grokAccounts
                    vault.blockedPackagesCsv = blockedPackages
                    com.delamain.ops.bridge.PolicyEngine.userBlockedPackages = vault.blockedPackages
                    savedNotice = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = ObsidianBg),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (savedNotice) "Saved ✓" else "Save", fontWeight = FontWeight.Bold)
            }
        }

        item {
            SectionCard(title = "GALAXY S25 ULTRA BRIDGE SETUP") {
                // Re-check every second so the status updates the moment you come back from Settings.
                val liveTick by produceState(0) { while (true) { kotlinx.coroutines.delay(1000); value++ } }
                key(liveTick) {
                    LiveStatusLine("SMS & calls (step 1)", com.delamain.ops.bridge.BridgeStatus.smsAndCalls(context))
                    LiveStatusLine("Notifications & replies (step 2)", com.delamain.ops.bridge.BridgeStatus.notifications(context))
                    LiveStatusLine("Screen control (step 3)", com.delamain.ops.bridge.BridgeStatus.accessibility(context))
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Greyed-out switch in step 2 or 3? Android restricts sideloaded apps. Open step 4 (App info), tap ⋮ in the top corner → Allow restricted settings, then try again.",
                    color = DelamainAmber,
                    style = MaterialTheme.typography.bodySmall
                )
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
                    Text("4. App info: Battery → Unrestricted, ⋮ → Allow restricted settings", color = DelamainAmber)
                }
                Spacer(modifier = Modifier.height(6.dp))
                val powerManager = remember { context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager }
                val batteryTick by produceState(0) { while (true) { kotlinx.coroutines.delay(1500); value++ } }
                val unrestricted = key(batteryTick) { powerManager.isIgnoringBatteryOptimizations(context.packageName) }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                    .setData(Uri.parse("package:${context.packageName}"))
                            )
                        }
                    },
                    enabled = !unrestricted,
                    border = BorderStroke(1.dp, if (unrestricted) DelamainEmerald else DelamainAmber),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (unrestricted) "Battery: unrestricted ✓" else "Let Del run in the background (one tap → Allow)",
                        color = if (unrestricted) DelamainEmerald else DelamainAmber
                    )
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
private fun LiveStatusLine(label: String, level: com.delamain.ops.bridge.BridgeStatus.Level) {
    val (text, color) = when (level) {
        com.delamain.ops.bridge.BridgeStatus.Level.ON -> "ON" to DelamainEmerald
        com.delamain.ops.bridge.BridgeStatus.Level.STUCK -> "STUCK · switch off & on" to DelamainAmber
        com.delamain.ops.bridge.BridgeStatus.Level.OFF -> "OFF" to DelamainAlertRed
    }
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
    ) {
        Text(label, color = DelamainTextPrimary, style = MaterialTheme.typography.bodySmall)
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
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
