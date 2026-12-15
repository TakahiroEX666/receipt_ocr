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
        // A model often reports a multi-line sourceLine ("name\n24.00\n2.000@ 12.00/PCS"): the
        // name and the money are on different printed rows, so the claim is checked line by line.
        val claimed = item.sourceLine.orEmpty()
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (claimed.isNotEmpty() && blockMatches(item, claimed)) return true

        for (index in texts.indices) {
            if (lineMatches(item, texts[index])) return true
            // Multi-line items: the name is on one printed row and the money on a neighbour.
            val printedName = RowGrammar.parse(texts[index]).name
            if (printedName != null && similar(item.name, printedName)) {
                val neighbours = listOfNotNull(texts.getOrNull(index - 1), texts.getOrNull(index + 1))
                if (neighbours.any { amountAppears(item.amount, it) }) return true
            }
        }
        return false
    }

    /** Name and amount may sit on different rows of the claimed block. */
    private fun blockMatches(item: ReceiptItem, lines: List<String>): Boolean {
        val hasAmount = lines.any { amountAppears(item.amount, it) }
        if (!hasAmount) return false
        return lines.any { lineMatchesName(item, it) }
    }

    private fun lineMatches(item: ReceiptItem, text: String): Boolean =
        amountAppears(item.amount, text) && lineMatchesName(item, text)

    private fun lineMatchesName(item: ReceiptItem, text: String): Boolean {
        val printedName = RowGrammar.parse(text).name
        if (printedName != null && similar(item.name, printedName)) return true
        return similar(item.name, text)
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
