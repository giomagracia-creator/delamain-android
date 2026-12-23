package com.delamain.ops.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.delamain.ops.DelamainApp
import com.delamain.ops.data.Routines
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary

/** Brain → Routines & watches: what Del runs on a schedule and what it's watching for. */
@Composable
fun RoutinesPanel() {
    val store = remember { DelamainApp.instance.routines }
    var version by remember { mutableStateOf(0) }
    val routines = remember(version) { store.routines() }
    val watches = remember(version) { store.watches() }
    Text(
        "Ask Del: \"every weekday at 8:00 give me my morning brief\" or \"tell me when ChatGPT finishes\".",
        color = DelamainTextMuted,
        style = MaterialTheme.typography.bodySmall
    )
    if (routines.none { it.prompt.startsWith("Morning brief") }) {
        TextButton(onClick = {
            store.addRoutine(MORNING_BRIEF, 7, 30, "daily")
            version++
        }) { Text("＋ Add morning brief (7:30 daily)", color = com.delamain.ops.ui.theme.DelamainCyan) }
    }
    if (routines.isEmpty() && watches.isEmpty()) {
        Text("Nothing scheduled.", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
    }
    routines.forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("⏰ " + Routines.describe(r), color = DelamainTextPrimary, style = MaterialTheme.typography.bodySmall)
                Routines.status(r.prompt).takeIf { it.isNotBlank() }?.let { Text(it, color = DelamainTextMuted, style = MaterialTheme.typography.labelSmall) }
            }
            TextButton(onClick = { store.removeRoutine(r.id); version++ }) { Text("✕", color = DelamainAmber) }
        }
    }
    watches.forEach { w ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("👀 ${w.app.ifBlank { "Any app" }}${if (w.contains.isNotBlank()) " · \"${w.contains}\"" else ""} → ${w.note}",
                color = DelamainTextPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { store.removeWatch(w.id); version++ }) { Text("✕", color = DelamainAmber) }
        }
    }
}

/** Built-in daily routine: only what matters from notifications and texts. */
const val MORNING_BRIEF = "Morning brief: use triage_notifications and read my recent texts and calls, then tell me only what " +
    "matters in up to 3 short lines (who needs a reply, anything time-sensitive). Skip the noise. Don't open other apps."
