package com.aksonocr.receipt.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AiReceiptParserTest {

    @Test
    fun `parses a fenced json reply with aliases and string numbers`() {
        val raw = """
            ```json
            {
              "shop": "ร้านก๋วยเตี๋ยวป้าแดง",
              "date": "22/04/2569",
              "time": "12:49",
              "items": [
                {"description": "ก๋วยเตี๋ยวน้ำ", "quantity": 2, "unit_price": "60.00", "lineTotal": "1,200.00"},
                {"name": "น้ำเปล่า", "amount": 10}
              ],
              "grandTotal": "1,210.00",
              "taxId": "010-555-666-7777"
            }
            ```
        """.trimIndent()
        val receipt = AiReceiptParser.parse(raw)
        assertNotNull(receipt)
        receipt!!
        assertEquals("ร้านก๋วยเตี๋ยวป้าแดง", receipt.merchant)
        assertEquals("2026-04-22", receipt.date)
        assertEquals("12:49", receipt.time)
        assertEquals(2, receipt.items.size)
        assertEquals(1200.0, receipt.items[0].amount, 0.001)
        assertEquals(2.0, receipt.items[0].qty!!, 0.001)
        assertEquals("0105556667777", receipt.taxId)
        assertEquals(1210.0, receipt.total!!, 0.001)
    }

    @Test
    fun `a reply that is not json returns null`() {
        assertNull(AiReceiptParser.parse("ขอโทษครับ อ่านไม่ชัด"))
    }

    @Test
    fun `prose around the object is ignored`() {
        val raw = "นี่คือผลลัพธ์: {\"merchant\": \"A\", \"total\": 10} ครับ"
        val receipt = AiReceiptParser.parse(raw)
        assertEquals("A", receipt?.merchant)
    }

    @Test
    fun `buddhist years are converted to gregorian`() {
        assertEquals("2026-11-30", AiReceiptParser.normaliseDate("30/11/2569"))
        assertEquals("2026-04-22", AiReceiptParser.normaliseDate("2026-04-22"))
        assertEquals("2026-04-22", AiReceiptParser.normaliseDate("22/04/69"))
        // A shop prints a Gregorian two-digit year, a 7-Eleven receipt prints a Buddhist one.
        assertEquals("2026-12-04", AiReceiptParser.normaliseDate("4/12/26"))
        assertEquals("2026-11-10", AiReceiptParser.normaliseDate("10/11/69"))
        // Thai month names as printed on receipts.
        assertEquals("2026-04-22", AiReceiptParser.normaliseDate("22 เม.ย. 69"))
        assertEquals("2026-11-10", AiReceiptParser.normaliseDate("10 พ.ย. 2569"))
        assertEquals("2026-01-01", AiReceiptParser.normaliseDate("1 มกราคม 2569"))
    }

    @Test
    fun `time is normalised to two digits`() {
        assertEquals("08:05", AiReceiptParser.normaliseTime("8:05"))
        assertEquals("23:59", AiReceiptParser.normaliseTime("23.59"))
        assertNull(AiReceiptParser.normaliseTime("99:99"))
    }

    @Test
    fun `currency symbols and separators are stripped from numbers`() {
        assertEquals(1234.5, AiReceiptParser.parseNumber("฿1,234.50")!!, 0.001)
        assertEquals(-20.0, AiReceiptParser.parseNumber("-20.00")!!, 0.001)
        assertEquals(95.0, AiReceiptParser.parseNumber("95 THB")!!, 0.001)
    }
}
