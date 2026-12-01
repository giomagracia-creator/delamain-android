package com.delamain.ops.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SecureVault(context: Context) {

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "delamain_secure_vault",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("delamain_secure_vault_fallback", Context.MODE_PRIVATE)
    }

    // --- Direct Provider API Keys (Zero Middleman) ---

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GEMINI, value.trim()).apply()

    var deepSeekApiKey: String
        get() = prefs.getString(KEY_DEEPSEEK, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_DEEPSEEK, value.trim()).apply()

    var xaiApiKey: String
        get() = prefs.getString(KEY_XAI, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_XAI, value.trim()).apply()

    var anthropicApiKey: String
        get() = prefs.getString(KEY_ANTHROPIC, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ANTHROPIC, value.trim()).apply()

    var openAiApiKey: String
        get() = prefs.getString(KEY_OPENAI, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OPENAI, value.trim()).apply()

    // --- Optional OpenRouter Fallback Key ---

    var openRouterApiKey: String
        get() = prefs.getString(KEY_OPENROUTER, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OPENROUTER, value.trim()).apply()

    // --- Lead Brain & DeepSeek Token Optimization ---

    var leadBrain: SubCore
        get() {
            val raw = prefs.getString(KEY_LEAD_BRAIN, SubCore.GEMINI.name)
            return runCatching { SubCore.valueOf(raw ?: "") }.getOrDefault(SubCore.GEMINI)
        }
        set(value) = prefs.edit().putString(KEY_LEAD_BRAIN, value.name).apply()

    var deepSeekTokenOptimizer: Boolean
        get() = prefs.getBoolean(KEY_DEEPSEEK_OPTIMIZER, true)
        set(value) = prefs.edit().putBoolean(KEY_DEEPSEEK_OPTIMIZER, value).apply()

    // --- Grok Bot App & Account Switcher Config ---

    var grokAppPackage: String
        get() = prefs.getString(KEY_GROK_APP_PACKAGE, "ai.x.grok").orEmpty().ifBlank { "ai.x.grok" }
        set(value) = prefs.edit().putString(KEY_GROK_APP_PACKAGE, value.trim()).apply()

    var grokAccountsCsv: String
        get() = prefs.getString(KEY_GROK_ACCOUNTS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GROK_ACCOUNTS, value.trim()).apply()

    var grokBotWebhookUrl: String
        get() = prefs.getString(KEY_GROK_BOT_WEBHOOK, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GROK_BOT_WEBHOOK, value.trim()).apply()

    var grokBotSystemPrompt: String
        get() = prefs.getString(
            KEY_GROK_BOT_PROMPT,
            "You are Grok Bot, a sharp, fast tactical assistant operating under Delamain Head of Operations. Give concise, actionable answers."
        ).orEmpty()
        set(value) = prefs.edit().putString(KEY_GROK_BOT_PROMPT, value.trim()).apply()

    var voiceAutoSpeak: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPEAK, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SPEAK, value).apply()

    var defaultMode: OperationMode
        get() {
            val raw = prefs.getString(KEY_DEFAULT_MODE, OperationMode.AUTO_DELEGATE.name)
            return runCatching { OperationMode.valueOf(raw ?: "") }.getOrDefault(OperationMode.AUTO_DELEGATE)
        }
        set(value) = prefs.edit().putString(KEY_DEFAULT_MODE, value.name).apply()

    fun getDirectKeyFor(core: SubCore): String = when (core) {
        SubCore.GEMINI -> geminiApiKey
        SubCore.DEEPSEEK -> deepSeekApiKey
        SubCore.GROK, SubCore.GROK_BOT -> xaiApiKey
        SubCore.CLAUDE -> anthropicApiKey
        SubCore.CHATGPT -> openAiApiKey
    }

    fun hasAnyKeyFor(core: SubCore): Boolean {
        return getDirectKeyFor(core).isNotBlank() || openRouterApiKey.isNotBlank()
    }

    fun getConfiguredDirectCores(): List<SubCore> {
        return listOf(
            SubCore.GEMINI,
            SubCore.DEEPSEEK,
            SubCore.GROK,
            SubCore.CLAUDE,
            SubCore.CHATGPT
        ).filter { hasAnyKeyFor(it) }
    }

    fun getModelId(core: SubCore): String {
        val saved = prefs.getString("direct_model_${core.name}", "").orEmpty()
        if (saved.isNotBlank()) return saved
        return if (getDirectKeyFor(core).isNotBlank()) core.directModelId else core.openRouterModelId
    }

    fun setModelId(core: SubCore, modelId: String) {
        prefs.edit().putString("direct_model_${core.name}", modelId.trim()).apply()
    }

    companion object {
        private const val KEY_GEMINI = "direct_gemini_key"
        private const val KEY_DEEPSEEK = "direct_deepseek_key"
        private const val KEY_XAI = "direct_xai_key"
        private const val KEY_ANTHROPIC = "direct_anthropic_key"
        private const val KEY_OPENAI = "direct_openai_key"
        private const val KEY_OPENROUTER = "openrouter_api_key"
        private const val KEY_LEAD_BRAIN = "lead_brain_core"
        private const val KEY_DEEPSEEK_OPTIMIZER = "deepseek_token_optimizer"
        private const val KEY_GROK_APP_PACKAGE = "grok_app_package"
        private const val KEY_GROK_ACCOUNTS = "grok_accounts_csv"
        private const val KEY_GROK_BOT_WEBHOOK = "grok_bot_webhook_url"
        private const val KEY_GROK_BOT_PROMPT = "grok_bot_system_prompt"
        private const val KEY_AUTO_SPEAK = "voice_auto_speak"
        private const val KEY_DEFAULT_MODE = "default_operation_mode"
    }
}
