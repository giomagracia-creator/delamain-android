package com.delamain.ops.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One app playbook: what Del knows about driving a specific app. */
data class AppSkill(val packageName: String, val title: String, val content: String, val updatedAt: Long)

/**
 * App skills ("playbooks") stored as markdown files, one per app package, in the app's private storage.
 * Del reads a playbook automatically when it opens that app, and adds what it learns after each run.
 * Phase 4 will sync these to the shared GitHub brain so other agents can use them too.
 */
class SkillStore(context: Context) {

    private val dir = File(context.filesDir, "skills").apply { mkdirs() }

    init {
        seedBuiltIns()
        addFixedNotes()
    }

    /** Adds Del's built-in route notes to existing playbooks once (they never overwrite what the user learned). */
    private fun addFixedNotes() {
        FIXED_NOTES.forEach { (pkg, title, note) ->
            val f = File(dir, fileName(pkg))
            val marker = note.substringBefore(':')
            if (!f.exists()) f.writeText("# $title\npackage: $pkg\n\n## Learned\n- $note\n")
            else if (!f.readText().contains(marker)) f.appendText("- $note\n")
        }
    }

    fun all(): List<AppSkill> =
        dir.listFiles { f -> f.extension == "md" }.orEmpty()
            .map { read(it) }
            .sortedBy { it.title.lowercase() }

    fun forPackage(packageName: String): AppSkill? =
        File(dir, fileName(packageName)).takeIf { it.exists() }?.let { read(it) }

    /** Finds a skill by package id or by a name like "Grok" / "google maps". */
    fun find(appOrPackage: String): AppSkill? {
        val q = appOrPackage.trim().lowercase()
        if (q.isEmpty()) return null
        forPackage(q)?.let { return it }
        return all().firstOrNull { s ->
            val title = s.title.lowercase()
            title == q || title.contains(q) || q.contains(title) || s.packageName.lowercase().contains(q.replace(" ", ""))
        }
    }

    /** Adds a dated tip under "## Learned" (mode = add) or replaces the whole playbook (mode = replace). */
    fun save(packageName: String, title: String, content: String, replace: Boolean) {
        val file = File(dir, fileName(packageName))
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val existing = if (file.exists()) read(file) else null
        val text = if (replace || existing == null) {
            buildString {
                appendLine("# ${existing?.title ?: title}")
                appendLine("package: $packageName")
                appendLine()
                appendLine(content.trim())
                if (!content.contains("## Learned")) {
                    appendLine()
                    appendLine("## Learned")
                }
            }
        } else {
            val body = existing.content.trimEnd()
            val withHeader = if (body.contains("## Learned")) body else "$body\n\n## Learned"
            "# ${existing.title}\npackage: $packageName\n\n$withHeader\n- [$stamp] ${content.trim().replace("\n", " ")}\n"
        }
        file.writeText(trimLearned(text))
    }

    fun overwrite(packageName: String, fullText: String) {
        File(dir, fileName(packageName)).writeText(fullText)
    }

    fun delete(packageName: String) {
        File(dir, fileName(packageName)).delete()
    }

    /** Keeps the newest 40 learned tips so playbooks stay short enough to read every time. */
    private fun trimLearned(text: String): String {
        val idx = text.indexOf("## Learned")
        if (idx < 0) return text
        val head = text.substring(0, idx)
        val tips = text.substring(idx).lines().drop(1).filter { it.startsWith("- ") }
        return head + "## Learned\n" + tips.takeLast(40).joinToString("\n") + "\n"
    }

    private fun read(file: File): AppSkill {
        val raw = file.readText()
        val lines = raw.lines()
        val title = lines.firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim() ?: file.nameWithoutExtension
        val pkg = lines.firstOrNull { it.startsWith("package:") }?.removePrefix("package:")?.trim() ?: file.nameWithoutExtension
        val content = lines.dropWhile { !it.startsWith("package:") }.drop(1).joinToString("\n").trim()
        return AppSkill(pkg, title, content, file.lastModified())
    }

    private fun fileName(packageName: String) = packageName.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "_") + ".md"

    private fun seedBuiltIns() {
        BUILT_INS.forEach { (pkg, title, body) ->
            val f = File(dir, fileName(pkg))
            if (!f.exists()) f.writeText("# $title\npackage: $pkg\n\n${body.trim()}\n\n## Learned\n")
        }
    }

    companion object {
        /** Starter playbooks. Deliberately short: Del corrects and extends them as it learns the real layout. */
        private val BUILT_INS = listOf(
            Triple(
                "ai.x.grok", "Grok",
                """
                Starter notes (unverified — check the screen and correct me with save_app_skill):
                - Chat: the message box is at the bottom; type the prompt, then tap the send arrow.
                - Images: look for an "Imagine" tab or option to create images; the user's flower request went there.
                - The user's custom bots/companions (e.g. Morpheus, Neo, Tank) appear in the app's menu or side panel; open the one the user names before typing.
                - Accounts: the user may be signed into more than one account; switch from the profile/avatar menu when asked.
                - Answers stream in; wait until the text stops changing, then look_at_screen to read it. Scroll if it's long.
                """
            ),
            Triple(
                "com.openai.chatgpt", "ChatGPT",
                """
                Starter notes (unverified — correct as you learn):
                - New chat from the compose/pencil icon or the side menu; message box at the bottom.
                - Answers stream; wait for them to finish before reading.
                """
            ),
            Triple(
                "com.google.android.apps.bard", "Gemini",
                """
                Starter notes (unverified — correct as you learn):
                - Message box at the bottom with a send button; new chat from the menu.
                """
            ),
            Triple(
                "com.google.android.apps.maps", "Google Maps",
                """
                - Fastest: open_link "geo:0,0?q=PLACE" to search, "google.navigation:q=PLACE" for directions.
                - Multi-stop routes: open_link "https://www.google.com/maps/dir/A/B/C" with stops separated by "/".
                """
            )
        )
    }
}

private val FIXED_NOTES = listOf(
    Triple("com.anthropic.claude", "Claude",
        "Open a chat by name: use the sidebar → Recents (e.g. Delamain Ops). Never pick it from the Code tab list — that opens the wrong session."),
    Triple("com.anthropic.claude", "Claude",
        "Delamain Ops shortcut: open it directly with open_link to its saved claude.ai link (Brain → Speed & habits) instead of the app's home screen."),
    Triple("com.anthropic.claude", "Claude",
        "Connectors screen: Settings → Connectors opens a blank black page. Don't go there; back out and use Del's Brain → Connectors instead."),
    Triple("com.google.android.apps.bard", "Gemini",
        "Profile sheet: the account/profile sheet blocks screen control (no elements, taps ignored). Back out; ask the user to switch accounts themselves.")
)
