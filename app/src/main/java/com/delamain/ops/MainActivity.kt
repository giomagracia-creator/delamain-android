package com.delamain.ops

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import com.delamain.ops.bridge.DelamainForegroundService
import com.delamain.ops.ui.DelamainOpsScreen
import com.delamain.ops.ui.DelamainViewModel
import com.delamain.ops.ui.MemoryAndLogsScreen
import com.delamain.ops.ui.SettingsScreen
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTheme
import com.delamain.ops.ui.theme.ObsidianBg
import com.delamain.ops.ui.theme.ObsidianSurface

@OptIn(ExperimentalLayoutApi::class)
class MainActivity : ComponentActivity() {

    companion object {
        /** A request to run when opened from a routine or heads-up notification. */
        const val EXTRA_PROMPT = "del_prompt"
        /** Opens a tab directly: 0 Del, 1 Activity, 2 Brain. */
        const val EXTRA_TAB = "del_tab"
        /** Set by an intent; the tab row picks it up. */
        val requestedTab = kotlinx.coroutines.flow.MutableStateFlow(-1)
    }

    private fun runPromptFrom(intent: android.content.Intent?) {
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it >= 0 }?.let { requestedTab.value = it; intent.removeExtra(EXTRA_TAB) }
        if (intent?.data?.scheme == "delamain") {
            requestedTab.value = when (intent.data?.host) { "brain", "connectors" -> 2; "activity" -> 1; else -> 0 }
        }
        val prompt = intent?.getStringExtra(EXTRA_PROMPT)?.takeIf { it.isNotBlank() } ?: return
        intent.removeExtra(EXTRA_PROMPT)
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1200) // let Del's brain start listening first
            com.delamain.ops.bridge.OverlayBus.commands.emit(com.delamain.ops.bridge.OverlayCommand.SendText(prompt))
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        runPromptFrom(intent)
    }

    override fun onStart() {
        super.onStart()
        com.delamain.ops.bridge.OverlayBus.appVisible.value = true
    }

    override fun onStop() {
        com.delamain.ops.bridge.OverlayBus.appVisible.value = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        runCatching { DelamainForegroundService.start(this) }
        runPromptFrom(intent)

        enableEdgeToEdge()
        setContent {
            DelamainTheme {
                val vm: DelamainViewModel = viewModel()
                val state by vm.uiState.collectAsState()
                var selectedTab by remember { mutableIntStateOf(0) }
                val wantTab by requestedTab.collectAsState()
                androidx.compose.runtime.LaunchedEffect(wantTab) {
                    if (wantTab >= 0) { selectedTab = wantTab; requestedTab.value = -1 }
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    vm.refreshLocalStores()
                }

                val photoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickMultipleVisualMedia(5)
                ) { uris -> vm.addAttachments(uris) }

                val pickPhotos = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }

                val requestPermissions = {
                    val perms = mutableListOf(
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.READ_SMS,
                        Manifest.permission.SEND_SMS,
                        Manifest.permission.READ_CALL_LOG,
                        Manifest.permission.CALL_PHONE,
                        Manifest.permission.READ_CONTACTS
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        perms.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permissionLauncher.launch(perms.toTypedArray())
                }

                val keyboardOpen = WindowInsets.isImeVisible
                Scaffold(
                    containerColor = ObsidianBg,
                    bottomBar = {
                        // Floating glass tab pill; hidden while typing so the input sits right on the keyboard.
                        if (!keyboardOpen) {
                            GlassTabBar(
                                selected = selectedTab,
                                onSelect = { tab ->
                                    if (tab == 1) vm.refreshLocalStores()
                                    selectedTab = tab
                                }
                            )
                        }
                    }
                ) { innerPadding ->
                    when (selectedTab) {
                        0 -> DelamainOpsScreen(
                            state = state,
                            onSendPrompt = vm::sendUserPrompt,
                            onPickPhotos = pickPhotos,
                            onRemoveAttachment = vm::removeAttachment,
                            onStopTask = vm::stopTask,
                            onToggleMic = vm::toggleVoiceInput,
                            onStopSpeaking = vm::stopSpeaking,
                            onApproveAction = vm::approvePendingAction,
                            onApproveTask = vm::approveWholeTask,
                            onDenyAction = vm::denyPendingAction,
                            onDismissBanner = vm::dismissBanner,
                            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                        )
                        1 -> MemoryAndLogsScreen(
                            state = state,
                            onAddMemory = vm::addManualMemory,
                            onDeleteMemory = vm::deleteMemory,
                            onResolveIssue = vm::resolveIssue,
                            onWontFixIssue = vm::wontFixIssue,
                            onRunSelfTest = vm::runSelfTest,
                            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                        )
                        2 -> SettingsScreen(
                            onRequestCorePermissions = requestPermissions,
                            onClearChat = vm::clearChat,
                            onTestVoice = vm::testVoice,
                            loadSkills = vm::skillList,
                            onSaveSkill = vm::saveSkillText,
                            onDeleteSkill = vm::deleteSkill,
                            earsReady = state.earsReady,
                            earsProgress = state.earsProgress,
                            onDownloadEars = vm::downloadEars,
                            accurateReady = state.accurateReady,
                            accurateProgress = state.accurateProgress,
                            onDownloadAccurate = vm::downloadAccurate,
                            speakerReady = state.speakerReady,
                            voiceTaught = state.voiceTaught,
                            speakerProgress = state.speakerProgress,
                            voiceLesson = state.voiceLesson,
                            onDownloadSpeaker = vm::downloadSpeaker,
                            onTeachVoice = vm::teachVoice,
                            onForgetVoice = vm::forgetVoice,
                            listenEngine = state.listenEngine,
                            onSetListenEngine = vm::setListenEngine,
                            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassTabBar(selected: Int, onSelect: (Int) -> Unit) {
    val tabs = listOf(
        Triple("Del", Icons.Default.Hub, 0),
        Triple("Activity", Icons.Default.Memory, 1),
        Triple("Brain", Icons.Default.Settings, 2)
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 8.dp, top = 2.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color(0xE6111726))
                .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(50))
                .padding(5.dp)
        ) {
            tabs.forEach { (label, icon, index) ->
                val active = selected == index
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) DelamainCyan.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { onSelect(index) }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Icon(icon, contentDescription = label, tint = if (active) DelamainCyan else DelamainTextMuted, modifier = Modifier.size(20.dp))
                    if (active) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(label, color = DelamainCyan, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
