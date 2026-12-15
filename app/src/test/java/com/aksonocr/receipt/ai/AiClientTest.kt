package com.aksonocr.receipt.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiClientTest {

    private class FakeTransport(private val responses: List<HttpResponse>) : HttpTransport {
        val requests = ArrayList<Triple<String, Map<String, String>, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): HttpResponse {
            requests += Triple(url, headers, body)
            return responses[minOf(requests.size - 1, responses.size - 1)]
        }
    }

    private val geminiReply = """
        {"candidates":[{"content":{"parts":[{"text":"{\"merchant\":\"ร้านทดสอบ\",\"items\":[{\"name\":\"ข้าว\",\"amount\":100}],\"total\":100}"}]}}]}
    """.trimIndent()

    private val openAiReply = """
        {"choices":[{"message":{"content":"{\"merchant\":\"ร้านทดสอบ\",\"items\":[{\"name\":\"ข้าว\",\"amount\":100}],\"total\":100}"}}]}
    """.trimIndent()

    private val settings = AiSettings(
        presetId = AiPresets.GEMINI.id,
        baseUrl = AiPresets.GEMINI.baseUrl,
        model = "gemini-2.0-flash",
        offlineOnly = false,
        consentGiven = true,
    )

    @Test
    fun `gemini request carries the key in a header and the image inline`() {
        val transport = FakeTransport(listOf(HttpResponse(200, geminiReply)))
        val outcome = GeminiClient(transport).extract("QUJD", settings, "SECRET-KEY")
        assertTrue(outcome is AiOutcome.Success)
        val (url, headers, body) = transport.requests.single()
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent", url)
        assertEquals("SECRET-KEY", headers["x-goog-api-key"])
        assertTrue(body.contains("inline_data"))
        assertTrue(body.contains("image/jpeg"))
        assertTrue(body.contains("QUJD"))
        assertTrue(body.contains("responseMimeType"))
    }

    @Test
    fun `gemini failure message never contains the api key`() {
        val transport = FakeTransport(listOf(HttpResponse(401, "{\"error\":\"bad key\"}")))
        val outcome = GeminiClient(transport).extract("QUJD", settings, "SECRET-KEY")
        assertTrue(outcome is AiOutcome.Failure)
        val failure = outcome as AiOutcome.Failure
        assertFalse(failure.message.contains("SECRET-KEY"))
        assertTrue(failure.message.contains("401"))
        assertFalse(failure.retryable)
    }

    @Test
    fun `a server error is retried once`() {
        val transport = FakeTransport(listOf(HttpResponse(500, "oops"), HttpResponse(200, geminiReply)))
        val outcome = GeminiClient(transport).extract("QUJD", settings, "SECRET-KEY")
        assertTrue(outcome is AiOutcome.Success)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun `a missing key is refused before any request`() {
        val transport = FakeTransport(listOf(HttpResponse(200, geminiReply)))
        val outcome = GeminiClient(transport).extract("QUJD", settings, "   ")
        assertTrue(outcome is AiOutcome.Failure)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `openai compatible body has bearer auth and json response format`() {
        val transport = FakeTransport(listOf(HttpResponse(200, openAiReply)))
        val openSettings = settings.copy(
            presetId = AiPresets.OPENROUTER.id,
            baseUrl = "https://openrouter.ai/api/v1",
            model = "google/gemini-2.0-flash-001",
        )
        val outcome = OpenAiCompatibleClient(transport).extract("QUJD", openSettings, "SECRET-KEY")
        assertTrue(outcome is AiOutcome.Success)
        val (url, headers, body) = transport.requests.single()
        assertEquals("https://openrouter.ai/api/v1/chat/completions", url)
        assertEquals("Bearer SECRET-KEY", headers["Authorization"])
        assertTrue(body.contains("response_format"))
        assertTrue(body.contains("data:image/jpeg;base64,QUJD"))
        assertTrue(body.contains("google/gemini-2.0-flash-001"))
    }

    @Test
    fun `a non json answer is a hard failure`() {
        val transport = FakeTransport(listOf(HttpResponse(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ไม่ใช่ json\"}]}}]}")))
        val outcome = GeminiClient(transport).extract("QUJD", settings, "SECRET-KEY")
        assertTrue(outcome is AiOutcome.Failure)
        assertFalse((outcome as AiOutcome.Failure).retryable)
    }

    @Test
    fun `ai is refused while the offline switch is on`() {
        val offline = settings.copy(offlineOnly = true)
        assertFalse(offline.aiAllowed(hasKey = true))
        assertTrue(settings.aiAllowed(hasKey = true))
        assertFalse(settings.aiAllowed(hasKey = false))
        assertFalse(settings.copy(consentGiven = false).aiAllowed(hasKey = true))
    }
}
