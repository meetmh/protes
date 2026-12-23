package com.kinetix.ai.editor.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.kinetix.ai.editor.data.model.ExportResolution

class SecurePreferences(context: Context) {
    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "kinetix_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("kinetix_fallback_prefs", Context.MODE_PRIVATE)
    }

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI_API, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GEMINI_API, value.trim()).apply()

    var geminiModel: String
        get() = prefs.getString(KEY_GEMINI_MODEL, "gemini-2.5-pro") ?: "gemini-2.5-pro"
        set(value) = prefs.edit().putString(KEY_GEMINI_MODEL, value).apply()

    var defaultResolution: ExportResolution
        get() {
            val name = prefs.getString(KEY_EXPORT_RES, ExportResolution.UHD_4K.name)
            return ExportResolution.entries.firstOrNull { it.name == name } ?: ExportResolution.UHD_4K
        }
        set(value) = prefs.edit().putString(KEY_EXPORT_RES, value.name).apply()

    var enableGeminiVoiceSfx: Boolean
        get() = prefs.getBoolean(KEY_VOICE_SFX, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_SFX, value).apply()

    var creatorWatermark: String
        get() = prefs.getString(KEY_WATERMARK, "@KINETIX.AI") ?: "@KINETIX.AI"
        set(value) = prefs.edit().putString(KEY_WATERMARK, value.trim()).apply()

    companion object {
        private const val KEY_GEMINI_API = "gemini_api_key"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_EXPORT_RES = "export_resolution"
        private const val KEY_VOICE_SFX = "enable_voice_sfx"
        private const val KEY_WATERMARK = "creator_watermark"
    }
}
