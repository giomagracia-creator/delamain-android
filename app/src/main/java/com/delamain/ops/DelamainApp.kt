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

    lateinit var database: DelamainDatabase
        private set

    lateinit var phoneBridge: PhoneBridge
        private set

    lateinit var orchestrator: DelamainOrchestrator
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        vault = SecureVault(this)
        vault.purgeLegacyKeys()
        com.delamain.ops.bridge.PolicyEngine.userBlockedPackages = vault.blockedPackages
        database = DelamainDatabase(this)
        phoneBridge = PhoneBridge(this)
        orchestrator = DelamainOrchestrator(
            client = ClaudeClient(),
            vault = vault,
            db = database
        )
    }

    companion object {
        lateinit var instance: DelamainApp
            private set
    }
}
