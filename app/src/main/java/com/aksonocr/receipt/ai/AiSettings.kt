package com.aksonocr.receipt.ai

enum class AiKind { GEMINI, OPENAI_COMPATIBLE }

data class AiPreset(
    val id: String,
    val label: String,
    val kind: AiKind,
    val baseUrl: String,
    val defaultModel: String,
)

object AiPresets {

    val GEMINI = AiPreset(
        id = "gemini",
        label = "Google Gemini",
        kind = AiKind.GEMINI,
        baseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-2.0-flash",
    )

    val OPENROUTER = AiPreset(
        id = "openrouter",
        label = "OpenRouter (OpenAI-compatible)",
        kind = AiKind.OPENAI_COMPATIBLE,
        baseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "google/gemini-2.0-flash-001",
    )

    val CUSTOM = AiPreset(
        id = "custom",
        label = "Custom (OpenAI-compatible)",
        kind = AiKind.OPENAI_COMPATIBLE,
        baseUrl = "",
        defaultModel = "",
    )

    val all: List<AiPreset> = listOf(GEMINI, OPENROUTER, CUSTOM)

    fun byId(id: String): AiPreset = all.firstOrNull { it.id == id } ?: GEMINI
}

/**
 * User-facing AI configuration. The API key is NOT part of this object: it lives encrypted in
 * [SecureKeyStore] and is passed to the client separately so it can never end up in a log line
 * or a saved JSON.
 */
data class AiSettings(
    val presetId: String = AiPresets.GEMINI.id,
    val baseUrl: String = AiPresets.GEMINI.baseUrl,
    val model: String = AiPresets.GEMINI.defaultModel,
    val offlineOnly: Boolean = true,
    val consentGiven: Boolean = false,
    /** 0 disables auto capture; otherwise the gate must hold this long before the shutter fires. */
    val autoCaptureSeconds: Int = 3,
) {
    val autoCaptureMillis: Long
        get() = if (autoCaptureSeconds <= 0) 0L else autoCaptureSeconds * 1000L

    val kind: AiKind get() = AiPresets.byId(presetId).kind

    val configured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank()

    /** True when a scan may leave the device. */
    fun aiAllowed(hasKey: Boolean): Boolean = !offlineOnly && consentGiven && configured && hasKey
}
