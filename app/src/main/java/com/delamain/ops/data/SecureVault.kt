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

    /** Encrypted storage, or null if Android's keystore isn't usable right now. */
    private val secure: SharedPreferences? = openEncrypted(context)
        ?: run {
            // A corrupted encrypted file is the usual cause: reset it once and try again.
            runCatching { context.deleteSharedPreferences(SECURE_FILE) }
            openEncrypted(context)
        }

    /** True when encrypted storage failed; the API key is then kept in memory only and must be re-entered after a restart. */
    val encryptionUnavailable: Boolean get() = secure == null

    /**
     * Non-secret settings (model, voice, toggles). Uses encrypted storage when available; otherwise a plain
     * settings file, which never holds the API key.
     */
    private val prefs: SharedPreferences = secure
        ?: context.getSharedPreferences("delamain_settings_plain", Context.MODE_PRIVATE)

    /** Session-only copy of the key when encryption is unavailable. */
    @Volatile private var memoryOnlyKey: String = ""

    init {
        // Earlier versions could fall back to an unencrypted file that might contain the API key: wipe it.
        runCatching { context.deleteSharedPreferences("delamain_secure_vault_fallback") }
    }

    // --- Claude brain ---

    var anthropicApiKey: String
        get() = secure?.getString(KEY_ANTHROPIC, "").orEmpty().ifBlank { memoryOnlyKey }
        set(value) {
            val v = value.trim()
            if (secure != null) secure.edit().putString(KEY_ANTHROPIC, v).apply() else memoryOnlyKey = v
        }

    val hasApiKey: Boolean
        get() = anthropicApiKey.isNotBlank()

    // --- Connector secrets (tokens/keys): encrypted storage only, never the plain settings file ---

    private val memorySecrets = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun secret(key: String): String = secure?.getString(key, "").orEmpty().ifBlank { memorySecrets[key].orEmpty() }

    fun setSecret(key: String, value: String) {
        if (secure != null) {
            if (value.isBlank()) secure.edit().remove(key).apply() else secure.edit().putString(key, value).apply()
        } else {
            if (value.isBlank()) memorySecrets.remove(key) else memorySecrets[key] = value
        }
    }

    fun text(key: String): String = prefs.getString(key, "").orEmpty()
    fun setText(key: String, value: String) = prefs.edit().putString(key, value).apply()

    fun flag(key: String): Boolean = prefs.getBoolean(key, false)
    fun setFlag(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()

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
        private const val SECURE_FILE = "delamain_secure_vault"

        private fun openEncrypted(context: Context): SharedPreferences? = runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                SECURE_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrNull()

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
