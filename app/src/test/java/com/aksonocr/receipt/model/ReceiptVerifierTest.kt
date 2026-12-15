package com.aksonocr.receipt.model

import com.aksonocr.receipt.core.domain.LineBox
import com.aksonocr.receipt.core.domain.RecognizedLine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptVerifierTest {

    private fun line(text: String) = RecognizedLine(
        text = text,
        confidence = 0.95f,
        box = LineBox(0, 0, 100, 20),
    )

    @Test
    fun `an item found on its printed line is verified`() {
        val receipt = Receipt(
            merchant = "Makro",
            items = listOf(
                ReceiptItem(
                    name = "บรีส เอ๊กเซล สูตรหอม",
                    qty = 1.0,
                    unitPrice = 150.0,
                    amount = 150.0,
                    sourceLine = "บรีส เอ๊กเซล สูตรหอม   *1 150.00 / 150.00",
                ),
            ),
            total = 150.0,
        )
        val report = ReceiptVerifier.verify(
            receipt,
            listOf(line("บรีส เอ๊กเซล สูตรหอม   *1 150.00 / 150.00"), line("TOTAL      150.00")),
        )
        assertTrue(report.available)
        assertEquals(listOf("บรีส เอ๊กเซล สูตรหอม"), report.verifiedItems)
        assertTrue(report.unverified.isEmpty())
        assertEquals(1f, report.ratio, 0.001f)
    }

    @Test
    fun `an item whose amount is not on any line is unverified`() {
        val receipt = Receipt(
            merchant = "7-Eleven",
            items = listOf(
                ReceiptItem(name = "โค้ก 1 ลิตร", amount = 28.0),
                ReceiptItem(name = "น้ำแข็งยูนิค", qty = 1.0, amount = 12.0),
            ),
            total = 40.0,
        )
        val report = ReceiptVerifier.verify(receipt, listOf(line("1  น้ำแข็งยูนิค  12.00")))
        assertEquals(listOf("น้ำแข็งยูนิค"), report.verifiedItems)
        assertEquals(listOf("โค้ก 1 ลิตร"), report.unverified)
    }

    @Test
    fun `a multi line source line still verifies the item`() {
        // The AI answer that was rejected: name, amount and unit price on three printed rows.
        val receipt = Receipt(
            merchant = "7-Eleven",
            items = listOf(
                ReceiptItem(
                    name = "บิ๊กไอซ์ 1.4 กก",
                    qty = 2.0,
                    unitPrice = 12.0,
                    amount = 24.0,
                    sourceLine = "บิ๊กไอซ์ 1.4 กก\n24.00\n2.000@ 12.00/PCS",
                ),
            ),
            total = 24.0,
        )
        val report = ReceiptVerifier.verify(receipt, listOf(line("บิ๊กไอซ์ 1.4 กก  24.00")))
        assertTrue(report.available)
        assertEquals(listOf("บิ๊กไอซ์ 1.4 กก"), report.verifiedItems)
        assertTrue(report.unverified.isEmpty())
    }

    @Test
    fun `without printed lines verification is unavailable`() {
        val report = ReceiptVerifier.verify(Receipt(items = listOf(ReceiptItem("x", amount = 1.0))), emptyList())
        assertFalse(report.available)
        assertEquals(0, report.unverified.size)
    }
}
