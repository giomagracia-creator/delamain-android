package com.delamain.ops.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainEmerald
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary
import com.delamain.ops.ui.theme.ObsidianBg
import com.delamain.ops.ui.theme.ObsidianCard

@Composable
fun MemoryAndLogsScreen(
    state: DelamainUiState,
    onAddMemory: (String, String) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onResolveIssue: (Long) -> Unit = {},
    onRunSelfTest: () -> Unit = {},
    onWontFixIssue: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val lessons = state.memories.filter { it.category == "lesson" }
    val issues = state.memories.filter { it.category == "issue" }
    var newFact by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("project") }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        item {
            Text(
                text = "IMPROVEMENTS",
                color = DelamainCyan,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Del saves a lesson whenever you correct him or say you don't like something, and reads them before every reply. Issues are pain points he logged.",
                color = DelamainTextMuted,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text("Lessons (${lessons.size})", color = DelamainTextPrimary, fontWeight = FontWeight.SemiBold)
            if (lessons.isEmpty()) Text("None yet. Tell Del what you don't like and he'll learn it.", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
            lessons.forEach { note ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("• ${note.content}", color = DelamainTextPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("✕", color = DelamainTextMuted, modifier = Modifier.clickable { onDeleteMemory(note.id) }.padding(8.dp))
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            // Big, bold self-test button: Del checks every fix and ticks off the issue log.
            Button(
                onClick = onRunSelfTest,
                colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = androidx.compose.ui.graphics.Color(0xFF041018)),
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(vertical = 18.dp),
                modifier = Modifier.fillMaxWidth().height(64.dp)
            ) {
                Text("🧪  TEST ALL FIXES", fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Issue log (${issues.count { !it.content.startsWith("✅") && !it.content.startsWith("🚫") }} open)", color = DelamainTextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (issues.isNotEmpty() || lessons.isNotEmpty()) {
                    Text(
                        "Copy all",
                        color = DelamainCyan,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clickable {
                                val text = buildString {
                                    appendLine("Delamain feedback log")
                                    appendLine("Lessons:")
                                    lessons.forEach { appendLine("- ${it.content}") }
                                    appendLine("Issues:")
                                    issues.forEach { appendLine("- ${it.content}") }
                                }
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                            }
                            .padding(6.dp)
                    )
                }
            }
            if (issues.isEmpty()) Text("No issues logged.", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
            issues.forEach { note ->
                val fixed = note.content.startsWith("✅") || note.content.startsWith("🚫")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(
                        note.content,
                        color = if (fixed) DelamainTextMuted else DelamainAmber,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    if (!fixed) Text("Fixed", color = DelamainCyan, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clickable { onResolveIssue(note.id) }.padding(8.dp))
                    if (!fixed) Text("Won't fix", color = DelamainTextMuted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clickable { onWontFixIssue(note.id) }.padding(8.dp))
                    Text("✕", color = DelamainTextMuted, modifier = Modifier.clickable { onDeleteMemory(note.id) }.padding(8.dp))
                }
            }
        }

        item {
            Text(
                text = "SHARED PERSISTENT MEMORY",
                color = DelamainCyan,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Facts Del remembers about you and your projects.",
                color = DelamainTextMuted,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = newFact,
                    onValueChange = { newFact = it },
                    placeholder = { Text("Add project, contact, or preference...") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(
                    onClick = {
                        if (newFact.isNotBlank()) {
                            onAddMemory(category, newFact)
                            newFact = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelamainCyan, contentColor = ObsidianBg)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add")
                }
            }
        }

        items(state.memories.filter { it.category != "lesson" && it.category != "issue" }, key = { "mem_${it.id}" }) { note ->
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                border = BorderStroke(1.dp, DelamainCyan.copy(alpha = 0.25f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = note.category.uppercase(),
                            color = DelamainCyan,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = note.content,
                            color = DelamainTextPrimary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    IconButton(onClick = { onDeleteMemory(note.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = DelamainTextMuted)
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "CAPTURED RCS / SMS / APP NOTIFICATIONS (${state.incomingEvents.size})",
                color = DelamainEmerald,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        items(state.incomingEvents.take(15), key = { "ev_${it.id}" }) { ev ->
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "${ev.sender} • ${ev.sourceApp}" + if (ev.canDirectReply) " [Direct Reply Ready]" else "",
                        color = DelamainEmerald,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = ev.message,
                        color = DelamainTextPrimary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "SAFETY & ACTION AUDIT LOG (${state.auditLog.size})",
                color = DelamainAmber,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        items(state.auditLog.take(20), key = { "aud_${it.id}" }) { entry ->
            Card(
                colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "${entry.status} • ${entry.actionType} (${entry.tier})",
                        color = DelamainAmber,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Target: ${entry.target} — ${entry.detail}",
                        color = DelamainTextMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
