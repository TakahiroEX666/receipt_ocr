package com.aksonocr.receipt.local

import com.aksonocr.receipt.core.domain.LineBox
import com.aksonocr.receipt.core.domain.RecognizedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptRowsTest {

    private fun line(text: String, left: Int, top: Int, right: Int, bottom: Int): RecognizedLine =
        RecognizedLine(text = text, confidence = 0.95f, box = LineBox(left, top, right, bottom))

    @Test
    fun `two lines on the same band become one row`() {
        val lines = listOf(
            line("ก๋วยเตี๋ยวน้ำ", 10, 100, 160, 120),
            line("60.00", 300, 102, 360, 122),
            line("น้ำเปล่า", 10, 140, 100, 160),
        )
        val rows = ReceiptRows.rows(lines)
        assertEquals(2, rows.size)
        assertEquals("ก๋วยเตี๋ยวน้ำ  60.00", rows[0].text)
    }

    @Test
    fun `trailing amount reads the money at the end of a row`() {
        assertEquals(120.0, ReceiptRows.trailingAmount("ก๋วยเตี๋ยวน้ำ  120.00")!!, 0.001)
        assertEquals(1200.0, ReceiptRows.trailingAmount("ค่าอาหาร 1,200.00")!!, 0.001)
        assertEquals(null, ReceiptRows.trailingAmount("รวมทั้งสิ้น"))
    }

    @Test
    fun `a typical receipt becomes merchant totals and items`() {
        val lines = listOf(
            line("ร้านก๋วยเตี๋ยวป้าแดง", 10, 10, 300, 30),
            line("22/04/2569 12:49", 10, 40, 200, 60),
            line("ก๋วยเตี๋ยวน้ำ", 10, 100, 200, 120),
            line("120.00", 300, 100, 360, 120),
            line("ชาเขียว 2 x 45.00", 10, 140, 220, 160),
            line("90.00", 300, 140, 360, 160),
            line("รวมเงิน", 10, 200, 100, 220),
            line("210.00", 300, 200, 360, 220),
            line("VAT 7%", 10, 240, 100, 260),
            line("14.70", 300, 240, 360, 260),
            line("รวมทั้งสิ้น", 10, 280, 140, 300),
            line("224.70", 300, 280, 360, 300),
        )
        val receipt = ReceiptRows.parse(lines)
        assertEquals("ร้านก๋วยเตี๋ยวป้าแดง", receipt.merchant)
        assertEquals("2026-04-22", receipt.date)
        assertEquals("12:49", receipt.time)
        assertEquals(210.0, receipt.subtotal!!, 0.001)
        assertEquals(14.7, receipt.vat!!, 0.001)
        assertEquals(224.7, receipt.total!!, 0.001)
        assertEquals(2, receipt.items.size)
        assertEquals("ก๋วยเตี๋ยวน้ำ", receipt.items[0].name)
        assertEquals(120.0, receipt.items[0].amount, 0.001)
        assertEquals("ชาเขียว", receipt.items[1].name)
        assertEquals(2.0, receipt.items[1].qty!!, 0.001)
        assertEquals(45.0, receipt.items[1].unitPrice!!, 0.001)
        assertEquals("local", receipt.source)
        assertNotNull(receipt.rawText)
        assertTrue(receipt.rawText!!.contains("รวมทั้งสิ้น"))
    }

    @Test
    fun `payment rows are not items`() {
        val lines = listOf(
            line("ร้านทดสอบ", 10, 10, 200, 30),
            line("ข้าวผัด", 10, 100, 100, 120),
            line("50.00", 300, 100, 360, 120),
            line("เงินสด", 10, 140, 100, 160),
            line("100.00", 300, 140, 360, 160),
            line("เงินทอน", 10, 180, 100, 200),
            line("50.00", 300, 180, 360, 200),
        )
        val receipt = ReceiptRows.parse(lines)
        assertEquals(1, receipt.items.size)
        assertEquals("ข้าวผัด", receipt.items.single().name)
    }
}
