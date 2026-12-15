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
    fun `a 7-eleven receipt with a quantity column and discounts parses`() {
        val lines = listOf(
            line("CP ALL,7-Eleven เพชรเกษม 110 แยก (04498)", 10, 10, 380, 30),
            line("TAX#0107542000011 (VAT Included)", 10, 40, 300, 60),
            line("Vat Code 04390 P08#E03026000203987", 10, 70, 300, 90),
            line("ใบเสร็จรับเงิน/ใบกำกับภาษีอย่างย่อ", 10, 100, 300, 120),
            line("1  น้ำแข็งยูนิค", 10, 140, 200, 160),
            line("12.00", 320, 140, 380, 160),
            line("2  เจเล่บิวตี้ ลิ้นจี่ชั้นพ  @15.00", 10, 180, 300, 200),
            line("30.00", 320, 180, 380, 200),
            line("1  โค้ก 1 ลิตร", 10, 220, 200, 240),
            line("28.00", 320, 220, 380, 240),
            line("ยอดรวม", 10, 260, 100, 280),
            line("70.00", 320, 260, 380, 280),
            line("1  ส่วนลดโค้ก แฟนต้า สไปรท์", 10, 300, 280, 320),
            line("3.00", 320, 300, 380, 320),
            line("1  ส่วนลดเจเล่บิวตี้ ต.", 10, 340, 240, 360),
            line("8.00", 320, 340, 380, 360),
            line("ยอดสุทธิ  4 ชิ้น", 10, 380, 220, 400),
            line("59.00", 320, 380, 380, 400),
            line("พร้อมเพย์", 10, 420, 140, 440),
            line("59.00", 320, 420, 380, 440),
            line("TID#2026111000000005467653604", 10, 460, 380, 480),
            line("R#0001942898P2 :7835740  10/11/69 21:05", 10, 500, 380, 520),
            line("บิลนี้ประหยัด 11.00", 10, 540, 300, 560),
        )
        val receipt = ReceiptRows.parse(lines)

        assertEquals("CP ALL,7-Eleven เพชรเกษม 110 แยก (04498)", receipt.merchant)
        assertEquals("2026-11-10", receipt.date)
        assertEquals("21:05", receipt.time)
        assertEquals("0107542000011", receipt.taxId)
        assertEquals(3, receipt.items.size)
        assertEquals("น้ำแข็งยูนิค", receipt.items[0].name)
        assertEquals(1.0, receipt.items[0].qty!!, 0.001)
        assertEquals(12.0, receipt.items[0].amount, 0.001)
        assertEquals("เจเล่บิวตี้ ลิ้นจี่ชั้นพ", receipt.items[1].name)
        assertEquals(2.0, receipt.items[1].qty!!, 0.001)
        assertEquals(15.0, receipt.items[1].unitPrice!!, 0.001)
        assertEquals(30.0, receipt.items[1].amount, 0.001)
        assertEquals("โค้ก 1 ลิตร", receipt.items[2].name)
        assertEquals(28.0, receipt.items[2].amount, 0.001)
        assertEquals(70.0, receipt.subtotal!!, 0.001)
        assertEquals(11.0, receipt.discount!!, 0.001)
        assertEquals(59.0, receipt.total!!, 0.001)
    }

    @Test
    fun `savings and payment channels never become items`() {
        val lines = listOf(
            line("ร้านทดสอบ", 10, 10, 200, 30),
            line("ข้าวผัด", 10, 100, 100, 120),
            line("50.00", 300, 100, 360, 120),
            line("บิลนี้ประหยัด 11.00", 10, 140, 200, 160),
            line("พร้อมเพย์", 10, 180, 100, 200),
            line("50.00", 300, 180, 360, 200),
        )
        val receipt = ReceiptRows.parse(lines)
        assertEquals(1, receipt.items.size)
        assertEquals("ข้าวผัด", receipt.items.single().name)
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
