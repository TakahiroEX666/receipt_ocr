package com.aksonocr.receipt.ai

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Google Gemini (`generateContent`), the default provider. */
class GeminiClient(
    private val transport: HttpTransport,
    private val maxAttempts: Int = 2,
) : ReceiptAiClient {

    override fun extract(jpegBase64: String, settings: AiSettings, apiKey: String): AiOutcome {
        if (apiKey.isBlank()) return AiOutcome.Failure("ยังไม่ได้ใส่ API key")
        if (!settings.configured) return AiOutcome.Failure("ยังไม่ได้ตั้งค่าโมเดล")
        val url = buildUrl(settings)
        val headers = mapOf(
            "Content-Type" to "application/json",
            "x-goog-api-key" to apiKey,
        )
        return AiHttp.postJson(transport, url, headers, buildRequestBody(jpegBase64), maxAttempts) { body ->
            replyText(body)
        }
    }

    companion object {

        fun buildUrl(settings: AiSettings): String {
            val base = settings.baseUrl.trimEnd('/')
            return "$base/v1beta/models/${settings.model.trim()}:generateContent"
        }

        fun buildRequestBody(jpegBase64: String): String = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", ReceiptPrompt.TEXT) })
                        add(buildJsonObject {
                            put("inline_data", buildJsonObject {
                                put("mime_type", "image/jpeg")
                                put("data", jpegBase64)
                            })
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", JsonPrimitive(0))
                put("responseMimeType", "application/json")
            })
        }.toString()

        /** Concatenates every text part of the first candidate. */
        fun replyText(body: String): String? {
            val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body) }.getOrNull() ?: return null
            val candidates = root.jsonObject["candidates"] as? JsonArray ?: return null
            val content = (candidates.firstOrNull() as? JsonObject)?.get("content") as? JsonObject ?: return null
            val parts = content["parts"] as? JsonArray ?: return null
            val text = parts.mapNotNull { part ->
                ((part as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
            }.joinToString("")
            return text.ifBlank { null }
        }
    }
}
