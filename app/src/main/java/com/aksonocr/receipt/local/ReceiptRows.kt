package com.aksonocr.receipt.local

import com.aksonocr.receipt.ai.AiReceiptParser
import com.aksonocr.receipt.core.domain.RecognizedLine
import com.aksonocr.receipt.core.text.ThaiText
import com.aksonocr.receipt.model.Receipt
import com.aksonocr.receipt.parse.MoneyResolver
import com.aksonocr.receipt.parse.RowGrammar
import com.aksonocr.receipt.parse.RowKind
import kotlin.math.max
import kotlin.math.min

/**
 * Local fallback: turns detected text lines into a [Receipt] without any AI call.
 *
 * Two jobs, kept apart on purpose:
 * 1. **Header** (this file): grouping lines into rows and reading merchant, date, time, tax id.
 * 2. **Money** ([RowGrammar] + [MoneyResolver]): what each row means and whether the printed
 *    numbers add up. That is shared with the AI path so both are judged by the same rules.
 */
object ReceiptRows {

    data class Row(val text: String, val top: Int, val bottom: Int, val left: Int, val right: Int)

    private val DATE_REGEX = Regex("(\\d{1,2}[./]\\d{1,2}[./]\\d{2,4})|(\\d{4}-\\d{2}-\\d{2})")
    /** A clock time needs the colon: "12.00" is money, not 12:00. */
    private val TIME_REGEX = Regex("(?<![\\d.])(\\d{1,2}):(\\d{2})(?!\\d)")
    private val TAX_ID_REGEX = Regex(
        "(?:tax\\s*(?:id)?|เลขประจำตัวผู้เสียภาษี)\\s*[:#.\\s]*(\\d{13})(?!\\d)",
        RegexOption.IGNORE_CASE,
    )

    /** Rows that can never be the merchant name. */
    private val MERCHANT_SKIP = listOf(
        "receipt", "ใบเสร็จ", "ใบกำกับ", "tax id", "เลขประจำตัวผู้เสียภาษี", "เลขที่", "วันที่", "โทร",
        "tel", "vat code", "pos#", "total", "ยอดรวม", "ยอดสุทธิ", "พร้อมเพย์", "cash", "เงินสด",
    ).map { ThaiText.fold(it) }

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
        var taxId: String? = null

        for (row in rows) {
            if (date == null) {
                DATE_REGEX.find(row.text)?.let { date = AiReceiptParser.normaliseDate(it.value) }
            }
            if (time == null) {
                TIME_REGEX.find(row.text)?.let { match ->
                    time = AiReceiptParser.normaliseTime("${match.groupValues[1]}:${match.groupValues[2]}")
                }
            }
            if (taxId == null) {
                TAX_ID_REGEX.find(row.text)?.let { taxId = it.groupValues[1] }
            }
            if (merchant == null) {
                val parsed = RowGrammar.parse(row.text)
                val folded = ThaiText.fold(row.text)
                val hasMoney = parsed.amount != null
                val isMoneyRow = parsed.kind != RowKind.HEADER && parsed.kind != RowKind.UNKNOWN
                if (!hasMoney && !isMoneyRow && row.text.count { it.isLetter() } >= 3 &&
                    MERCHANT_SKIP.none { folded.contains(it) }
                ) {
                    merchant = row.text.trim()
                }
            }
        }

        val resolution = MoneyResolver.resolve(rows.map { RowGrammar.parse(it.text) }, Receipt.SOURCE_LOCAL)
        return resolution.receipt.copy(
            merchant = merchant,
            date = date,
            time = time,
            taxId = taxId,
            rawText = rows.joinToString("\n") { it.text },
        )
    }

    /** The money printed at the right end of a row, or null when the row ends in text. */
    fun trailingAmount(text: String): Double? = RowGrammar.parse(text).amount

    private const val OVERLAP_RATIO = 0.5f
}
