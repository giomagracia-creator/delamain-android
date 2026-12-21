package com.delamain.ops.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.delamain.ops.DelamainApp
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary

/** Brain → Speed & habits: Fastest mode, step recording, usage access, saved routes and forget buttons. */
@Composable
fun HabitsPanel() {
    val context = LocalContext.current
    val h = remember { DelamainApp.instance.habits }
    var v by remember { mutableIntStateOf(0) }
    val routes = remember(v) { h.routes() }
    val steps = remember(v) { h.stepCount() }
    val frequent = remember(v) { runCatching { h.frequentNow(5) }.getOrDefault(emptyList()) }

    @Composable
    fun Toggle(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text(title, color = DelamainTextPrimary)
                Text(sub, color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = on, onCheckedChange = { set(it); v++ }, colors = SwitchDefaults.colors(checkedTrackColor = DelamainCyan))
        }
    }

    Toggle("Fastest mode", "Plain phone navigation runs on the fast model end to end. Safety stops still apply.", h.fastest) { h.fastest = it }
    Toggle(
        "Remember my steps",
        "Apps you open and buttons you tap (labels only, never typed text or messages; banking/payment apps skipped). " +
            "Kept only on this phone, deleted after 30 days.",
        h.recording
    ) { h.recording = it }
    Text("$steps steps recorded · ${routes.size} saved routes", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
    if (frequent.isNotEmpty()) Text("Around now you usually use: ${frequent.joinToString()}", color = DelamainCyan, style = MaterialTheme.typography.bodySmall)
    Row {
        TextButton(onClick = { h.forgetLastHour(); v++ }) { Text("Forget last hour", color = DelamainAmber) }
        TextButton(onClick = { h.forgetAll(); v++ }) { Text("Forget everything", color = DelamainAmber) }
    }
    if (!h.hasUsageAccess()) {
        Text("Better predictions: let Del read Android's app-usage stats.", color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Text("Allow usage access", color = DelamainCyan) }
    }
    var link by remember { androidx.compose.runtime.mutableStateOf(DelamainApp.instance.vault.text("ops_link").ifBlank { com.delamain.ops.ui.DelamainViewModel.DEFAULT_OPS_LINK }) }
    androidx.compose.material3.OutlinedTextField(
        value = link,
        onValueChange = { link = it; DelamainApp.instance.vault.setText("ops_link", it.trim()) },
        label = { Text("Delamain Ops chat link (\"open Delamain Ops\")") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    )
    routes.take(12).forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("🧭 \"${r.request.take(50)}\" · ${r.steps.size} steps · used ${r.uses}×", color = DelamainTextPrimary,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { h.removeRoute(r.request); v++ }) { Text("✕", color = DelamainAmber) }
        }
    }
}
