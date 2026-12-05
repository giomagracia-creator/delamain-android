package com.delamain.ops

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.delamain.ops.bridge.OverlayBus
import com.delamain.ops.bridge.OverlayCommand

/**
 * A small text box that pops up over whatever app you're in, opened from Del's floating controls.
 * It's a real window of Delamain's own, so the keyboard types here (not into the app underneath).
 * Tap outside to close.
 */
class QuickInputActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var text by remember { mutableStateOf("") }
            var pickedAis by remember { mutableStateOf(setOf<String>()) }
            var teamMode by remember { mutableStateOf(false) }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            val busy = OverlayBus.state.value.isBusy

            fun send() {
                if (text.isNotBlank()) OverlayBus.commands.tryEmit(
                    OverlayCommand.SendText(com.delamain.ops.ui.AiApps.route(text, pickedAis.toList(), teamMode))
                )
                finish()
            }

            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() }
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                androidx.compose.foundation.layout.Column {
                com.delamain.ops.ui.AiTargetChips(
                    picked = pickedAis,
                    team = teamMode,
                    onToggle = { a -> pickedAis = if (a in pickedAis) pickedAis - a else pickedAis + a },
                    onToggleTeam = { teamMode = !teamMode }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(Color(0xF2111726))
                        .border(1.dp, Color(0x5500E5FF), RoundedCornerShape(26.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                        .padding(4.dp)
                ) {
                    TextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = {
                            Text(if (busy) "Add details for Del…" else "Tell Del something…", color = Color(0xFF8FA3B8), fontSize = 15.sp)
                        },
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = Color(0xFFEAF6FF),
                            unfocusedTextColor = Color(0xFFEAF6FF),
                            cursorColor = Color(0xFF00E5FF)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focus)
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0x1FFFFFFF))
                            .clickable {
                                OverlayBus.commands.tryEmit(OverlayCommand.ToggleMic)
                                finish()
                            }
                    ) { Icon(Icons.Default.Mic, contentDescription = "Talk to Del", tint = Color(0xFFEAF6FF)) }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF00E5FF), Color(0xFF8B7BFF))))
                            .clickable { send() }
                    ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Color(0xFF05070D), modifier = Modifier.size(20.dp)) }
                }
                }
            }
        }
    }
}
