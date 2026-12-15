package com.aksonocr.receipt.local

import com.aksonocr.receipt.ai.AiReceiptParser
import com.aksonocr.receipt.core.domain.RecognizedLine
import com.aksonocr.receipt.core.text.ThaiText
import com.aksonocr.receipt.model.Receipt
import com.aksonocr.receipt.model.ReceiptItem
import kotlin.math.max
import kotlin.math.min

/**
 * Local fallback: turns detected text lines into a [Receipt] without any AI call.
 *
 * A receipt is a table, so the unit is a **row** (lines that share a horizontal band) and the
 * money is whatever sits at the right end of that row. Every decision here is a plain rule and
 * is unit-tested — the AI path does not depend on it, it is only what keeps the app useful
 * offline.
 */
object ReceiptRows {

    data class Row(val text: String, val top: Int, val bottom: Int, val left: Int, val right: Int)

    /**
     * Every marker is stored **folded** because the row text is folded before matching, and
     * `ThaiText.fold` drops vowels and tone marks ("รวมเงิน" -> "รวมเงน"). Comparing a folded
     * haystack against raw Thai needles silently never matches.
     */
    private val TOTAL_MARKERS = foldAll(
        "total", "grand total", "total due", "ยอดรวมทั้งสิ้น", "รวมทั้งสิ้น", "ยอดสุทธิ", "รวมสุทธิ", "สุทธิ",
    )
    private val SUBTOTAL_MARKERS = foldAll(
        "subtotal", "sub total", "ยอดรวมสินค้า", "รวมเงิน", "ราคารวม", "ยอดก่อนภาษี",
    )
    private val VAT_MARKERS = foldAll("vat", "ภาษีมูลค่าเพิ่ม", "ภาษี")
    private val DISCOUNT_MARKERS = foldAll("ส่วนลด", "discount")
    private val SERVICE_MARKERS = foldAll("ค่าบริการ", "service charge", "service")
    private val PAYMENT_MARKERS = foldAll(
        "เงินสด", "cash", "เงินทอน", "change", "qr", "พร้อมเพย์", "บัตร", "card", "โอน", "transfer",
    )
    private val MERCHANT_SKIP = foldAll(
        "receipt", "ใบเสร็จ", "ใบกำกับ", "tax id", "เลขประจำตัวผู้เสียภาษี", "เลขที่", "วันที่", "โทร", "tel",
    )

    private fun foldAll(vararg needles: String): List<String> = needles.map { ThaiText.fold(it) }
    private val AMOUNT_REGEX = Regex("(?<![\\d.])(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{2})?|\\d+\\.\\d{2})\\s*$")
    private val DATE_REGEX = Regex("(\\d{1,2}[./]\\d{1,2}[./]\\d{2,4})|(\\d{4}-\\d{2}-\\d{2})")
    private val TIME_REGEX = Regex("(\\d{1,2}[:.]\\d{2})(?:\\s*น)?")
    private val QTY_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*[xX×]\\s*(\\d+(?:\\.\\d{1,2})?)")

    /** Groups lines into rows by vertical overlap, then sorts each row left-to-right. */
    fun rows(lines: List<RecognizedLine>): List<Row> {
        val sorted = lines.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val groups = ArrayList<MutableList<RecognizedLine>>()
        for (line in sorted) {
            val target = groups.lastOrNull { it.isNotEmpty() && overlaps(it.first(), line) }
            if (target != null) target += line else groups += mutableListOf(line)
        }
        return groups.map { group ->
            val ordered = group.sortedBy { it.box.left }
            Row(
                text = ordered.joinToString("  ") { it.text.trim() }.trim(),
                top = ordered.minOf { it.box.top },
                bottom = ordered.maxOf { it.box.bottom },
                left = ordered.minOf { it.box.left },
                right = ordered.maxOf { it.box.right },
            )
        }
    }

    private fun overlaps(first: RecognizedLine, second: RecognizedLine): Boolean {
        val top = max(first.box.top, second.box.top)
        val bottom = min(first.box.bottom, second.box.bottom)
        val overlap = bottom - top
        if (overlap <= 0) return false
        val smaller = min(first.box.height, second.box.height).coerceAtLeast(1)
        return overlap.toFloat() / smaller.toFloat() >= OVERLAP_RATIO
    }

