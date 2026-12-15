package com.aksonocr.receipt.core.detection

import com.aksonocr.receipt.core.domain.LineBox

/**
 * Result of one detection pass: boxes, and why they might be missing.
 * (copied from scan_ocr_akson-main: MlKitTextDetector.kt — ML Kit itself is not copied.)
 */
data class DetectionResult(
    val boxes: List<LineBox> = emptyList(),
    /** Non-null when the detector itself failed (as opposed to "this image has no text"). */
    val failure: String? = null,
    val onnxBoxes: Int = 0,
    val mlkitBoxes: Int = 0,
    val inputWidth: Int = 0,
    val inputHeight: Int = 0,
    val diagnostics: String = "",
)
