package com.delamain.ops.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.delamain.ops.bridge.BridgeKeeper
import com.delamain.ops.bridge.BridgeStatus
import com.delamain.ops.ui.theme.DelamainAlertRed
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainTextMuted
import com.delamain.ops.ui.theme.DelamainTextPrimary
import kotlinx.coroutines.delay

/** Top of the Brain tab: a red card with fix-it steps whenever screen control isn't running. */
@Composable
fun ScreenControlCard() {
    val context = LocalContext.current
    val level by produceState(BridgeStatus.Level.ON) {
        while (true) { value = BridgeStatus.accessibility(context); delay(2000) }
    }
    if (level == BridgeStatus.Level.ON) return
    val stuck = level == BridgeStatus.Level.STUCK
    val autoFix = BridgeKeeper.canSelfHeal(context)
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .background(Color(0x33FF3B5C), shape).border(1.dp, DelamainAlertRed, shape).padding(14.dp)
    ) {
        Text(if (stuck) "⚠️ Screen control is stuck" else "⚠️ Screen control is OFF", color = DelamainTextPrimary, fontWeight = FontWeight.Bold)
        Text(
            "Del can't tap, type or check apps (alarms, Maps, MyQ, routines) until it's back on.",
            color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        listOf(
            "1. Tap Open Accessibility below.",
            "2. Installed apps → Delamain App Automation Bridge → " + if (stuck) "switch it OFF, then ON." else "switch it ON.",
            "3. Greyed out? Tap App info → ⋮ → Allow restricted settings, then try step 2 again.",
            "4. Keep it on: Battery → Unrestricted (Brain → Voice has a button)."
        ).forEach { Text(it, color = DelamainTextPrimary, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(10.dp))
        Row {
            OutlinedButton(
                onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                border = BorderStroke(1.dp, DelamainCyan)
            ) { Text("Open Accessibility", color = DelamainCyan) }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("App info", color = DelamainCyan) }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (autoFix) "Auto-fix is on: Del switches it back on by himself within a minute."
            else "Stop it happening: with a computer, run this once and Del will switch it back on himself:",
            color = DelamainTextMuted, style = MaterialTheme.typography.bodySmall
        )
        if (!autoFix) TextButton(onClick = {
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("adb", BridgeKeeper.ADB_COMMAND))
            Toast.makeText(context, "Command copied", Toast.LENGTH_SHORT).show()
        }) { Text(BridgeKeeper.ADB_COMMAND + "  (copy)", color = DelamainCyan, style = MaterialTheme.typography.labelSmall) }
    }
}
