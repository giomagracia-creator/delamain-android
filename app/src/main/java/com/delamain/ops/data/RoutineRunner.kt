package com.delamain.ops.data

import android.content.Context
import android.content.Intent
import com.delamain.ops.DelamainApp
import com.delamain.ops.MainActivity
import com.delamain.ops.ai.ActionHandler
import com.delamain.ops.ai.ToolOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs scheduled routines even when Del's screen isn't open:
 *  - routines that need the screen: opens Del (allowed while screen control is on) so he can do them;
 *  - everything else, or when the screen isn't available: runs in the background without screen tools and
 *    reports the result — or exactly which steps are waiting for the screen — in a notification and the chat.
 */
object RoutineRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Opens Del with the routine as a request. Works from the background while screen control is on. */
    fun launchDel(context: Context, prompt: String): Boolean = runCatching {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_PROMPT, prompt)
        )
        true
    }.getOrDefault(false)

    /** Runs a routine with no screen: Claude does what doesn't need taps and names what's blocked. */
    fun runInBackground(context: Context, prompt: String, why: String) {
        val app = DelamainApp.instance
        scope.launch {
            val note = "\n\n(App note, not from the user: this scheduled routine is running in the background because $why. " +
                "Screen tools aren't available. Do everything that doesn't need the screen (the issue log via read_issue_log, " +
                "memory, notifications, routines, connectors) and, if a step needs the screen, name that exact step as waiting.)"
            val result = runCatching {
                app.orchestrator.processUserTurn(
                    userText = prompt + note,
                    images = emptyList(),
                    recentPhoneDigest = "",
                    handler = ActionHandler { a ->
                        ToolOutcome("Not available in a background run (${a.type}): no screen. Report it as waiting for the screen.", isError = true)
                    },
                    onProgress = {}
                ).replyText
            }.getOrElse { "⚠️ Routine couldn't run: ${it.message}" }
            runCatching {
                app.database.saveChatMessage(ChatMessage(role = "user", content = prompt))
                app.database.saveChatMessage(ChatMessage(role = "delamain", content = "🕗 (ran in the background) $result"))
            }
            RoutineReceiver.finishedRunning(prompt, ok = !result.startsWith("⚠️"))
            Routines.notify(context, "Del routine done", result.take(300))
            Routines.setStatus(prompt.lines().first(), if (result.startsWith("⚠️")) "⚠️ failed in the background" else "✅ ran in the background")
        }
    }
}
