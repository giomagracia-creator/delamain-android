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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.delamain.ops.data.ChatMessage
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.data.EvaluatedAction
import com.delamain.ops.data.OperationMode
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
    onSelectMode: (OperationMode) -> Unit,
    onSendPrompt: (String) -> Unit,
    onToggleMic: () -> Unit,
    onStopSpeaking: () -> Unit,
    onApproveAction: () -> Unit,
    onDenyAction: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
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
            activeCores = state.activeCores,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 6.dp)
        )

        // Sub-Core / Mode Selector Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OperationMode.entries.forEach { mode ->
                val selected = state.operationMode == mode
                FilterChip(
                    selected = selected,
                    onClick = { onSelectMode(mode) },
                    label = {
                        Text(
                            text = mode.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = DelamainCyan.copy(alpha = 0.22f),
                        selectedLabelColor = DelamainCyan,
                        containerColor = ObsidianSurface,
                        labelColor = DelamainTextMuted
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (selected) DelamainCyan else DelamainTextMuted.copy(alpha = 0.25f)
                    )
                )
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
                onApprove = onApproveAction,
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

                Spacer(modifier = Modifier.width(8.dp))

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = "Command Delamain (SMS, calls, Claude, Grok...)",
                            color = DelamainTextMuted,
                            fontSize = 13.sp
                        )
                    },
                    maxLines = 3,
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
                        if (draft.isNotBlank()) {
                            onSendPrompt(draft)
                            draft = ""
                        }
                    },
                    enabled = draft.isNotBlank() && !state.isBusy,
                    modifier = Modifier
                        .size(46.dp)
                        .background(
                            color = if (draft.isNotBlank() && !state.isBusy) DelamainCyan else ObsidianCard,
                            shape = CircleShape
                        )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (draft.isNotBlank() && !state.isBusy) ObsidianBg else DelamainTextMuted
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
    var showCouncilDetails by remember { mutableStateOf(false) }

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
                if (!isUser && message.activeCores.isNotEmpty()) {
                    Text(
                        text = "DELAMAIN // ${message.activeCores.joinToString(" + ") { it.displayName.uppercase() }}",
                        color = DelamainCyan,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }

                Text(
                    text = message.content,
                    color = DelamainTextPrimary,
                    style = MaterialTheme.typography.bodyMedium
                )

                if (message.councilOpinions.size > 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (showCouncilDetails) "Hide Sub-Core Breakdown ▲" else "Inspect ${message.councilOpinions.size} Sub-Core Reports ▼",
                        color = DelamainCyan,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { showCouncilDetails = !showCouncilDetails }
                    )
                    AnimatedVisibility(visible = showCouncilDetails) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            message.councilOpinions.forEach { op ->
                                Surface(
                                    color = ObsidianSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(
                                            text = "${op.core.displayName} (${op.latencyMs}ms)",
                                            color = if (op.isError) DelamainAmber else DelamainCyan,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = op.content,
                                            color = DelamainTextMuted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(
    evaluated: EvaluatedAction,
    onApprove: () -> Unit,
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
                    text = "APPROVE ACTION: ${evaluated.action.type.name}",
                    color = DelamainAmber,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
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
                    Text("Approve", fontWeight = FontWeight.Bold)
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
