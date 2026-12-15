package com.aksonocr.receipt.ai

import android.content.Context
import com.aksonocr.receipt.BuildConfig

/** Plain prefs for AI settings; the key itself lives in [SecureKeyStore]. */
class AiSettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): AiSettings {
        val presetId = prefs.getString(KEY_PRESET, null) ?: AiPresets.GEMINI.id
        val preset = AiPresets.byId(presetId)
        return AiSettings(
            presetId = preset.id,
            baseUrl = prefs.getString(KEY_BASE_URL, null) ?: preset.baseUrl.ifEmpty { AiPresets.GEMINI.baseUrl },
            model = prefs.getString(KEY_MODEL, null) ?: preset.defaultModel.ifEmpty { AiPresets.GEMINI.defaultModel },
            offlineOnly = prefs.getBoolean(KEY_OFFLINE, BuildConfig.DEFAULT_OFFLINE_ONLY),
            consentGiven = prefs.getBoolean(KEY_CONSENT, false),
            autoCaptureSeconds = prefs.getInt(KEY_AUTO_CAPTURE, 3),
        )
    }

    fun save(settings: AiSettings) {
        prefs.edit()
            .putString(KEY_PRESET, settings.presetId)
            .putString(KEY_BASE_URL, settings.baseUrl)
            .putString(KEY_MODEL, settings.model)
            .putBoolean(KEY_OFFLINE, settings.offlineOnly)
            .putBoolean(KEY_CONSENT, settings.consentGiven)
            .putInt(KEY_AUTO_CAPTURE, settings.autoCaptureSeconds)
            .apply()
    }

    fun setConsent(given: Boolean) {
        prefs.edit().putBoolean(KEY_CONSENT, given).apply()
    }

    companion object {
        private const val PREFS = "akson_receipt_ai"
        private const val KEY_PRESET = "preset_id"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_OFFLINE = "offline_only"
        private const val KEY_CONSENT = "consent_given"
        private const val KEY_AUTO_CAPTURE = "auto_capture_seconds"
    }
}
