package com.aksonocr.receipt.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * OpenAI-compatible `/chat/completions` client: OpenRouter, Ollama, vLLM, or any other endpoint
 * that speaks the same dialect (OpenRouter is what lets the user reach a vision model later).
 */
class OpenAiCompatibleClient(
    private val transport: HttpTransport,
    private val maxAttempts: Int = 2,
) : ReceiptAiClient {

    override fun extract(jpegBase64: String, settings: AiSettings, apiKey: String): AiOutcome {
        if (apiKey.isBlank()) return AiOutcome.Failure("ยังไม่ได้ใส่ API key")
        if (!settings.configured) return AiOutcome.Failure("ยังไม่ได้ตั้งค่าโมเดล")
        val url = buildUrl(settings)
        val headers = mapOf(
            "Content-Type" to "application/json",
            "Authorization" to "Bearer $apiKey",
        )
        return AiHttp.postJson(transport, url, headers, buildRequestBody(settings.model, jpegBase64), maxAttempts) { body ->
            replyText(body)
        }
    }

    companion object {

        fun buildUrl(settings: AiSettings): String {
            val base = settings.baseUrl.trimEnd('/')
            return "$base/chat/completions"
        }

        fun buildRequestBody(model: String, jpegBase64: String): String = buildJsonObject {
            put("model", model.trim())
            put("temperature", JsonPrimitive(0))
            put("response_format", buildJsonObject { put("type", "json_object") })
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", ReceiptPrompt.TEXT)
                        })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject {
                                put("url", "data:image/jpeg;base64,$jpegBase64")
                            })
                        })
                    })
                })
            })
        }.toString()

        /** choices[0].message.content as text (string, or a list of text parts). */
        fun replyText(body: String): String? {
            val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body) }.getOrNull() ?: return null
            val choices = root.jsonObject["choices"] as? JsonArray ?: return null
            val message = (choices.firstOrNull() as? JsonObject)?.get("message") as? JsonObject ?: return null
            val content = message["content"]
            val text = when (content) {
                is JsonPrimitive -> content.contentOrNull
                is JsonArray -> content.mapNotNull { part ->
                    ((part as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
                }.joinToString("")
                else -> null
            }
            return text?.ifBlank { null }
        }
    }
}
