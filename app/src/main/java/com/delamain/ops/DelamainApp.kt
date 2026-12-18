package com.delamain.ops

import android.app.Application
import com.delamain.ops.ai.DelamainOrchestrator
import com.delamain.ops.ai.ClaudeClient
import com.delamain.ops.bridge.PhoneBridge
import com.delamain.ops.data.DelamainDatabase
import com.delamain.ops.data.SecureVault

class DelamainApp : Application() {

    lateinit var vault: SecureVault
        private set
    lateinit var skills: com.delamain.ops.data.SkillStore
        private set

    lateinit var database: DelamainDatabase
        private set

    lateinit var phoneBridge: PhoneBridge
        private set

    lateinit var orchestrator: DelamainOrchestrator
        private set

    lateinit var connectors: com.delamain.ops.data.ConnectorStore
        private set

    lateinit var routines: com.delamain.ops.data.Routines
        private set

    lateinit var extras: com.delamain.ops.ai.DelExtras
        private set

    lateinit var habits: com.delamain.ops.data.Habits
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashCatcher()
        vault = SecureVault(this)
        skills = com.delamain.ops.data.SkillStore(this)
        vault.purgeLegacyKeys()
        com.delamain.ops.bridge.PolicyEngine.userBlockedPackages = vault.blockedPackages
        database = DelamainDatabase(this)
        phoneBridge = PhoneBridge(this)
        connectors = com.delamain.ops.data.ConnectorStore(vault)
        habits = com.delamain.ops.data.Habits(this, vault)
        routines = com.delamain.ops.data.Routines(this, vault)
        routines.rescheduleAll()
        runCatching { com.delamain.ops.bridge.BridgeKeeper.heal(this) }
        extras = com.delamain.ops.ai.DelExtras(connectors, database, skills, routines)
        orchestrator = DelamainOrchestrator(
            client = ClaudeClient(),
            vault = vault,
            db = database,
            connectors = connectors,
            extras = extras
        )
    }

    /**
     * Saves the stack trace of any crash to a file before Android closes the app, so the next launch
     * can show it in the chat (with a Copy button) instead of it vanishing.
     */
    private fun installCrashCatcher() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val report = buildString {
                    appendLine("Delamain ${packageManager.getPackageInfo(packageName, 0).versionName} crashed")
                    appendLine("Thread: ${thread.name}")
                    appendLine("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MODEL}")
                    appendLine()
                    append(android.util.Log.getStackTraceString(error))
                }
                java.io.File(filesDir, CRASH_FILE).writeText(report.take(8000))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Returns and clears the report from the last crash, if there was one. */
    fun takeLastCrashReport(): String? {
        val file = java.io.File(filesDir, CRASH_FILE)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull()
        file.delete()
        return text
    }

    companion object {
        private const val CRASH_FILE = "last_crash.txt"

        lateinit var instance: DelamainApp
            private set
    }
}
