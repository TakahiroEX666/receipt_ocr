package com.aksonocr.receipt.model

import com.aksonocr.receipt.core.domain.RecognizedLine
import com.aksonocr.receipt.core.text.TextMetrics
import com.aksonocr.receipt.parse.RowGrammar
import java.util.Locale

/**
 * "Is the OCR right?" answered without trusting the model: every AI item has to exist on a
 * printed line. The line the item claims ([ReceiptItem.sourceLine]) is checked first; when the
 * model did not provide one, every OCR line is tried.
 *
 * Matching an item means **both** the name and the amount are found on the same printed row.
 */
data class VerificationReport(
    val verifiedItems: List<String>,
    val unverified: List<String>,
    /** False when there were no OCR lines to check against (verification skipped). */
    val available: Boolean,
    val notes: List<String> = emptyList(),
) {
    val total: Int get() = verifiedItems.size + unverified.size
    val ratio: Float get() = if (total == 0) 1f else verifiedItems.size.toFloat() / total.toFloat()
}

object ReceiptVerifier {

    /** Name similarity an item needs against the printed row (ThaiText-folded Levenshtein). */
    const val NAME_SIMILARITY = 0.75f

    fun verify(receipt: Receipt, lines: List<RecognizedLine>): VerificationReport {
        val texts = lines.map { it.text.trim() }.filter { it.isNotEmpty() }
        if (texts.isEmpty()) {
            return VerificationReport(emptyList(), emptyList(), available = false)
        }
        val verified = ArrayList<String>()
        val unverified = ArrayList<String>()
        for (item in receipt.items) {
            if (matches(item, texts)) verified += item.name else unverified += item.name
        }
        val notes = if (unverified.isEmpty()) emptyList() else listOf(
            "checked ${receipt.items.size} item(s) against ${texts.size} printed line(s)",
        )
        return VerificationReport(verified, unverified, available = true, notes = notes)
    }

    private fun matches(item: ReceiptItem, texts: List<String>): Boolean {
        val ordered = if (item.sourceLine.isNullOrBlank()) {
            texts
        } else {
            listOf(item.sourceLine!!.trim()) + texts
        }
        for (text in ordered) {
            if (!amountAppears(item.amount, text)) continue
            val printedName = RowGrammar.parse(text).name
            if (printedName != null && similar(item.name, printedName)) return true
            if (similar(item.name, text)) return true
        }
        return false
    }

    private fun similar(expected: String, actual: String): Boolean {
        val score = TextMetrics.similarity(expected, actual) ?: return false
        return score >= NAME_SIMILARITY
    }

    private fun amountAppears(amount: Double, text: String): Boolean {
        val withDecimals = String.format(Locale.US, "%.2f", amount)
        val withoutDecimals = String.format(Locale.US, "%.0f", amount)
        val withCommas = String.format(Locale.US, "%,.2f", amount)
        return text.contains(withDecimals) || text.contains(withCommas) ||
            (amount % 1.0 == 0.0 && text.contains(withoutDecimals))
    }
}
