package com.aksonocr.receipt.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RowGrammarTest {

    @Test
    fun `7-eleven row with a quantity column`() {
        val row = RowGrammar.parse("1  น้ำแข็งยูนิค  12.00")
        assertEquals(RowKind.ITEM, row.kind)
        assertEquals("น้ำแข็งยูนิค", row.name)
        assertEquals(1.0, row.qty!!, 0.001)
        assertEquals(12.0, row.amount!!, 0.001)
    }

    @Test
    fun `7-eleven row with an at unit price`() {
        val row = RowGrammar.parse("2  เจเล่บิวตี้ ลิ้นจี่ชั้นพ  @15.00  30.00")
        assertEquals(RowKind.ITEM, row.kind)
        assertEquals("เจเล่บิวตี้ ลิ้นจี่ชั้นพ", row.name)
        assertEquals(2.0, row.qty!!, 0.001)
        assertEquals(15.0, row.unitPrice!!, 0.001)
        assertEquals(30.0, row.amount!!, 0.001)
    }

    @Test
    fun `discount row with a quantity column is a discount not an item`() {
        val row = RowGrammar.parse("1  ส่วนลดโค้ก แฟนต้า สไปรท์  3.00")
        assertEquals(RowKind.DISCOUNT, row.kind)
        assertEquals(3.0, row.amount!!, 0.001)
        assertTrue(RowGrammar.nameSuggestsModifier("ส่วนลดพิเศษ"))
    }

    @Test
    fun `subtotal total payment and savings rows`() {
        assertEquals(RowKind.SUBTOTAL, RowGrammar.parse("ยอดรวม  70.00").kind)
        val total = RowGrammar.parse("ยอดสุทธิ  4 ชิ้น  59.00")
        assertEquals(RowKind.TOTAL, total.kind)
        assertEquals(59.0, total.amount!!, 0.001)
        assertEquals(RowKind.PAYMENT, RowGrammar.parse("พร้อมเพย์  59.00").kind)
        assertEquals(RowKind.SAVINGS, RowGrammar.parse("บิลนี้ประหยัด 11.00").kind)
        assertEquals(RowKind.PAYMENT, RowGrammar.parse("** PayAtAll by Counter Service **").kind)
    }

    @Test
    fun `ids and headers carry no amount`() {
        val tid = RowGrammar.parse("TID#2026111000000005467653604")
        assertNull(tid.amount)
        assertEquals(RowKind.HEADER, tid.kind)
        val reference = RowGrammar.parse("R#0001942898P2 :7835740  10/11/69 21:05")
        assertNull(reference.amount)
        assertEquals(RowKind.HEADER, reference.kind)
        val branch = RowGrammar.parse("CP ALL,7-Eleven เพชรเกษม 110 แยก (04498)")
        assertEquals(RowKind.HEADER, branch.kind)
    }

    @Test
    fun `makro row splits unit price and line amount`() {
        val row = RowGrammar.parse("ชาเนสที   *2    130.00 / 260.00")
        assertEquals(RowKind.ITEM, row.kind)
        assertEquals("ชาเนสที", row.name)
        assertEquals(2.0, row.qty!!, 0.001)
        assertEquals(130.0, row.unitPrice!!, 0.001)
        assertEquals(260.0, row.amount!!, 0.001)
    }

    @Test
    fun `makro weighted row keeps the unit`() {
        val row = RowGrammar.parse("เนื้อหมูสับ   *3 กก   100.00 / 300.00")
        assertEquals(RowKind.ITEM, row.kind)
        assertEquals("เนื้อหมูสับ", row.name)
        assertEquals(3.0, row.qty!!, 0.001)
        assertEquals("กก", row.unit)
        assertEquals(100.0, row.unitPrice!!, 0.001)
        assertEquals(300.0, row.amount!!, 0.001)
    }

    @Test
    fun `shop rows use an integer amount with a currency sign`() {
        val item = RowGrammar.parse("ข้าว (ข้าวไก่ทอดซอสหัวหอม) ฿49")
        assertEquals(RowKind.ITEM, item.kind)
        assertEquals(49.0, item.amount!!, 0.001)
        val total = RowGrammar.parse("รวมทั้งหมด ฿108")
        assertEquals(RowKind.TOTAL, total.kind)
        assertEquals(108.0, total.amount!!, 0.001)
        val payment = RowGrammar.parse("สแกนQR ฿108")
        assertEquals(RowKind.PAYMENT, payment.kind)
    }

    @Test
    fun `a repeated quantity line is not an item`() {
        val row = RowGrammar.parse("1 x ฿49")
        assertEquals(49.0, row.amount!!, 0.001)
        assertTrue("kind=${row.kind}", row.kind == RowKind.UNKNOWN)
        assertNull(row.name)
    }

    @Test
    fun `a wrapped item name joins the price row below it`() {
        val rows = listOf(
            RowGrammar.parse("น้ำยาซักผ้าสูตรเข้มข้น 1.5 ลิตร"),
            RowGrammar.parse("45.00"),
        )
        val joined = RowGrammar.joinContinuations(rows)
        assertEquals(1, joined.size)
        assertEquals(RowKind.ITEM, joined.single().kind)
        assertEquals("น้ำยาซักผ้าสูตรเข้มข้น 1.5 ลิตร", joined.single().name)
        assertEquals(45.0, joined.single().amount!!, 0.001)
    }

    @Test
    fun `a return line keeps its negative amount`() {
        val row = RowGrammar.parse("คืนสินค้า -12.00")
        assertEquals(RowKind.ITEM, row.kind)
        assertEquals(-12.0, row.amount!!, 0.001)
        assertEquals("คืนสินค้า", row.name)
    }

    @Test
    fun `a unit price detail row is not an item`() {
        assertTrue(RowGrammar.nameLooksLikeDetail("2.000@ 12.00/PCS"))
        assertTrue(RowGrammar.nameLooksLikeDetail("2.0008 12.00/PCS (5ชิ้น)"))
        assertTrue(RowGrammar.nameLooksLikeDetail("ข้าว *******"))
        assertTrue(!RowGrammar.nameLooksLikeDetail("โค้ก 1.5 ลิตร"))
    }

    @Test
    fun `an inline quantity form is read as qty times unit`() {
        val row = RowGrammar.parse("ชาเขียว 2 x 45.00  90.00")
        assertEquals(RowKind.ITEM, row.kind)
        assertEquals("ชาเขียว", row.name)
        assertEquals(2.0, row.qty!!, 0.001)
        assertEquals(45.0, row.unitPrice!!, 0.001)
        assertEquals(90.0, row.amount!!, 0.001)
    }
}
