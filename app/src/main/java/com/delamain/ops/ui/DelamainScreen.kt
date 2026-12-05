package com.delamain.ops.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.delamain.ops.data.ActionType
import com.delamain.ops.data.ChatMessage
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.data.EvaluatedAction
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary

// Glass palette for the home screen.
private val Void = Color(0xFF05070D)
private val VoidLift = Color(0xFF0B1020)
private val Glass = Color(0x14FFFFFF)
private val GlassStrong = Color(0x1FFFFFFF)
private val GlassEdge = Color(0x26FFFFFF)
private val Ice = Color(0xFFEAF6FF)
private val Violet = Color(0xFF8B7BFF)

@OptIn(ExperimentalLayoutApi::class)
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
    // While Del is working you can still send: it's passed to the running task as extra detail.
    val canSend = draft.isNotBlank() || (state.attachments.isNotEmpty() && !state.isBusy)
    val listState = rememberLazyListState()
    val keyboardOpen = WindowInsets.isImeVisible
    val mood = state.avatarState
    val moodTint by animateColorAsState(moodColor(mood), tween(500), label = "moodTint")

    // Del is big when you're just chatting, and shrinks out of the way while you type.
    val mascotSize by animateDpAsState(
        targetValue = when {
            keyboardOpen -> 96.dp
            state.messages.size > 3 -> 150.dp
            else -> 210.dp
        },
        animationSpec = spring(dampingRatio = 0.8f),
        label = "mascotSize"
    )

    LaunchedEffect(state.messages.size, keyboardOpen) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Void, VoidLift, Void)))
    ) {
        // Mood-coloured aura at the top of the screen.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .background(Brush.radialGradient(listOf(moodTint.copy(alpha = 0.16f), Color.Transparent)))
        )

        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar: wordmark + mood pill.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "DELAMAIN",
                    color = Ice,
                    fontWeight = FontWeight.Light,
                    letterSpacing = 6.sp,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Glass)
                        .border(1.dp, moodTint.copy(alpha = 0.5f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(moodTint)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(moodLabel(mood), color = Ice, fontSize = 12.sp, letterSpacing = 1.sp)
                }
            }

            // The mascot.
            // Tap Del to make him stop talking.
            Box(modifier = Modifier.align(Alignment.CenterHorizontally)) {
            DelMascot(
                state = mood,
                emotion = state.emotion,
                audioAmplitude = state.audioAmplitude,
                modifier = Modifier
                    .size(mascotSize)
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { if (mood == DelamainAvatarState.SPEAKING) onStopSpeaking() }
            )
                EmojiPopView(Modifier.align(Alignment.TopEnd), size = 48.dp)
            }

            // What Del is doing right now, with a Stop button.
            AnimatedVisibility(
                visible = state.isBusy || state.partialTranscript.isNotBlank(),
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(GlassStrong)
                        .border(1.dp, moodTint.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Text(
                        text = if (state.partialTranscript.isNotBlank()) "“${state.partialTranscript}”" else state.liveStep ?: "Thinking…",
                        color = Ice,
                        fontSize = 13.sp,
                        maxLines = 2,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (state.isBusy) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(DelamainAmber.copy(alpha = 0.18f))
                                .clickable { onStopTask() }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, tint = DelamainAmber, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Stop", color = DelamainAmber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // One-tap fix when Del can't see or touch the screen.
            val context = LocalContext.current
            val screenAccess by produceState(com.delamain.ops.bridge.BridgeStatus.Level.ON) {
                while (true) {
                    value = com.delamain.ops.bridge.BridgeStatus.accessibility(context)
                    kotlinx.coroutines.delay(1500)
                }
            }
            AnimatedVisibility(visible = screenAccess != com.delamain.ops.bridge.BridgeStatus.Level.ON && !keyboardOpen) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(DelamainAmber.copy(alpha = 0.12f))
                        .border(1.dp, DelamainAmber.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .clickable {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = if (screenAccess == com.delamain.ops.bridge.BridgeStatus.Level.STUCK)
                            "Screen control is on but stuck. Tap, then switch Delamain Ops off and on."
                        else
                            "Del can't see or touch your screen yet. Tap → Installed apps → Delamain Ops → On.",
                        color = Ice,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text("Fix", color = DelamainAmber, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            // Status banner (voice errors etc.).
            AnimatedVisibility(visible = !state.statusBanner.isNullOrBlank()) {
                Text(
                    text = state.statusBanner.orEmpty(),
                    color = Ice,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Glass)
                        .clickable { onDismissBanner() }
                        .padding(10.dp)
                )
            }

            // Conversation.
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                items(state.messages) { msg ->
                    ChatBubble(message = msg)
                }
            }

            // Photos waiting to be sent.
            if (state.attachments.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    state.attachments.forEachIndexed { index, uri ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(GlassStrong)
                                .clickable { onRemoveAttachment(uri) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("📷 Photo ${index + 1}", color = Ice, fontSize = 12.sp)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.Close, contentDescription = "Remove", tint = DelamainTextMuted, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }

            // Pick which AI(s) get the message, or run them as a team on a shared project.
            var pickedAis by remember { mutableStateOf(setOf<String>()) }
            var teamMode by remember { mutableStateOf(false) }
            AiTargetChips(
                picked = pickedAis,
                team = teamMode,
                onToggle = { a -> pickedAis = if (a in pickedAis) pickedAis - a else pickedAis + a },
                onToggleTeam = { teamMode = !teamMode }
            )

            // Floating input pill.
            InputPill(
                draft = draft,
                onDraftChange = { draft = it },
                canSend = canSend,
                mood = mood,
                moodTint = moodTint,
                live = state.liveConversation,
                onPickPhotos = onPickPhotos,
                onMic = { if (mood == DelamainAvatarState.SPEAKING && !state.liveConversation) onStopSpeaking() else onToggleMic() },
                onSend = {
                    onSendPrompt(AiApps.route(draft, pickedAis.toList(), teamMode))
                    draft = ""
                }
            )
        }
    }
}

@Composable
private fun InputPill(
    draft: String,
    onDraftChange: (String) -> Unit,
    canSend: Boolean,
    mood: DelamainAvatarState,
    moodTint: Color,
    live: Boolean,
    onPickPhotos: () -> Unit,
    onMic: () -> Unit,
    onSend: () -> Unit
) {
    val listening = mood == DelamainAvatarState.LISTENING || live
    val speaking = mood == DelamainAvatarState.SPEAKING

    Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xE6111726))
            .border(1.dp, if (listening) moodTint else GlassEdge, RoundedCornerShape(28.dp))
            .padding(4.dp)
    ) {
        IconButton(onClick = onPickPhotos, modifier = Modifier.size(46.dp)) {
            Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Attach photo", tint = DelamainTextMuted)
        }

        TextField(
            value = draft,
            onValueChange = onDraftChange,
            placeholder = { Text(if (live) "Live chat on — just talk" else "Ask Del anything…", color = DelamainTextMuted, fontSize = 15.sp, maxLines = 1) },
            minLines = 1,
            maxLines = 6,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = Ice,
                unfocusedTextColor = Ice,
                cursorColor = DelamainCyan
            ),
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
            modifier = Modifier.weight(1f)
        )

        IconButton(
            onClick = onMic,
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(if (listening || speaking) moodTint.copy(alpha = 0.25f) else Color.Transparent)
        ) {
            Icon(
                imageVector = if (listening || speaking) Icons.Default.Stop else Icons.Default.Mic,
                contentDescription = if (listening || speaking) "Stop" else "Talk to Del",
                tint = if (listening || speaking) moodTint else DelamainTextMuted
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        IconButton(
            onClick = onSend,
            enabled = canSend,
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(
                    if (canSend) Brush.linearGradient(listOf(DelamainCyan, Violet))
                    else Brush.linearGradient(listOf(Glass, Glass))
                )
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "Send",
                tint = if (canSend) Void else DelamainTextMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val isUser = message.role == "user"
    val isSystem = message.role == "system"
    val shape = if (isUser) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }

    Box(
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(shape)
                .background(
                    when {
                        isUser -> Brush.linearGradient(listOf(DelamainCyan.copy(alpha = 0.22f), Violet.copy(alpha = 0.22f)))
                        isSystem -> Brush.linearGradient(listOf(DelamainAmber.copy(alpha = 0.14f), DelamainAmber.copy(alpha = 0.08f)))
                        else -> Brush.linearGradient(listOf(Glass, Glass))
                    }
                )
                .border(1.dp, if (isUser) DelamainCyan.copy(alpha = 0.3f) else GlassEdge, shape)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (message.attachmentCount > 0) {
                Text(
                    text = "📷 ${message.attachmentCount} photo" + if (message.attachmentCount > 1) "s" else "",
                    color = DelamainCyan,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(3.dp))
            }
            // Long-press to select text, or tap the copy icon to copy the whole message.
            SelectionContainer {
                Text(
                    text = simpleMarkdown(message.content),
                    color = Ice,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp)
                )
            }
            val clipboard = LocalClipboardManager.current
            var copied by remember { mutableStateOf(false) }
            Text(
                text = if (copied) "Copied ✓" else "Copy",
                color = DelamainTextMuted,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(if (isUser) Alignment.End else Alignment.Start)
                    .padding(top = 4.dp)
                    .clickable {
                        clipboard.setText(AnnotatedString(message.content))
                        copied = true
                    }
            )
            if (!isUser && message.actionSummary.isNotBlank()) {
                var expanded by remember { mutableStateOf(false) }
                val lines = message.actionSummary.lines().filter { it.isNotBlank() }
                val failed = lines.count { it.startsWith("✗") }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (expanded) lines.joinToString("\n") else
                        "⚙ ${lines.size} action${if (lines.size == 1) "" else "s"}" + (if (failed > 0) " · $failed failed" else "") + "  ›",
                    color = if (failed > 0) DelamainAmber else DelamainTextMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.clickable { expanded = !expanded }
                )
            }
        }
    }
}

