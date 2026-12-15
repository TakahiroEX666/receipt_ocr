package com.aksonocr.receipt.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperGateTest {

    /** Dark table + bright paper + dark text bars + noise: a sharp, evenly lit receipt. */
    private fun cleanPaper(
        width: Int = 400,
        height: Int = 300,
        left: Int = 60,
        top: Int = 30,
        right: Int = 340,
        bottom: Int = 270,
    ): GrayImage {
        val pixels = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val inside = x in left until right && y in top until bottom
                val textBar = inside && (y - top) % 20 < 4
                val base = if (!inside) 40 else if (textBar) 60 else 190
                val noise = ((x * 7 + y * 13) % 9) - 4
                pixels[y * width + x] = (base + noise).toByte()
            }
        }
        return GrayImage(width, height, pixels)
    }

    @Test
    fun `a sharp straight paper passes`() {
        val result = PaperGate.evaluate(cleanPaper())
        assertTrue("issues=${result.issues}", result.passed)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun `an empty dark frame reports no paper`() {
        val dark = GrayImage(200, 200, ByteArray(200 * 200) { 30 })
        val result = PaperGate.evaluate(dark)
        assertFalse(result.passed)
        assertTrue(result.issues.contains(PaperIssue.NO_PAPER))
    }

    @Test
    fun `a paper touching the frame edge is cut off`() {
        val result = PaperGate.evaluate(cleanPaper(left = 0, top = 0, right = 340, bottom = 270))
        assertTrue("issues=${result.issues}", result.issues.contains(PaperIssue.EDGE_CUT_OFF))
    }

    @Test
    fun `flat paper is flagged as blurry`() {
        val pixels = ByteArray(400 * 300)
        for (y in 0 until 300) for (x in 0 until 400) {
            val inside = x in 60 until 340 && y in 30 until 270
            pixels[y * 400 + x] = (if (inside) 190 else 40).toByte()
        }
        val result = PaperGate.evaluate(GrayImage(400, 300, pixels))
        assertTrue("issues=${result.issues}", result.issues.contains(PaperIssue.BLURRY))
    }

    @Test
    fun `a slanted paper is flagged as skewed`() {
        val polygon = listOf(Pt(60f, 60f), Pt(300f, 10f), Pt(340f, 250f), Pt(80f, 290f))
        val pixels = ByteArray(400 * 300)
        for (y in 0 until 300) {
            for (x in 0 until 400) {
                val inside = insidePolygon(x.toFloat(), y.toFloat(), polygon)
                val textBar = inside && y % 20 < 4
                pixels[y * 400 + x] = (if (!inside) 40 else if (textBar) 60 else 190).toByte()
            }
        }
        val result = PaperGate.evaluate(GrayImage(400, 300, pixels))
        assertTrue("issues=${result.issues}", result.issues.contains(PaperIssue.SKEWED))
    }

    @Test
    fun `a blown out highlight is flagged as glare`() {
        val image = cleanPaper()
        for (y in 40 until 200) for (x in 100 until 300) image.pixels[y * 400 + x] = 255.toByte()
        val result = PaperGate.evaluate(image)
        assertTrue("issues=${result.issues}", result.issues.contains(PaperIssue.GLARE))
    }

    @Test
    fun `a dark blob on the paper is flagged as shadow`() {
        val image = cleanPaper()
        for (y in 40 until 260) for (x in 70 until 330) {
            if (image.at(x, y) > 100) image.pixels[y * 400 + x] = 20
        }
        val result = PaperGate.evaluate(image)
        assertTrue("issues=${result.issues}", result.issues.contains(PaperIssue.SHADOW))
    }

    @Test
    fun `a bright background blob at the frame edge is not the paper`() {
        // The bug from the real photos: a bright wall/bottle touching the border has a larger area
        // than the receipt, so "largest component" ended on the border and reported EDGE_CUT_OFF.
        val pixels = ByteArray(400 * 300) { 40 }
        for (y in 0..60) for (x in 0 until 400) pixels[y * 400 + x] = 210.toByte()
        for (y in 140 until 260) for (x in 100 until 300) {
            pixels[y * 400 + x] = (if ((y - 140) % 20 < 4) 60 else 190).toByte()
        }
        val result = PaperGate.evaluate(GrayImage(400, 300, pixels))
        assertTrue("issues=${result.issues}", result.passed)
        assertEquals(100f, result.quad!!.topLeft.x, 1f)
    }

    @Test
    fun `a narrow receipt that fills a fifth of the frame still passes`() {
        val pixels = ByteArray(400 * 300) { 40 }
        for (y in 30 until 290) for (x in 150 until 240) {
            pixels[y * 400 + x] = (if ((y - 30) % 20 < 4) 60 else 200).toByte()
        }
        val result = PaperGate.evaluate(GrayImage(400, 300, pixels))
        assertTrue("issues=${result.issues}", result.passed)
        assertTrue("ratio=${result.metrics.paperRatio}", result.metrics.paperRatio in 0.15f..0.25f)
    }

    @Test
    fun `a coloured background is ignored when saturation is available`() {
        // A bright wall with the same luma as the paper: only chroma tells them apart.
        val luma = ByteArray(400 * 300) { 215.toByte() }
        val chroma = ByteArray(400 * 300) { 90.toByte() }
        for (y in 60 until 240) for (x in 120 until 280) {
            luma[y * 400 + x] = (if ((y - 60) % 20 < 4) 70 else 205).toByte()
            chroma[y * 400 + x] = 8
        }
        val gray = GrayImage(400, 300, luma)
        val saturation = GrayImage(400, 300, chroma)
        val without = PaperGate.evaluate(gray)
        val with = PaperGate.evaluate(gray, saturation)
        assertFalse(without.passed)
        assertTrue("issues=${with.issues}", with.passed)
        assertEquals(120f, with.quad!!.topLeft.x, 2f)
    }

    @Test
    fun `a grey wall next to the paper does not hide the receipt`() {
        // The real /receipt photo: light grey wall (180) behind a white receipt (210) with a hand.
        // Otsu merges wall + paper into one blob that touches the frame; only a brighter cut
        // separates them.
        val luma = ByteArray(400 * 300) { 180.toByte() }
        val chroma = ByteArray(400 * 300) { 15.toByte() }
        for (y in 150 until 300) for (x in 0 until 110) {
            luma[y * 400 + x] = 150.toByte()
            chroma[y * 400 + x] = 120.toByte()
        }
        for (y in 50 until 260) for (x in 120 until 280) {
            luma[y * 400 + x] = (if ((y - 50) % 20 < 4) 60 else 210).toByte()
            chroma[y * 400 + x] = 10
        }
        val result = PaperGate.evaluate(GrayImage(400, 300, luma), GrayImage(400, 300, chroma))
        assertTrue("issues=${result.issues}", result.passed)
        val quad = result.quad!!
        assertEquals(120f, quad.topLeft.x, 2f)
        assertTrue("top=${quad.topLeft.y}", quad.topLeft.y in 50f..60f)
    }

    @Test
    fun `otsu splits a two tone image between the tones`() {
        val histogram = IntArray(256)
        histogram[40] = 1000
        histogram[190] = 1000
        val threshold = PaperGate.otsu(histogram, 2000)
        assertTrue("threshold=$threshold", threshold in 40 until 190)
    }

    private fun insidePolygon(x: Float, y: Float, polygon: List<Pt>): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) {
                inside = !inside
            }
            j = i
        }
        return inside
    }
}
