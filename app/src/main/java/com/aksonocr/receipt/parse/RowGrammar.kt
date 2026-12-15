package com.aksonocr.receipt.parse

import com.aksonocr.receipt.core.text.ThaiText

/** What a printed row means. Only [ITEM] rows become purchases. */
enum class RowKind {
    ITEM,
    DISCOUNT,
    PROMO,
    FEE,
    PAYMENT,
    SAVINGS,
    SUBTOTAL,
    TOTAL,
    VAT,
    HEADER,
    UNKNOWN,
}

/**
 * One printed row after tokenizing: the quantity, unit, unit price, amount and name are pulled
 * out of the text so the money resolver never has to look at raw strings.
 *
 * This is a **grammar over row shapes**, not a rule per shop. Every Thai receipt row seen so far
 * fits one of these shapes:
 * ```
 * name                             12.00    (plain)
 * 1  name                          12.00    (quantity column on the left, 7-Eleven)
 * 2  name  @15.00                  30.00    (@ unit price in the middle)
 * name  *2  130.00 / 260.00                 (unit / amount, Makro)
 * name  *3 กก  100.00 / 300.00              (weighted quantity with a unit)
 * name  2 x 45.00                  90.00    (inline "qty x unit")
 * name  ฿49                                 (integer money with a currency sign)
 * ```
 */
data class ParsedRow(
    val raw: String,
    val kind: RowKind,
    val name: String? = null,
    val qty: Double? = null,
    val unit: String? = null,
    val unitPrice: Double? = null,
    val amount: Double? = null,
    /** The name part even when the row has no amount (used to join a wrapped item). */
    val body: String? = null,
)

object RowGrammar {

    private val TOTAL_WORDS = foldAll(
        "total", "grand total", "total due", "ยอดรวมทั้งสิ้น", "รวมทั้งสิ้น", "ยอดสุทธิ", "รวมสุทธิ",
        "สุทธิ", "รวมทั้งหมด", "ยอดชำระ", "จำนวนเงินที่ชำระ",
    )
    private val SUBTOTAL_WORDS = foldAll(
        "subtotal", "sub total", "ยอดรวมสินค้า", "รวมเงิน", "ราคารวม", "ยอดก่อนภาษี", "ยอดรวม",
    )
    private val VAT_WORDS = foldAll("vat", "ภาษีมูลค่าเพิ่ม", "ภาษี")
    private val DISCOUNT_WORDS = foldAll("ส่วนลด", "discount", "ลดราคา", "ราคาลด")
    // NOTE: no "1+1" here — ThaiText.fold drops "+" so it becomes "11" and every row that
    // contains the digits 11 (prices, TIDs, branch numbers) would look like a promotion.
    private val PROMO_WORDS = foldAll("โปรโมชั่น", "promotion", "promo", "แถม", "ฟรี")
    // "counter service" contains "service", so a bare "service" must not be a fee keyword;
    // PAYMENT is also checked before FEE below.
    private val FEE_WORDS = foldAll("ค่าบริการ", "service charge", "ค่าธรรมเนียม", "fee")
    private val PAYMENT_WORDS = foldAll(
        "เงินสด", "cash", "เงินทอน", "change", "qr", "พร้อมเพย์", "บัตร", "card", "โอน", "transfer",
        "payatall", "counter service", "truemoney", "wallet",
    )
    private val SAVINGS_WORDS = foldAll("ประหยัด", "savings", "you save", "saved")

    private const val MONEY = "(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{2})?|\\d+(?:\\.\\d{2}))"

    /** "130.00 / 260.00" — unit price on the left, line amount on the right. */
    private val UNIT_SLASH_AMOUNT = Regex("$MONEY\\s*/\\s*$MONEY\\s*$")
    private val AMOUNT_AT_END = Regex("(?:฿|THB\\s*)?$MONEY\\s*$")

    /** "คืนสินค้า -12.00" — a return reduces the bill instead of adding to it. */
    private val NEGATIVE_AMOUNT_AT_END = Regex("[-−]\\s*$MONEY\\s*$")
    private val SYMBOL_INTEGER_AT_END = Regex("(?:฿|THB)\\s*(\\d{1,6})\\s*$")
    private val LEADING_QUANTITY = Regex("^\\s*(\\d{1,3})\\s+(?=\\S)")
    private val STAR_QUANTITY = Regex("\\*(\\d+(?:\\.\\d+)?)\\s*(กก\\.?|kg|ชิ้น|แพ็ค|ลูก|ขวด|กล่อง|กระป๋อง|ถุง)?", RegexOption.IGNORE_CASE)
    private val AT_UNIT_PRICE = Regex("@\\s*(\\d+(?:\\.\\d{1,2})?)")
    private val X_QUANTITY = Regex("(\\d+(?:\\.\\d+)?)\\s*[xX×]\\s*(\\d+(?:\\.\\d{1,2})?)")

    private fun foldAll(vararg needles: String): List<String> = needles.map { ThaiText.fold(it) }

