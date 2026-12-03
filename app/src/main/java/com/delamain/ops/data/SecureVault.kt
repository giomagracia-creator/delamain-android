package com.delamain.ops.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Encrypted on-device settings. The Anthropic API key never leaves the phone except
 * in the request header sent to api.anthropic.com.
 */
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

    // --- Claude brain ---

    var anthropicApiKey: String
        get() = prefs.getString(KEY_ANTHROPIC, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ANTHROPIC, value.trim()).apply()

    val hasApiKey: Boolean
        get() = anthropicApiKey.isNotBlank()

    var claudeModel: String
        get() = prefs.getString(KEY_CLAUDE_MODEL, "").orEmpty().ifBlank { DEFAULT_MODEL }
        set(value) = prefs.edit().putString(KEY_CLAUDE_MODEL, value.trim()).apply()

    // --- On-phone AI apps Delamain can drive (no API keys needed) ---

    var grokAppPackage: String
        get() = prefs.getString(KEY_GROK_APP_PACKAGE, "ai.x.grok").orEmpty().ifBlank { "ai.x.grok" }
        set(value) = prefs.edit().putString(KEY_GROK_APP_PACKAGE, value.trim()).apply()

    var grokAccountsCsv: String
        get() = prefs.getString(KEY_GROK_ACCOUNTS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GROK_ACCOUNTS, value.trim()).apply()

    // --- Voice ---

    var voiceAutoSpeak: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPEAK, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SPEAK, value).apply()

    /** "boy" (cute robot boy, default), "chibi" or "natural". */
    var voiceStyle: String
        get() = prefs.getString(KEY_VOICE_STYLE, "boy").orEmpty().ifBlank { "boy" }
        set(value) = prefs.edit().putString(KEY_VOICE_STYLE, value).apply()

    /** Listen for "Hey Del" while Del is working on a task. */
    var wakeWordWhileWorking: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD, true)
        set(value) = prefs.edit().putBoolean(KEY_WAKE_WORD, value).apply()

    /** Extra app package names Delamain must never look at or touch (comma or newline separated). */
    var blockedPackagesCsv: String
        get() = prefs.getString(KEY_BLOCKED_PACKAGES, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BLOCKED_PACKAGES, value.trim()).apply()

    val blockedPackages: Set<String>
        get() = blockedPackagesCsv.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Removes keys from earlier multi-provider versions so they don't linger on the device. */
    fun purgeLegacyKeys() {
        val editor = prefs.edit()
        LEGACY_KEYS.forEach { editor.remove(it) }
        prefs.all.keys.filter { it.startsWith("direct_model_") }.forEach { editor.remove(it) }
        editor.apply()
    }

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        val MODEL_CHOICES = listOf(
            "claude-sonnet-5-5" to "Sonnet 5.5 · fast, everyday",
            "claude-opus-5-5" to "Opus 5.5 · hardest tasks",
            "claude-haiku-5-5" to "Haiku 5.5 · cheapest"
        )

        // The key name is unchanged from v1.x so an Anthropic key you already saved keeps working.
        private const val KEY_ANTHROPIC = "direct_anthropic_key"
        private const val KEY_CLAUDE_MODEL = "claude_model"
        private const val KEY_GROK_APP_PACKAGE = "grok_app_package"
        private const val KEY_GROK_ACCOUNTS = "grok_accounts_csv"
        private const val KEY_AUTO_SPEAK = "voice_auto_speak"
        private const val KEY_BLOCKED_PACKAGES = "blocked_packages_csv"
        private const val KEY_VOICE_STYLE = "voice_style_v2"
        private const val KEY_WAKE_WORD = "wake_word_while_working"

        private val LEGACY_KEYS = listOf(
            "direct_gemini_key", "direct_deepseek_key", "direct_xai_key", "direct_openai_key",
            "openrouter_api_key", "lead_brain_core", "deepseek_token_optimizer",
            "grok_bot_webhook_url", "grok_bot_system_prompt", "default_operation_mode"
        )
    }
}
