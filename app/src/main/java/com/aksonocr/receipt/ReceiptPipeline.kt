package com.aksonocr.receipt

import android.graphics.Bitmap
import android.util.Base64
import com.aksonocr.receipt.ai.AiKind
import com.aksonocr.receipt.ai.AiOutcome
import com.aksonocr.receipt.ai.AiSettings
import com.aksonocr.receipt.ai.GeminiClient
import com.aksonocr.receipt.ai.OpenAiCompatibleClient
import com.aksonocr.receipt.ai.ReceiptAiClient
import com.aksonocr.receipt.ai.UrlConnectionTransport
import com.aksonocr.receipt.capture.Bitmaps
import com.aksonocr.receipt.model.Receipt
import com.aksonocr.receipt.model.ReceiptValidator
import com.aksonocr.receipt.model.ValidationResult

data class PipelineResult(
    val receipt: Receipt,
    val validation: ValidationResult,
    val source: String,
    /** Why the AI path was skipped or failed; null when the AI answered. */
    val note: String?,
)

/**
 * Crop in, receipt out. AI first (when the user allowed it and has a key), local OCR as the
 * fallback. The arithmetic gate runs on both paths, so the AI never bypasses it.
 */
class ReceiptPipeline(private val app: ReceiptApp) {

    private val transport = UrlConnectionTransport()

    fun process(crop: Bitmap, settings: AiSettings): PipelineResult {
        val key = app.keyStore.load()
        var note: String? = null
        if (settings.aiAllowed(key.isNotEmpty())) {
            val jpeg = Base64.encodeToString(Bitmaps.encodeJpeg(crop), Base64.NO_WRAP)
            when (val outcome = clientFor(settings.kind).extract(jpeg, settings, key)) {
                is AiOutcome.Success -> return PipelineResult(
                    receipt = outcome.receipt,
                    validation = ReceiptValidator.validate(outcome.receipt),
                    source = Receipt.SOURCE_AI,
                    note = null,
                )
                is AiOutcome.Failure -> note = outcome.message
            }
        } else {
            note = if (settings.offlineOnly) "โหมดออฟไลน์" else if (key.isEmpty()) "ยังไม่ได้ใส่ API key" else null
        }
        val receipt = app.localOcr().recognize(crop)
        return PipelineResult(
            receipt = receipt,
            validation = ReceiptValidator.validate(receipt),
            source = Receipt.SOURCE_LOCAL,
            note = note,
        )
    }

    private fun clientFor(kind: AiKind): ReceiptAiClient = when (kind) {
        AiKind.GEMINI -> GeminiClient(transport)
        AiKind.OPENAI_COMPATIBLE -> OpenAiCompatibleClient(transport)
    }
}
