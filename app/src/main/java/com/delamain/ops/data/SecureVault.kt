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

    var openRouterApiKey: String
        get() = prefs.getString(KEY_OPENROUTER, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OPENROUTER, value.trim()).apply()

    var grokBotWebhookUrl: String
        get() = prefs.getString(KEY_GROK_BOT_WEBHOOK, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GROK_BOT_WEBHOOK, value.trim()).apply()

    var grokBotSystemPrompt: String
        get() = prefs.getString(
            KEY_GROK_BOT_PROMPT,
            "You are Grok Bot, a sharp, fast, unfiltered tactical assistant operating under Delamain Head of Operations. Give concise, actionable answers."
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

    fun getModelId(core: SubCore): String {
        return prefs.getString("model_${core.name}", core.defaultModelId)
            ?.takeIf { it.isNotBlank() }
            ?: core.defaultModelId
    }

    fun setModelId(core: SubCore, modelId: String) {
        prefs.edit().putString("model_${core.name}", modelId.trim()).apply()
    }

    companion object {
        private const val KEY_OPENROUTER = "openrouter_api_key"
        private const val KEY_GROK_BOT_WEBHOOK = "grok_bot_webhook_url"
        private const val KEY_GROK_BOT_PROMPT = "grok_bot_system_prompt"
        private const val KEY_AUTO_SPEAK = "voice_auto_speak"
        private const val KEY_DEFAULT_MODE = "default_operation_mode"
    }
}
