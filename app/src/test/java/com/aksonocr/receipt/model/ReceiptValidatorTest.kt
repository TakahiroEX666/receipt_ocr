package com.aksonocr.receipt.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptValidatorTest {

    private fun receipt(
        items: List<ReceiptItem> = listOf(
            ReceiptItem("ข้าวผัด", qty = 1.0, unitPrice = 120.0, amount = 120.0),
            ReceiptItem("ชาเขียว", qty = 2.0, unitPrice = 45.0, amount = 90.0),
        ),
        subtotal: Double? = 210.0,
        vat: Double? = null,
        discount: Double? = null,
        serviceCharge: Double? = null,
        total: Double? = 210.0,
        merchant: String? = "ร้านทดสอบ",
    ): Receipt = Receipt(
        merchant = merchant,
        items = items,
        subtotal = subtotal,
        vat = vat,
        discount = discount,
        serviceCharge = serviceCharge,
        total = total,
    )

    @Test
    fun `a consistent receipt is safe to import`() {
        val result = ReceiptValidator.validate(receipt(vat = 14.7, total = 224.7))
        assertTrue("issues=${result.issues}", result.issues.isEmpty())
        assertTrue(result.safeToAutoImport)
    }

    @Test
    fun `vat included in the printed subtotal is accepted`() {
        val result = ReceiptValidator.validate(receipt(vat = 13.74, total = 210.0))
        assertTrue("issues=${result.issues}", result.issues.isEmpty())
    }

    @Test
    fun `a total that does not add up is flagged`() {
        val result = ReceiptValidator.validate(receipt(total = 999.0))
        assertTrue(result.issues.contains(ReceiptIssue.TOTALS_MISMATCH))
        assertFalse(result.safeToAutoImport)
    }

    @Test
    fun `items that do not sum to the subtotal are flagged`() {
        val result = ReceiptValidator.validate(receipt(subtotal = 500.0, total = 500.0))
        assertTrue(result.issues.contains(ReceiptIssue.ITEMS_SUM_MISMATCH))
    }

    @Test
    fun `qty times unit price must equal the line amount`() {
        val items = listOf(ReceiptItem("ชาเขียว", qty = 2.0, unitPrice = 45.0, amount = 100.0))
        val result = ReceiptValidator.validate(receipt(items = items, subtotal = 100.0, total = 100.0))
        assertTrue(result.issues.contains(ReceiptIssue.ITEM_AMOUNT_MISMATCH))
    }

    @Test
    fun `a receipt without a merchant is not auto imported`() {
        val result = ReceiptValidator.validate(receipt(merchant = "  "))
        assertTrue(result.issues.contains(ReceiptIssue.NO_MERCHANT))
        assertFalse(result.safeToAutoImport)
    }

    @Test
    fun `a receipt without items is not auto imported`() {
        val result = ReceiptValidator.validate(receipt(items = emptyList()))
        assertTrue(result.issues.contains(ReceiptIssue.NO_ITEMS))
    }

    @Test
    fun `a missing or zero total is not auto imported`() {
        assertTrue(ReceiptValidator.validate(receipt(total = null)).issues.contains(ReceiptIssue.TOTAL_MISSING))
        assertTrue(ReceiptValidator.validate(receipt(total = 0.0)).issues.contains(ReceiptIssue.TOTAL_MISSING))
    }

    @Test
    fun `ambiguous printed rows block auto import`() {
        val receipt = receipt().copy(ambiguousLines = listOf("ซื้อ 1 แถม 1 50.00"))
        val result = ReceiptValidator.validate(receipt)
        assertTrue(result.issues.contains(ReceiptIssue.AMBIGUOUS_ROWS))
        assertFalse(result.safeToAutoImport)
    }

    @Test
    fun `ai items that are not on a printed line block auto import`() {
        val report = VerificationReport(
            verifiedItems = listOf("ข้าวผัด"),
            unverified = listOf("ชาเขียว"),
            available = true,
        )
        val result = ReceiptValidator.validate(receipt(), report)
        assertTrue(result.issues.contains(ReceiptIssue.UNVERIFIED_ITEMS))
        assertFalse(result.safeToAutoImport)
    }

    @Test
    fun `one baht of rounding is tolerated`() {
        val result = ReceiptValidator.validate(receipt(total = 210.6))
        assertEquals(emptyList<ReceiptIssue>(), result.issues)
    }
}
