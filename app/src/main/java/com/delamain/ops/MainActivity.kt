package com.delamain.ops

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.lifecycle.viewmodel.compose.viewModel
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

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        runCatching { DelamainForegroundService.start(this) }

        setContent {
            DelamainTheme {
                val vm: DelamainViewModel = viewModel()
                val state by vm.uiState.collectAsState()
                var selectedTab by remember { mutableIntStateOf(0) }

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

                Scaffold(
                    containerColor = ObsidianBg,
                    bottomBar = {
                        NavigationBar(containerColor = ObsidianSurface) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Hub, contentDescription = "Ops") },
                                label = { Text("Delamain") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = DelamainCyan,
                                    selectedTextColor = DelamainCyan,
                                    unselectedIconColor = DelamainTextMuted,
                                    unselectedTextColor = DelamainTextMuted,
                                    indicatorColor = DelamainCyan.copy(alpha = 0.16f)
                                )
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = {
                                    vm.refreshLocalStores()
                                    selectedTab = 1
                                },
                                icon = { Icon(Icons.Default.Memory, contentDescription = "Memory") },
                                label = { Text("Activity") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = DelamainCyan,
                                    selectedTextColor = DelamainCyan,
                                    unselectedIconColor = DelamainTextMuted,
                                    unselectedTextColor = DelamainTextMuted,
                                    indicatorColor = DelamainCyan.copy(alpha = 0.16f)
                                )
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                                label = { Text("Brain") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = DelamainCyan,
                                    selectedTextColor = DelamainCyan,
                                    unselectedIconColor = DelamainTextMuted,
                                    unselectedTextColor = DelamainTextMuted,
                                    indicatorColor = DelamainCyan.copy(alpha = 0.16f)
                                )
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
                            modifier = Modifier.padding(innerPadding)
                        )
                        1 -> MemoryAndLogsScreen(
                            state = state,
                            onAddMemory = vm::addManualMemory,
                            onDeleteMemory = vm::deleteMemory,
                            modifier = Modifier.padding(innerPadding)
                        )
                        2 -> SettingsScreen(
                            onRequestCorePermissions = requestPermissions,
                            onClearChat = vm::clearChat,
                            modifier = Modifier.padding(innerPadding)
                        )
                    }
                }
            }
        }
    }
}