    fun parse(lines: List<RecognizedLine>): Receipt {
        val rows = rows(lines)
        var merchant: String? = null
        var date: String? = null
        var time: String? = null
        var subtotal: Double? = null
        var vat: Double? = null
        var discount: Double? = null
        var serviceCharge: Double? = null
        var total: Double? = null
        var taxId: String? = null
        val items = ArrayList<ReceiptItem>()

        for (row in rows) {
            val folded = ThaiText.fold(row.text)
            val amount = trailingAmount(row.text)
            DATE_REGEX.find(row.text)?.let { match ->
                if (date == null) date = AiReceiptParser.normaliseDate(match.value)
            }
            TIME_REGEX.find(row.text)?.let { match ->
                val candidate = AiReceiptParser.normaliseTime(match.value)
                if (time == null && candidate != null) time = candidate
            }
            Regex("(?:tax|ภาษี)?\\s*(?:id|เลขประจำตัวผู้เสียภาษี)?[:\\s]*(\\d{13})(?!\\d)")
                .find(row.text)
                ?.let { if (taxId == null) taxId = it.groupValues[1] }

            if (merchant == null && looksLikeMerchant(row.text, folded) && !containsAny(folded, MERCHANT_SKIP)) {
                merchant = row.text.trim()
            }
            if (amount == null) continue

            when {
                containsAny(folded, TOTAL_MARKERS) -> total = amount
                containsAny(folded, SUBTOTAL_MARKERS) -> subtotal = amount
                containsAny(folded, VAT_MARKERS) -> vat = amount
                containsAny(folded, DISCOUNT_MARKERS) -> discount = amount
                containsAny(folded, SERVICE_MARKERS) -> serviceCharge = amount
                containsAny(folded, PAYMENT_MARKERS) -> Unit
                else -> itemOf(row.text, amount)?.let { items += it }
            }
        }

        return Receipt(
            merchant = merchant,
            date = date,
            time = time,
            items = items,
            subtotal = subtotal,
            vat = vat,
            discount = discount,
            serviceCharge = serviceCharge,
            total = total ?: if (items.isNotEmpty() && subtotal == null) items.sumOf { it.amount } else null,
            taxId = taxId,
            source = Receipt.SOURCE_LOCAL,
            rawText = rows.joinToString("\n") { it.text },
        )
    }

    /** The money printed at the right end of a row, or null when the row ends in text. */
    fun trailingAmount(text: String): Double? {
        val trimmed = text.trim()
        val match = AMOUNT_REGEX.find(trimmed) ?: return null
        val value = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        return if (value > 0.0) value else null
    }

    private fun itemOf(text: String, amount: Double): ReceiptItem? {
        val trimmed = text.trim()
        val match = AMOUNT_REGEX.find(trimmed)
        val name = if (match != null) trimmed.substring(0, match.range.first) else trimmed
        val cleaned = name.trim().trimEnd('.', '-', '=', ':', ' ', 'x', 'X', '×').trim()
        if (cleaned.count { it.isLetter() } < 2) return null
        val qtyMatch = QTY_REGEX.find(cleaned)
        val qty = qtyMatch?.groupValues?.get(1)?.toDoubleOrNull()
        val unitPrice = qtyMatch?.groupValues?.get(2)?.toDoubleOrNull()
        val displayName = if (qtyMatch != null) {
            cleaned.removeRange(qtyMatch.range).trim().trimEnd('-', ':', '*', ' ').trim()
        } else {
            cleaned
        }
        return ReceiptItem(
            name = displayName.ifEmpty { cleaned },
            qty = qty,
            unitPrice = unitPrice,
            amount = amount,
        )
    }

    private fun looksLikeMerchant(text: String, folded: String): Boolean {
        val letters = text.count { it.isLetter() }
        if (letters < 3) return false
        if (trailingAmount(text) != null) return false
        return !containsAny(folded, TOTAL_MARKERS + SUBTOTAL_MARKERS + VAT_MARKERS)
    }

    private fun containsAny(haystack: String, needles: List<String>): Boolean =
        needles.any { haystack.contains(it) }

    private const val OVERLAP_RATIO = 0.5f
}
