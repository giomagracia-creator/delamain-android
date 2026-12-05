package com.delamain.ops.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** An AI chat app installed on the phone. */
data class AiApp(val label: String, val pkg: String)

object AiApps {
    private val KNOWN = setOf(
        "ai.x.grok", "com.openai.chatgpt", "com.google.android.apps.bard", "com.anthropic.claude",
        "ai.perplexity.app.android", "com.microsoft.copilot", "com.deepseek.chat"
    )
    private val NAME = Regex("\\b(grok|chatgpt|gemini|claude|copilot|perplexity|deepseek|meta ai|le chat|pi)\\b", RegexOption.IGNORE_CASE)
    @Volatile private var cache: List<AiApp>? = null

    /** Installed AI apps (Grok, Grok Bot, ChatGPT, Gemini, Claude…), found by package or name. */
    fun installed(context: Context): List<AiApp> = cache ?: runCatching {
        val pm = context.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { AiApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.pkg != context.packageName && (it.pkg in KNOWN || NAME.containsMatchIn(it.label)) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList()).also { cache = it }

    /**
     * Turns the chips you picked into a clear hand-off for Del, e.g. "Ask Grok and ChatGPT: …" or
     * "Team mode with Grok, ChatGPT: …". Nothing picked means the message is for Del himself.
     */
    fun route(text: String, picked: List<String>, team: Boolean): String {
        val body = text.trim()
        if (body.isBlank()) return body
        return when {
            team -> "Team mode${if (picked.isNotEmpty()) " with ${picked.joinToString(", ")}" else ""} (shared GitHub workspace): $body"
            picked.isEmpty() -> body
            else -> "Ask ${picked.joinToString(" and ")}: $body"
        }
    }
}

/** A scrolling row of AI chips above Del's text box. Tap to pick who gets the message; 🧩 Team runs a joint project. */
@Composable
fun AiTargetChips(
    picked: Set<String>,
    team: Boolean,
    onToggle: (String) -> Unit,
    onToggleTeam: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val apps = remember { AiApps.installed(context) }
    if (apps.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Chip("🧩 Team", team, onToggleTeam)
        Chip("All", picked.size == apps.size) {
            val all = apps.map { it.label }
            if (picked.size == apps.size) all.forEach(onToggle) else all.filter { it !in picked }.forEach(onToggle)
        }
        apps.forEach { a -> Chip(a.label, a.label in picked) { onToggle(a.label) } }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Text(
        label,
        color = if (on) Color(0xFF071018) else Color(0xFFBFEFFF),
        fontSize = 13.sp,
        modifier = Modifier
            .clip(shape)
            .background(if (on) Color(0xFF00E5FF) else Color(0x33111726))
            .border(1.dp, Color(0x6600E5FF), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}
