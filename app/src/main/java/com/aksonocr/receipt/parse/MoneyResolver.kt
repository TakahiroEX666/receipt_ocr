package com.aksonocr.receipt.parse

import com.aksonocr.receipt.model.Receipt
import com.aksonocr.receipt.model.ReceiptItem
import com.aksonocr.receipt.model.ReceiptIssue
import com.aksonocr.receipt.model.ReceiptValidator

data class Resolution(
    val receipt: Receipt,
    val reconciled: Boolean,
    val ambiguousLines: List<String>,
    val notes: List<String>,
)

/**
 * Turns tokenized rows into money the way a cashier would add it up:
 *
 * ```
 * Σ items + vat + serviceCharge − discount === total
 * ```
 *
 * Nothing here guesses. When a row could be read two ways (a "promo" line that also has a price,
 * or an item whose name looks like a discount) the row is reported in [Resolution.ambiguousLines]
 * and the safety gate keeps the record a DRAFT instead of picking one reading.
 */
object MoneyResolver {

    fun resolve(rows: List<ParsedRow>, source: String): Resolution {
        val items = ArrayList<ReceiptItem>()
        val ambiguous = ArrayList<String>()
        val notes = ArrayList<String>()
        var subtotal: Double? = null
        var vat: Double? = null
        var discount: Double? = null
        var serviceCharge: Double? = null
        var total: Double? = null

        // A wrapped item name and its price on the next row count as one purchase.
        for (row in RowGrammar.joinContinuations(rows)) {
            val amount = row.amount
            when (row.kind) {
                RowKind.ITEM -> {
                    val name = row.name ?: continue
                    val value = amount ?: continue
                    if (value < 0.0) {
                        // "คืนสินค้า -12.00": a return reduces the bill, it is never a purchase.
                        discount = (discount ?: 0.0) + (-value)
                        notes += "return line treated as a discount: ${row.raw}"
                        continue
                    }
                    if (value <= 0.0) continue
                    if (RowGrammar.nameLooksLikeDetail(name)) {
                        // A unit-price annotation ("2.000@ 12.00/PCS") that OCR glued onto a
                        // totals row: its money belongs to that row, not to a purchase.
                        notes += "detail row ignored: ${row.raw}"
                        continue
                    }
                    if (RowGrammar.nameSuggestsModifier(name)) {
                        // "ส่วนลด..." printed without the usual word order: could be an item or a
                        // modifier — never silently choose.
                        ambiguous += row.raw
                    }
                    items += ReceiptItem(
                        name = name,
                        qty = row.qty,
                        unitPrice = row.unitPrice,
                        amount = value,
                        unit = row.unit,
                    )
                }
                RowKind.DISCOUNT -> if (amount != null) discount = (discount ?: 0.0) + kotlin.math.abs(amount)
                RowKind.PROMO -> if (amount != null) {
                    // A promo line with a price usually reduces the bill, but some shops print the
                    // free item's value without reducing anything. Both readings reconcile
                    // differently, so the row is flagged instead of assumed.
                    discount = (discount ?: 0.0) + amount
                    ambiguous += row.raw
                    notes += "promo row treated as a discount: ${row.raw}"
                }
                RowKind.FEE -> if (amount != null) serviceCharge = (serviceCharge ?: 0.0) + amount
                RowKind.VAT -> if (amount != null) vat = amount
                RowKind.SUBTOTAL -> if (amount != null) subtotal = amount
                RowKind.TOTAL -> if (amount != null) total = amount
                RowKind.PAYMENT, RowKind.SAVINGS, RowKind.HEADER, RowKind.UNKNOWN -> Unit
            }
        }

        val resolvedTotal = total ?: if (subtotal != null || items.isNotEmpty()) {
            subtotal ?: items.sumOf { it.amount }
        } else {
            null
        }

        val receipt = Receipt(
            items = items,
            subtotal = subtotal,
            vat = vat,
            discount = discount,
            serviceCharge = serviceCharge,
            total = resolvedTotal,
            source = source,
            ambiguousLines = ambiguous,
        )
        val validation = ReceiptValidator.validate(receipt)
        val reconciled = !validation.issues.contains(ReceiptIssue.TOTALS_MISMATCH) &&
            !validation.issues.contains(ReceiptIssue.ITEMS_SUM_MISMATCH)
        if (!reconciled) {
            notes += "money does not reconcile: ${validation.notes.joinToString("; ")}"
            resolvedTotal?.let { printed ->
                val candidates = ReceiptValidator.totalCandidates(receipt, items.sumOf { it.amount })
                val closest = candidates.minByOrNull { kotlin.math.abs(it - printed) }
                if (closest != null) {
                    notes += String.format(
                        java.util.Locale.US,
                        "closest reading %.2f (off by %.2f)",
                        closest,
                        kotlin.math.abs(closest - printed),
                    )
                }
            }
        }
        return Resolution(receipt = receipt, reconciled = reconciled, ambiguousLines = ambiguous, notes = notes)
    }
}
