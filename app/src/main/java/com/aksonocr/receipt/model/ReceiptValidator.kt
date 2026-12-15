package com.aksonocr.receipt.model

import kotlin.math.abs

/** Reasons a receipt may not be imported without a human looking at it. */
enum class ReceiptIssue {
    NO_MERCHANT,
    NO_ITEMS,
    TOTAL_MISSING,
    ITEM_AMOUNT_MISMATCH,
    ITEMS_SUM_MISMATCH,
    TOTALS_MISMATCH,
    /** A printed row could be an item or a modifier — both readings exist. */
    AMBIGUOUS_ROWS,
    /** AI items that could not be matched back to a printed OCR line. */
    UNVERIFIED_ITEMS,
}

data class ValidationResult(
    val issues: List<ReceiptIssue>,
    val notes: List<String>,
    val safeToAutoImport: Boolean,
)

/**
 * Deterministic arithmetic gate. AI output is never trusted on its own: the numbers have to
 * reconcile with each other before a record can be imported.
 *
 * Thai receipts print VAT either added on top of the subtotal or already included in it, so the
 * total is accepted against both readings. Everything else must add up within 1 baht.
 */
object ReceiptValidator {

    const val MONEY_TOLERANCE = 1.00
    const val QTY_TOLERANCE = 1.00

    fun validate(receipt: Receipt, verification: VerificationReport? = null): ValidationResult {
        val issues = ArrayList<ReceiptIssue>()
        val notes = ArrayList<String>()

        if (receipt.merchant.isNullOrBlank()) issues += ReceiptIssue.NO_MERCHANT
        if (receipt.items.isEmpty()) issues += ReceiptIssue.NO_ITEMS
        val total = receipt.total
        if (total == null || total <= 0.0) issues += ReceiptIssue.TOTAL_MISSING

        var itemMismatch = 0
        for (item in receipt.items) {
            val qty = item.qty
            val unitPrice = item.unitPrice
            if (qty == null || unitPrice == null) continue
            if (abs(qty * unitPrice - item.amount) > QTY_TOLERANCE) itemMismatch++
        }
        if (itemMismatch > 0) {
            issues += ReceiptIssue.ITEM_AMOUNT_MISMATCH
            notes += "qty x unitPrice != amount on $itemMismatch item(s)"
        }

        val itemsSum = receipt.items.sumOf { it.amount }
        val subtotal = receipt.subtotal
        if (subtotal != null && receipt.items.isNotEmpty() && abs(itemsSum - subtotal) > MONEY_TOLERANCE) {
            issues += ReceiptIssue.ITEMS_SUM_MISMATCH
            notes += "items sum ${format(itemsSum)} != subtotal ${format(subtotal)}"
        }

        if (total != null && total > 0.0 && (receipt.items.isNotEmpty() || subtotal != null)) {
            val candidates = totalCandidates(receipt, itemsSum)
            if (candidates.none { abs(it - total) <= MONEY_TOLERANCE }) {
                issues += ReceiptIssue.TOTALS_MISMATCH
                notes += "total ${format(total)} matches none of ${candidates.map { format(it) }}"
            }
        }

        if (receipt.ambiguousLines.isNotEmpty()) {
            issues += ReceiptIssue.AMBIGUOUS_ROWS
            notes += "ambiguous rows: ${receipt.ambiguousLines.joinToString(" | ")}"
        }
        if (verification != null && verification.unverified.isNotEmpty()) {
            issues += ReceiptIssue.UNVERIFIED_ITEMS
            notes += "not found on the printed lines: ${verification.unverified.joinToString(" | ")}"
        }

        return ValidationResult(
            issues = issues,
            notes = notes,
            safeToAutoImport = issues.isEmpty(),
        )
    }

    /** Every total the printed numbers can honestly add up to (VAT added or VAT included). */
    fun totalCandidates(receipt: Receipt, itemsSum: Double): List<Double> {
        val vat = receipt.vat ?: 0.0
        val discount = receipt.discount ?: 0.0
        val service = receipt.serviceCharge ?: 0.0
        val out = ArrayList<Double>(4)
        val bases = ArrayList<Double>()
        receipt.subtotal?.let { bases += it }
        if (receipt.items.isNotEmpty()) bases += itemsSum
        for (base in bases) {
            out += base + vat - discount + service
            out += base - discount + service
        }
        return out.distinct()
    }

    private fun format(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)
}
