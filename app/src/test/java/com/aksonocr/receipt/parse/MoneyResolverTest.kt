package com.aksonocr.receipt.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyResolverTest {

    private fun resolve(vararg lines: String): Resolution =
        MoneyResolver.resolve(lines.map { RowGrammar.parse(it) }, "local")

    @Test
    fun `7-eleven rows reconcile with two discount lines`() {
        val result = resolve(
            "1  น้ำแข็งยูนิค  12.00",
            "2  เจเล่บิวตี้ ลิ้นจี่ชั้นพ  @15.00  30.00",
            "1  โค้ก 1 ลิตร  28.00",
            "ยอดรวม  70.00",
            "1  ส่วนลดโค้ก แฟนต้า สไปรท์  3.00",
            "1  ส่วนลดเจเล่บิวตี้ ต.  8.00",
            "ยอดสุทธิ  4 ชิ้น  59.00",
            "พร้อมเพย์  59.00",
            "บิลนี้ประหยัด 11.00",
        )
        val receipt = result.receipt
        assertEquals(3, receipt.items.size)
        assertEquals(70.0, receipt.subtotal!!, 0.001)
        assertEquals(11.0, receipt.discount!!, 0.001)
        assertEquals(59.0, receipt.total!!, 0.001)
        assertTrue(result.reconciled)
        assertTrue(result.ambiguousLines.isEmpty())
    }

    @Test
    fun `makro rows reconcile across unit over amount lines`() {
        val result = resolve(
            "ชาเนสที   *2    130.00 / 260.00",
            "เนื้อหมูสับ   *3 กก   100.00 / 300.00",
            "บรีส เอ๊กเซล สูตรหอม   *1 150.00 / 150.00",
            "TOTAL      710.00",
        )
        val receipt = result.receipt
        assertEquals(3, receipt.items.size)
        assertEquals(710.0, receipt.total!!, 0.001)
        assertEquals("กก", receipt.items[1].unit)
        assertEquals(130.0, receipt.items[0].unitPrice!!, 0.001)
        assertTrue(result.reconciled)
        assertTrue(result.ambiguousLines.isEmpty())
    }

    @Test
    fun `a glued unit price detail row does not add a fifth item`() {
        // The real BCH receipt: OCR read "2.000@ 12.00/PCS" and the "Total ... 184.00" row as
        // one line, which made 184.00 a 5th item and the total unreachable (368 != 184).
        val result = resolve(
            "เสม่อน234ก.  111.00",
            "โค้ก1.5ลิตร  32.00",
            "โรบัสด้า  17.00",
            "บิ๊กไอซ์ 1.4 กก  24.00",
            "2.0008 12.00/PCS  (5ชิ้น)*******184.00",
            "Total  184.00",
            "QR Payment  184.00",
        )
        assertEquals(4, result.receipt.items.size)
        assertEquals(184.0, result.receipt.total!!, 0.001)
        assertTrue(result.reconciled)
        assertTrue(result.notes.any { it.contains("detail row ignored") })
    }

    @Test
    fun `a wrapped item name reconciles with the total`() {
        val result = resolve(
            "น้ำยาซักผ้าสูตรเข้มข้น 1.5 ลิตร",
            "45.00",
            "น้ำยาล้างจาน 500 มล.",
            "35.00",
            "Total  80.00",
        )
        assertEquals(2, result.receipt.items.size)
        assertEquals("น้ำยาซักผ้าสูตรเข้มข้น 1.5 ลิตร", result.receipt.items[0].name)
        assertEquals(80.0, result.receipt.total!!, 0.001)
        assertTrue(result.reconciled)
        assertTrue(result.ambiguousLines.isEmpty())
    }

    @Test
    fun `a return line reduces the total instead of becoming an item`() {
        val result = resolve(
            "ข้าวผัด  100.00",
            "คืนสินค้า -20.00",
            "TOTAL  80.00",
        )
        assertEquals(1, result.receipt.items.size)
        assertEquals(20.0, result.receipt.discount!!, 0.001)
        assertEquals(80.0, result.receipt.total!!, 0.001)
        assertTrue(result.reconciled)
        assertTrue(result.notes.any { it.contains("return line") })
    }

    @Test
    fun `an unreconciled bill reports how far off it is`() {
        val result = resolve("ข้าวผัด  50.00", "TOTAL  55.00")
        assertFalse(result.reconciled)
        assertTrue(result.notes.any { it.contains("off by 5.00") })
    }

    @Test
    fun `a priced promo row is flagged instead of guessed`() {
        val result = resolve(
            "ข้าวผัด  50.00",
            "ซื้อ 1 แถม 1  50.00",
            "TOTAL  100.00",
        )
        assertEquals(1, result.ambiguousLines.size)
        assertTrue(result.ambiguousLines.single().contains("แถม"))
        assertTrue(result.notes.isNotEmpty())
    }

    @Test
    fun `a bill that does not add up is not reconciled`() {
        val result = resolve(
            "ข้าวผัด  50.00",
            "TOTAL  999.00",
        )
        assertFalse(result.reconciled)
        assertEquals(1, result.receipt.items.size)
    }

    @Test
    fun `without a total row the items become the total`() {
        val result = resolve("ข้าวผัด  50.00", "น้ำเปล่า  10.00")
        assertEquals(60.0, result.receipt.total!!, 0.001)
        assertTrue(result.reconciled)
    }
}
