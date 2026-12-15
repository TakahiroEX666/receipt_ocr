package com.aksonocr.receipt.capture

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
