package com.aksonocr.receipt.local

import android.content.Context
import android.graphics.Bitmap
import com.aksonocr.receipt.core.detection.OnnxDbTextDetector
import com.aksonocr.receipt.core.domain.RecognizedLine
import com.aksonocr.receipt.core.recognition.AksonRecognitionEngine
import com.aksonocr.receipt.core.recognition.CharsetLoader
import com.aksonocr.receipt.core.util.BitmapUtils
import com.aksonocr.receipt.model.Receipt
import java.io.Closeable

/**
 * Offline path: the detached text detector (det.onnx) + the Akson recognizer (rec.onnx) read the
 * cropped receipt, then [ReceiptRows] turns the lines into a [Receipt].
 *
 * Same models as the slip app; no ML Kit, no network.
 */
class LocalReceiptOcr(context: Context) : Closeable {

    private val detector: OnnxDbTextDetector
    private val engine: AksonRecognitionEngine

    init {
        val assets = context.applicationContext.assets
        detector = OnnxDbTextDetector(readAsset(assets, "akson_ocr/det.onnx"))
        val charset = CharsetLoader.parse(
            assets.open("akson_ocr/rec_charset.json").use { String(it.readBytes(), Charsets.UTF_8) },
        )
        val model = readAsset(assets, "akson_ocr/rec.onnx")
        engine = AksonRecognitionEngine(model, charset)
    }

    /** Reads every detected line of the crop, top to bottom. */
    fun read(bitmap: Bitmap): List<RecognizedLine> {
        val boxes = detector.detect(bitmap).boxes.sortedWith(compareBy({ it.top }, { it.left }))
        val lines = ArrayList<RecognizedLine>(boxes.size)
        for (box in boxes) {
            if (box.height < MIN_LINE_HEIGHT || box.width < MIN_LINE_WIDTH) continue
            val padded = box.paddedForRecognition(bitmap.width, bitmap.height)
            val crop = BitmapUtils.crop(bitmap, padded) ?: continue
            try {
                val recognition = engine.recognize(crop, upsideDownCheck = false)
                if (recognition.text.isNotBlank()) {
                    lines += RecognizedLine(
                        text = recognition.text.trim(),
                        confidence = recognition.confidence,
                        box = padded,
                        upsideDown = recognition.upsideDown,
                        geometricConfidence = recognition.geometricConfidence,
                        engineId = "akson-thai",
                    )
                }
            } catch (error: Exception) {
                android.util.Log.w(TAG, "อ่านบรรทัดล้มเหลว box=$padded", error)
            } finally {
                BitmapUtils.safeRecycle(crop)
            }
        }
        return lines
    }

    fun recognize(bitmap: Bitmap): Receipt = ReceiptRows.parse(read(bitmap))

    override fun close() {
        runCatching { detector.close() }
        runCatching { engine.close() }
    }

    private fun readAsset(assets: android.content.res.AssetManager, path: String): ByteArray =
        assets.open(path).use { it.readBytes() }

    companion object {
        private const val TAG = "LocalReceiptOcr"
        private const val MIN_LINE_HEIGHT = 6
        private const val MIN_LINE_WIDTH = 12
    }
}
