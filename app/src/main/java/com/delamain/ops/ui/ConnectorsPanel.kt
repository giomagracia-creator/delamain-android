package com.delamain.ops.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.delamain.ops.DelamainApp
import com.delamain.ops.data.ConnectorAuth
import com.delamain.ops.data.ConnectorCatalog
import com.delamain.ops.data.ConnectorInfo
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary
import kotlinx.coroutines.launch

/** Brain → Connectors: every remote MCP server Del can use, with sign-in, key or one-tap setup. */
@Composable
fun ConnectorsPanel() {
    val store = remember { DelamainApp.instance.connectors }
    val version by store.version.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var keyFor by remember { mutableStateOf<ConnectorInfo?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    val connected = remember(version) { store.connected() }
    Text(
        "Let Del use apps directly instead of tapping screens. Only the ones a request names (or Del asks for) are loaded, to save tokens. Messages to people still need your \"send\".",
        color = DelamainTextMuted,
        style = MaterialTheme.typography.bodySmall
    )
    Spacer(Modifier.height(8.dp))
    if (connected.isNotEmpty()) {
        Text("Connected: " + connected.joinToString { it.name }, color = DelamainCyan, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it; expanded = true },
        label = { Text("Search ${ConnectorCatalog.all.size} connectors") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(6.dp))
    val list = remember(query, version, expanded) {
        val q = query.trim().lowercase()
        ConnectorCatalog.all
            .filter { q.isBlank() || it.name.lowercase().contains(q) || it.category.lowercase().contains(q) }
            .sortedWith(compareByDescending<ConnectorInfo> { store.isConnected(it.id) }.thenBy { it.category }.thenBy { it.name })
            .let { if (expanded || q.isNotBlank()) it else it.take(8) }
    }
    var lastCategory = ""
    list.forEach { info ->
        if (info.category != lastCategory) {
            lastCategory = info.category
            Text(info.category.uppercase(), color = DelamainTextMuted, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 8.dp))
        }
        val on = store.isConnected(info.id)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(info.name, color = DelamainTextPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        on -> "✓ Connected"
                        info.auth == ConnectorAuth.OAUTH -> "Sign in"
                        info.auth == ConnectorAuth.KEY -> "Needs an API key"
                        else -> "No setup needed"
                    },
                    color = if (on) DelamainCyan else DelamainTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (on) {
                TextButton(onClick = { store.disconnect(info.id) }) { Text("Disconnect", color = DelamainAmber) }
            } else {
                if (info.auth == ConnectorAuth.OAUTH) {
                    TextButton(onClick = { keyFor = info }) { Text("Token", color = DelamainTextMuted) }
                }
                OutlinedButton(
                    enabled = busy == null,
                    border = BorderStroke(1.dp, DelamainCyan),
                    onClick = {
                        when (info.auth) {
                            ConnectorAuth.OPEN -> store.enableOpen(info.id)
                            ConnectorAuth.KEY -> keyFor = info
                            ConnectorAuth.OAUTH -> {
                                busy = info.id
                                scope.launch {
                                    runCatching { store.beginOAuth(info) }
                                        .onSuccess { uri ->
                                            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                        }
                                        .onFailure { Toast.makeText(context, it.message ?: "Couldn't start sign-in.", Toast.LENGTH_LONG).show() }
                                    busy = null
                                }
                            }
                        }
                    }
                ) { Text(if (busy == info.id) "…" else "Connect", color = DelamainCyan) }
            }
        }
    }
    if (!expanded && query.isBlank()) {
        Text(
            "Show all ${ConnectorCatalog.all.size} ▾",
            color = DelamainCyan,
            modifier = Modifier.fillMaxWidth().clickable { expanded = true }.padding(vertical = 10.dp)
        )
    }

    keyFor?.let { info ->
        var key by remember(info.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { keyFor = null },
            title = { Text("Connect ${info.name}") },
            text = {
                Column {
                    Text(
                        if (info.auth == ConnectorAuth.OAUTH) "Paste an access token from ${info.name} (for example a GitHub personal access token)."
                        else "Paste your ${info.name} API key. It's stored encrypted on this phone.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = key,
                        onValueChange = { key = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = key.isNotBlank(), onClick = {
                    store.saveKey(info.id, key)
                    keyFor = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { keyFor = null }) { Text("Cancel") } }
        )
    }
    Spacer(Modifier.width(1.dp))
}