/** Renders the little markdown Claude uses: **bold**, "- " / "* " bullets, and "#" headings as bold lines. */
private fun simpleMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    raw.lines().forEachIndexed { index, original ->
        if (index > 0) append('\n')
        var line = original
        var headingLine = false
        when {
            line.trimStart().startsWith("#") -> {
                line = line.trimStart().trimStart('#').trimStart()
                headingLine = true
            }
            line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                line = "•  " + line.trimStart().substring(2)
            }
        }
        if (headingLine) pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
        val parts = line.split("**")
        parts.forEachIndexed { i, part ->
            // Odd parts sit between ** pairs; an unmatched trailing ** is left as plain text.
            if (i % 2 == 1 && (parts.size % 2 == 1 || i < parts.lastIndex)) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) }
            } else {
                append(part)
            }
        }
        if (headingLine) pop()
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
    Surface(
        color = Color(0xF0141A2A),
        border = BorderStroke(1.dp, DelamainAmber.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "OK to ${describeAction(evaluated)}?",
                color = Ice,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (evaluated.action.payload.isNotBlank() && evaluated.action.payload != "long") {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = evaluated.action.payload,
                    color = DelamainTextPrimary,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Glass)
                        .padding(10.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (alwaysAsk) "Messages, calls and installs always ask first."
                else "“Whole task” lets Del tap and type freely until this request is done.",
                color = DelamainTextMuted,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PillButton(
                    text = if (alwaysAsk) "Approve" else "Just this",
                    fill = Brush.linearGradient(listOf(Color(0xFF4DF2C4), Color(0xFF2BD49A))),
                    textColor = Void,
                    icon = true,
                    onClick = onApprove,
                    modifier = Modifier.weight(1f)
                )
                if (!alwaysAsk) {
                    PillButton(
                        text = "Whole task",
                        fill = Brush.linearGradient(listOf(DelamainCyan, Violet)),
                        textColor = Void,
                        onClick = onApproveTask,
                        modifier = Modifier.weight(1f)
                    )
                }
                PillButton(
                    text = "No",
                    fill = Brush.linearGradient(listOf(Glass, Glass)),
                    textColor = DelamainAmber,
                    onClick = onDeny,
                    modifier = Modifier.weight(0.7f)
                )
            }
        }
    }
}

@Composable
private fun PillButton(
    text: String,
    fill: Brush,
    textColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Boolean = false
) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(fill)
            .clickable { onClick() }
            .padding(vertical = 11.dp)
    ) {
        if (icon) {
            Icon(Icons.Default.Check, contentDescription = null, tint = textColor, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

private fun describeAction(evaluated: EvaluatedAction): String {
    val a = evaluated.action
    return when (a.type) {
        ActionType.SEND_SMS -> "text ${a.target}"
        ActionType.REPLY_NOTIFICATION -> "reply to ${a.target}"
        ActionType.PLACE_CALL -> "call ${a.target}"
        ActionType.OPEN_APP -> "open ${a.target}"
        ActionType.OPEN_LINK -> "open ${a.target.take(50)}"
        ActionType.UI_TAP_TEXT -> "tap \"${a.target}\""
        ActionType.UI_TYPE_TEXT -> "type on screen"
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
