package com.github.aiedu.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.github.aiedu.data.ByokConfig
import com.github.aiedu.data.normalizeByokBaseUrl

class SecureSettings(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createPrefs(appContext)

    private fun createPrefs(context: Context): SharedPreferences {
        fun openEncrypted(): SharedPreferences {
            val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
            return EncryptedSharedPreferences.create(
                "byok",
                masterKeyAlias,
                context,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }

        return runCatching { openEncrypted() }
            .recoverCatching {
                context.deleteSharedPreferences("byok")
                openEncrypted()
            }
            .getOrElse {
                context.getSharedPreferences("byok_fallback", Context.MODE_PRIVATE)
            }
    }

    fun read(): ByokConfig = runCatching {
        ByokConfig(
            provider = prefs.getString("provider", "OpenAI-compatible") ?: "OpenAI-compatible",
            baseUrl = prefs.getString("base_url", "https://api.openai.com/v1/") ?: "https://api.openai.com/v1/",
            model = prefs.getString("model", "gpt-4o-mini") ?: "gpt-4o-mini",
            apiKey = prefs.getString("api_key", "") ?: ""
        )
    }.getOrDefault(ByokConfig())

    fun write(config: ByokConfig) {
        val provider = config.provider.ifBlank { "OpenAI-compatible" }
        val model = config.model.ifBlank {
            if (provider.contains("gemini", ignoreCase = true)) "gemini-2.0-flash" else "gpt-4o-mini"
        }
        val persisted = prefs.edit()
            .putString("provider", provider)
            .putString("base_url", normalizeByokBaseUrl(provider, config.baseUrl))
            .putString("model", model)
            .putString("api_key", config.apiKey.trim())
            .commit()
        check(persisted) { "Không thể lưu cấu hình BYOK vào bộ nhớ an toàn" }
    }
}
