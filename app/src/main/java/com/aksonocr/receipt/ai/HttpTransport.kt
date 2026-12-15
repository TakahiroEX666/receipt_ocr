package com.aksonocr.receipt.ai

import com.aksonocr.receipt.model.Receipt

class HttpResponse(val code: Int, val body: String)

/** The only way the AI clients touch the network — swapped for a fake in unit tests. */
interface HttpTransport {
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): HttpResponse
}

sealed interface AiOutcome {
    data class Success(val receipt: Receipt, val raw: String) : AiOutcome
    data class Failure(val message: String, val retryable: Boolean = false) : AiOutcome
}

interface ReceiptAiClient {
    fun extract(jpegBase64: String, settings: AiSettings, apiKey: String): AiOutcome
}

internal object AiHttp {

    const val TIMEOUT_MS = 20_000

    /**
     * POSTs the request and maps the reply to a receipt. Retries once on 429/5xx/network errors.
     * The API key only ever travels in the request headers — never in a message.
     */
    fun postJson(
        transport: HttpTransport,
        url: String,
        headers: Map<String, String>,
        body: String,
        maxAttempts: Int = 2,
        extractText: (String) -> String?,
    ): AiOutcome {
        var last: AiOutcome? = null
        for (attempt in 1..maxAttempts) {
            val response = try {
                transport.post(url, headers, body, TIMEOUT_MS)
            } catch (error: Exception) {
                last = AiOutcome.Failure("network: ${error.javaClass.simpleName}", retryable = true)
                continue
            }
            if (response.code in 200..299) {
                val text = extractText(response.body)
                if (text.isNullOrBlank()) {
                    last = AiOutcome.Failure("AI ตอบกลับว่าง", retryable = true)
                    continue
                }
                val receipt = AiReceiptParser.parse(text)
                if (receipt == null) {
                    return AiOutcome.Failure("AI ตอบไม่ใช่ JSON ที่อ่านได้", retryable = false)
                }
                return AiOutcome.Success(receipt, text)
            }
            val retryable = response.code == 429 || response.code >= 500
            last = AiOutcome.Failure(describeHttpError(response.code, response.body), retryable)
            if (!retryable) return last
        }
        return last ?: AiOutcome.Failure("AI ไม่ตอบ", retryable = true)
    }

    fun describeHttpError(code: Int, body: String): String {
        val hint = when (code) {
            400 -> "คำขอไม่ถูกต้อง"
            401, 403 -> "API key ไม่ผ่าน"
            404 -> "ไม่พบโมเดล/เส้นทาง"
            429 -> "ถูกจำกัดโควตา ลองใหม่ภายหลัง"
            else -> if (code >= 500) "เซิร์ฟเวอร์ AI ขัดข้อง" else "HTTP ผิดพลาด"
        }
        val snippet = body.trim().replace(Regex("\\s+"), " ").take(160)
        return if (snippet.isEmpty()) "$hint ($code)" else "$hint ($code): $snippet"
    }
}