    fun parse(raw: String): ParsedRow {
        val text = raw.trim()
        if (text.isEmpty()) return ParsedRow(raw, RowKind.HEADER)
        val folded = ThaiText.fold(text)
        val keywordKind = kindFromKeywords(folded)

        val slash = UNIT_SLASH_AMOUNT.find(text)
        var amount: Double? = null
        var unitPrice: Double? = null
        var body = text
        val negative = NEGATIVE_AMOUNT_AT_END.find(text)
        if (slash != null) {
            unitPrice = money(slash.groupValues[1])
            amount = money(slash.groupValues[2])
            body = text.substring(0, slash.range.first)
        } else if (negative != null) {
            amount = money(negative.groupValues[1])?.let { -it }
            body = text.substring(0, negative.range.first)
        } else {
            val match = AMOUNT_AT_END.find(text)
            if (match != null) {
                amount = money(match.groupValues[1])
                body = text.substring(0, match.range.first)
            } else {
                val symbol = SYMBOL_INTEGER_AT_END.find(text)
                if (symbol != null) {
                    amount = symbol.groupValues[1].toDoubleOrNull()
                    body = text.substring(0, symbol.range.first)
                }
            }
        }

        var qty: Double? = null
        var unit: String? = null
        var rest = body.trim()

        // "ชาเนสที *2", "เนื้อหมูสับ *3 กก"
        STAR_QUANTITY.find(rest)?.let { star ->
            qty = star.groupValues[1].toDoubleOrNull()
            unit = star.groupValues[2].takeIf { it.isNotBlank() }
            rest = rest.removeRange(star.range).trim()
        }
        // "1  น้ำแข็งยูนิค" — the left column.
        if (qty == null) {
            LEADING_QUANTITY.find(rest)?.let { leading ->
                qty = leading.groupValues[1].toDoubleOrNull()
                rest = rest.substring(leading.range.last + 1).trim()
            }
        }
        // "เจเล่บิวตี้  @15.00"
        AT_UNIT_PRICE.find(rest)?.let { at ->
            if (unitPrice == null) unitPrice = at.groupValues[1].toDoubleOrNull()
            rest = rest.removeRange(at.range).trim()
        }
        // "ชาเขียว 2 x 45.00"
        X_QUANTITY.find(rest)?.let { inline ->
            if (qty == null) qty = inline.groupValues[1].toDoubleOrNull()
            if (unitPrice == null) unitPrice = inline.groupValues[2].toDoubleOrNull()
            rest = rest.removeRange(inline.range).trim()
        }

        val name = rest.trim().trimEnd('.', '-', '=', ':', '*', ' ').trim().ifEmpty { null }

        val kind = when {
            keywordKind != null -> keywordKind
            amount != null && name != null && name.count { it.isLetter() } >= 2 -> RowKind.ITEM
            amount != null -> RowKind.UNKNOWN
            else -> RowKind.HEADER
        }
        return ParsedRow(
            raw = raw,
            kind = kind,
            name = if (kind == RowKind.HEADER || kind == RowKind.UNKNOWN) null else name,
            qty = qty,
            unit = unit,
            unitPrice = unitPrice,
            amount = amount,
            body = name,
        )
    }

    /**
     * A long item name wraps onto a second row and the price is printed on that row alone
     * ("น้ำยาซักผ้าสูตรเข้มข้น 1.5 ลิตร" / "45.00"). The amount-only row is attached to the name
     * row above it; without this the purchase lost its price and the bill never reconciled.
     */
    fun joinContinuations(rows: List<ParsedRow>): List<ParsedRow> {
        val out = ArrayList<ParsedRow>(rows.size)
        for (row in rows) {
            val previous = out.lastOrNull()
            if (previous != null && isAmountOnly(row) && canTakeAmount(previous)) {
                out[out.size - 1] = previous.copy(
                    kind = RowKind.ITEM,
                    name = previous.body,
                    amount = row.amount,
                    raw = previous.raw + " " + row.raw,
                )
                continue
            }
            out += row
        }
        return out
    }

    private fun isAmountOnly(row: ParsedRow): Boolean {
        if (row.amount == null) return false
        if (row.kind != RowKind.HEADER && row.kind != RowKind.UNKNOWN) return false
        return (row.body ?: return true).count { it.isLetter() } < 2
    }

    private fun canTakeAmount(row: ParsedRow): Boolean {
        if (row.amount != null) return false
        if (row.kind != RowKind.HEADER && row.kind != RowKind.UNKNOWN) return false
        val body = row.body ?: return false
        return body.count { it.isLetter() } >= 2
    }

    private fun kindFromKeywords(folded: String): RowKind? {
        if (folded.isEmpty()) return null
        return when {
            contains(folded, SAVINGS_WORDS) -> RowKind.SAVINGS
            contains(folded, TOTAL_WORDS) -> RowKind.TOTAL
            contains(folded, SUBTOTAL_WORDS) -> RowKind.SUBTOTAL
            contains(folded, VAT_WORDS) -> RowKind.VAT
            contains(folded, DISCOUNT_WORDS) -> RowKind.DISCOUNT
            contains(folded, PROMO_WORDS) -> RowKind.PROMO
            contains(folded, PAYMENT_WORDS) -> RowKind.PAYMENT
            contains(folded, FEE_WORDS) -> RowKind.FEE
            else -> null
        }
    }

    private fun contains(folded: String, needles: List<String>): Boolean = needles.any { folded.contains(it) }

    private fun money(raw: String): Double? = raw.replace(",", "").toDoubleOrNull()

    /**
     * Unit-price detail rows ("2.000@ 12.00/PCS", "*******") are annotations of the item above
     * them, never a purchase. OCR often glues one onto the next printed row ("2.0008 12.00/PCS
     * (5ชิ้น)*******184.00"), which used to turn the amount of the "Total" line into a 5th item
     * and made the receipt fail to reconcile.
     */
    fun nameLooksLikeDetail(name: String): Boolean {
        val folded = ThaiText.fold(name)
        if (folded.contains("pcs")) return true
        if (name.contains("***")) return true
        if (name.contains('@')) return true
        return false
    }

    /** True when a row name hints at a modifier inside a row the grammar called an item. */
    fun nameSuggestsModifier(name: String): Boolean {
        val folded = ThaiText.fold(name)
        return contains(folded, DISCOUNT_WORDS) || contains(folded, PROMO_WORDS) || contains(folded, SAVINGS_WORDS)
    }
}
