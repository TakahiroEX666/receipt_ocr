package com.aksonocr.receipt.ai

import com.aksonocr.receipt.model.Receipt
import com.aksonocr.receipt.model.ReceiptItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Turns whatever the model replied into a [Receipt].
 *
 * Models wrap JSON in fences, use aliases ("grandTotal", "description") and sometimes send
 * numbers as strings, so every field is read through an alias list and parsed defensively.
 * A reply that cannot be mapped to an object returns null — the caller then falls back to local
 * OCR instead of importing garbage.
 */
object AiReceiptParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): Receipt? {
        val block = extractJsonBlock(raw) ?: return null
        val element = runCatching { json.parseToJsonElement(block) }.getOrNull() ?: return null
        val obj = element as? JsonObject ?: return null
        return fromObject(obj)
    }

    fun fromObject(obj: JsonObject): Receipt {
        val items = (obj["items"] as? JsonArray)?.mapNotNull { itemOf(it) }.orEmpty()
        return Receipt(
            merchant = obj.stringOf("merchant", "shop", "store", "merchantName", "vendor"),
            date = normaliseDate(obj.stringOf("date", "receiptDate")),
            time = normaliseTime(obj.stringOf("time")),
            currency = obj.stringOf("currency")?.uppercase() ?: Receipt.DEFAULT_CURRENCY,
            items = items,
            subtotal = obj.numberOf("subtotal", "subTotal", "sub_total", "netAmount"),
            vat = obj.numberOf("vat", "tax", "vatAmount"),
            discount = obj.numberOf("discount", "discountAmount"),
            serviceCharge = obj.numberOf("serviceCharge", "service", "service_charge"),
            total = obj.numberOf("total", "grandTotal", "totalAmount", "netTotal", "amount"),
            taxId = obj.stringOf("taxId", "tax_id", "vatId")?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() },
            paymentMethod = obj.stringOf("paymentMethod", "payment", "payment_method"),
            source = Receipt.SOURCE_AI,
            rawText = null,
        )
    }

    /** Finds the JSON object inside a reply: strips code fences and any prose around it. */
    fun extractJsonBlock(raw: String): String? {
        val trimmed = raw.trim()
        val fenced = Regex("\u0060\u0060\u0060(?:json)?\\s*([\\s\\S]*?)\\u0060\u0060\u0060", RegexOption.IGNORE_CASE)
            .find(trimmed)
            ?.groupValues?.getOrNull(1)
            ?.trim()
        val candidate = fenced ?: trimmed
        val start = candidate.indexOf('{')
        val end = candidate.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return candidate.substring(start, end + 1)
    }

    private fun itemOf(element: JsonElement): ReceiptItem? {
        val obj = element as? JsonObject ?: return null
        val name = obj.stringOf("name", "description", "item", "title", "product") ?: return null
        val amount = obj.numberOf("amount", "price", "total", "lineTotal", "amountTotal") ?: return null
        return ReceiptItem(
            name = name,
            qty = obj.numberOf("qty", "quantity", "count"),
            unit = obj.stringOf("unit", "uom", "weightUnit"),
            unitPrice = obj.numberOf("unitPrice", "unit_price", "pricePerUnit"),
            amount = amount,
            sourceLine = obj.stringOf("sourceLine", "source_line", "printedLine", "line"),
        )
    }

    private fun JsonObject.stringOf(vararg keys: String): String? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            if (primitive.isString.not() && primitive.contentOrNull == null) continue
            val value = primitive.contentOrNull?.trim()
            if (!value.isNullOrEmpty() && !value.equals("null", ignoreCase = true)) return value
        }
        return null
    }

    private fun JsonObject.numberOf(vararg keys: String): Double? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            val value = parseNumber(primitive.contentOrNull) ?: continue
            return value
        }
        return null
    }

    /** Accepts "1,234.50", "-12.00", "฿95", "12.50 THB" and plain numbers. */
    fun parseNumber(raw: String?): Double? {
        if (raw == null) return null
        val cleaned = raw.trim().replace(",", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        val match = Regex("-?\\d+(?:\\.\\d+)?").find(cleaned) ?: return null
        return match.value.toDoubleOrNull()
    }

    /** Thai month names as printed on receipts ("เม.ย.", "เมษายน"). Keys are dot-free. */
    private val THAI_MONTHS = mapOf(
        "มค" to 1, "มกราคม" to 1,
        "กพ" to 2, "กุมภาพันธ์" to 2,
        "มีค" to 3, "มีนาคม" to 3,
        "เมย" to 4, "เมษายน" to 4,
        "พค" to 5, "พฤษภาคม" to 5,
        "มิย" to 6, "มิถุนายน" to 6,
        "กค" to 7, "กรกฎาคม" to 7,
        "สค" to 8, "สิงหาคม" to 8,
        "กย" to 9, "กันยายน" to 9,
        "ตค" to 10, "ตุลาคม" to 10,
        "พย" to 11, "พฤศจิกายน" to 11,
        "ธค" to 12, "ธันวาคม" to 12,
    )

    fun normaliseDate(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val thai = Regex("(\\d{1,2})\\s*([\\u0E00-\\u0E7F.]+)\\s*(\\d{2,4})").find(text)
        if (thai != null) {
            val token = thai.groupValues[2].replace(".", "")
            val month = THAI_MONTHS[token]
            if (month != null) {
                val day = thai.groupValues[1].toInt()
                val yearRaw = thai.groupValues[3].toInt()
                val year = when {
                    yearRaw >= 100 -> buddhistToGregorian(yearRaw)
                    yearRaw >= 50 -> yearRaw + 2500 - 543
                    else -> 2000 + yearRaw
                }
                if (day in 1..31) return "%04d-%02d-%02d".format(year, month, day)
            }
        }
        val iso = Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(text)
        if (iso != null) {
            val year = iso.groupValues[1].toInt()
            return "%04d-%02d-%02d".format(buddhistToGregorian(year), iso.groupValues[2].toInt(), iso.groupValues[3].toInt())
        }
        val slash = Regex("(\\d{1,2})[./](\\d{1,2})[./](\\d{2,4})").find(text)
        if (slash != null) {
            val day = slash.groupValues[1].toInt()
            val month = slash.groupValues[2].toInt()
            val yearRaw = slash.groupValues[3].toInt()
            // 7-Eleven prints "10/11/69" (Buddhist) while a shop prints "4/12/26" (Gregorian):
            // a two-digit year at or above 50 is a Buddhist year, below 50 is 20xx.
            val year = when {
                yearRaw >= 100 -> buddhistToGregorian(yearRaw)
                yearRaw >= 50 -> yearRaw + 2500 - 543
                else -> 2000 + yearRaw
            }
            if (day in 1..31 && month in 1..12) {
                return "%04d-%02d-%02d".format(year, month, day)
            }
        }
        return text
    }

    fun normaliseTime(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("(\\d{1,2})[:.](\\d{2})").find(raw) ?: return raw.trim()
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toInt()
        if (hour !in 0..23 || minute !in 0..59) return null
        return "%02d:%02d".format(hour, minute)
    }

    private fun buddhistToGregorian(year: Int): Int = if (year > 2400) year - 543 else year
}
