package com.delamain.ops.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.net.Uri
import com.delamain.ops.data.ActionType
import com.delamain.ops.data.ChatMessage
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.data.EvaluatedAction
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainEmerald
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary
import com.delamain.ops.ui.theme.ObsidianBg
import com.delamain.ops.ui.theme.ObsidianCard
import com.delamain.ops.ui.theme.ObsidianSurface

@Composable
fun DelamainOpsScreen(
    state: DelamainUiState,
    onSendPrompt: (String) -> Unit,
    onPickPhotos: () -> Unit,
    onRemoveAttachment: (Uri) -> Unit,
    onStopTask: () -> Unit,
    onToggleMic: () -> Unit,
    onStopSpeaking: () -> Unit,
    onApproveAction: () -> Unit,
    onApproveTask: () -> Unit,
    onDenyAction: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
    val canSend = (draft.isNotBlank() || state.attachments.isNotEmpty()) && !state.isBusy
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // Holographic Delamain Core Header
        HologramAvatar(
            avatarState = state.avatarState,
            audioAmplitude = state.audioAmplitude,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 6.dp)
        )

        // Live narration while Delamain works
        AnimatedVisibility(visible = state.isBusy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
            ) {
                Text(
                    text = state.liveStep ?: "Working…",
                    color = DelamainCyan,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onStopTask,
                    border = BorderStroke(1.dp, DelamainAmber),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, tint = DelamainAmber, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Stop", color = DelamainAmber, fontSize = 12.sp)
                }
            }
        }

        // Status / Voice Banner
        AnimatedVisibility(visible = !state.statusBanner.isNullOrBlank()) {
            Surface(
                color = ObsidianCard,
                border = BorderStroke(1.dp, DelamainCyan.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clickable { onDismissBanner() }
            ) {
                Text(
                    text = state.statusBanner.orEmpty(),
                    color = DelamainTextPrimary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // Tier-2 Action Approval Gate
        state.pendingApproval?.let { pending ->
            ApprovalCard(
                evaluated = pending,
                alwaysAsk = state.pendingAlwaysAsk,
                onApprove = onApproveAction,
                onApproveTask = onApproveTask,
                onDeny = onDenyAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        // Conversation Feed
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            items(state.messages) { msg ->
                ChatBubble(message = msg)
            }
        }

        // Live Partial Speech Transcript Indicator
        if (state.partialTranscript.isNotBlank()) {
            Text(
                text = "Hearing: \"${state.partialTranscript}\"",
                color = DelamainEmerald,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // Attached photos waiting to be sent
        if (state.attachments.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                state.attachments.forEachIndexed { index, uri ->
                    InputChip(
                        selected = false,
                        onClick = { onRemoveAttachment(uri) },
                        label = { Text("Photo ${index + 1}", fontSize = 12.sp) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(14.dp)) }
                    )
                }
            }
        }

        // Bottom Command Bar
        Surface(
            color = ObsidianSurface,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = {
                        if (state.avatarState == DelamainAvatarState.SPEAKING) {
                            onStopSpeaking()
                        } else {
                            onToggleMic()
                        }
                    },
                    modifier = Modifier
                        .size(46.dp)
                        .background(
                            color = when (state.avatarState) {
                                DelamainAvatarState.LISTENING -> DelamainEmerald
                                DelamainAvatarState.SPEAKING -> DelamainAmber
                                else -> DelamainCyan.copy(alpha = 0.18f)
                            },
                            shape = CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (state.avatarState == DelamainAvatarState.LISTENING ||
                            state.avatarState == DelamainAvatarState.SPEAKING
                        ) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Voice Command",
                        tint = if (state.avatarState == DelamainAvatarState.LISTENING ||
                            state.avatarState == DelamainAvatarState.SPEAKING
                        ) ObsidianBg else DelamainCyan
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(onClick = onPickPhotos, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Attach photo", tint = DelamainCyan)
                }

                Spacer(modifier = Modifier.width(4.dp))

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = "Ask Delamain anything…",
                            color = DelamainTextMuted,
                            fontSize = 13.sp
                        )
                    },
                    minLines = 1,
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DelamainCyan,
                        unfocusedBorderColor = DelamainTextMuted.copy(alpha = 0.3f),
                        focusedTextColor = DelamainTextPrimary,
                        unfocusedTextColor = DelamainTextPrimary,
                        cursorColor = DelamainCyan
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    onClick = {
                        if (draft.isNotBlank() || state.attachments.isNotEmpty()) {
                            onSendPrompt(draft)
                            draft = ""
                        }
                    },
                    enabled = canSend,
                    modifier = Modifier
                        .size(46.dp)
                        .background(
                            color = if (canSend) DelamainCyan else ObsidianCard,
                            shape = CircleShape
                        )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (canSend) ObsidianBg else DelamainTextMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val isUser = message.role == "user"
    val isSystem = message.role == "system"

    Column(
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth()
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = when {
                    isUser -> DelamainCyan.copy(alpha = 0.16f)
                    isSystem -> DelamainAmber.copy(alpha = 0.14f)
                    else -> ObsidianCard
                }
            ),
            border = BorderStroke(
                1.dp,
                when {
                    isUser -> DelamainCyan.copy(alpha = 0.5f)
                    isSystem -> DelamainAmber.copy(alpha = 0.5f)
                    else -> DelamainTextMuted.copy(alpha = 0.2f)
                }
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.86f else 0.96f)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (message.attachmentCount > 0) {
                    Text(
                        text = "📎 ${message.attachmentCount} photo" + if (message.attachmentCount > 1) "s" else "",
                        color = DelamainCyan,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }

                Text(
                    text = message.content,
                    color = DelamainTextPrimary,
                    style = MaterialTheme.typography.bodyMedium
                )

            }
        }
    }
}

@Composable
private fun ApprovalCard(
    evaluated: EvaluatedAction,
    alwaysAsk: Boolean,
    onApprove: () -> Unit,
    onApproveTask: () -> Unit,
    onDeny: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
        border = BorderStroke(1.5.dp, DelamainAmber),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = DelamainAmber, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "OK to ${describeAction(evaluated)}?",
                    color = DelamainAmber,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (alwaysAsk) "Sends, calls and installs always ask." else "\"Whole task\" lets me tap and type freely until this request is done.",
                color = DelamainTextMuted,
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                text = "Target: ${evaluated.action.target}",
                color = DelamainTextPrimary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold
            )
            if (evaluated.action.payload.isNotBlank()) {
                Text(
                    text = "Payload: ${evaluated.action.payload}",
                    color = DelamainTextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onApprove,
                    colors = ButtonDefaults.buttonColors(containerColor = DelamainEmerald, contentColor = ObsidianBg),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (alwaysAsk) "Approve" else "Just this", fontWeight = FontWeight.Bold)
                }
                if (!alwaysAsk) {
                    Button(
                        onClick = onApproveTask,
                        colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = ObsidianBg),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Whole task", fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = onDeny,
                    border = BorderStroke(1.dp, DelamainAmber),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, tint = DelamainAmber, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Deny", color = DelamainAmber)
                }
            }
        }
    }
}

private fun describeAction(evaluated: EvaluatedAction): String {
    val a = evaluated.action
    return when (a.type) {
        ActionType.SEND_SMS -> "text ${a.target}"
        ActionType.REPLY_NOTIFICATION -> "reply to ${a.target}"
        ActionType.PLACE_CALL -> "call ${a.target}"
        ActionType.OPEN_APP -> "open ${a.target}"
        ActionType.UI_TAP_TEXT -> "tap \"${a.target}\""
        ActionType.UI_TYPE_TEXT -> "type \"${a.payload.take(40)}\""
        ActionType.UI_TAP_ELEMENT, ActionType.UI_TAP_POINT -> "tap on screen"
        ActionType.UI_SWIPE -> "swipe on screen"
        ActionType.UI_SCROLL -> "scroll ${a.target}"
        ActionType.UI_PRESS_BUTTON -> "press ${a.target}"
        ActionType.DRIVE_GROK_APP, ActionType.TRIGGER_GROK_BOT -> "ask Grok"
        ActionType.INSTALL_PLAY_APP -> "install ${a.target}"
        ActionType.UNINSTALL_APP -> "uninstall ${a.target}"
        else -> a.type.name.lowercase().replace('_', ' ')
    }
}
