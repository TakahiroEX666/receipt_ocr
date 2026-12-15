package com.aksonocr.receipt.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {

    @Test
    fun `rect to quad maps the rectangle onto the quad corners`() {
        val quad = Quad(Pt(10f, 20f), Pt(110f, 24f), Pt(108f, 220f), Pt(8f, 216f))
        val matrix = Homography.rectToQuad(quad, 100, 200)
        assertNotNull(matrix)
        val topLeft = Homography.apply(matrix!!, 0f, 0f)
        val bottomRight = Homography.apply(matrix, 100f, 200f)
        assertEquals(10f, topLeft.x, 0.01f)
        assertEquals(20f, topLeft.y, 0.01f)
        assertEquals(108f, bottomRight.x, 0.01f)
        assertEquals(220f, bottomRight.y, 0.01f)
    }

    @Test
    fun `degenerate quad returns no homography`() {
        val collapsed = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 0f), Pt(0f, 0f))
        assertNull(Homography.solve(collapsed, collapsed))
    }

    @Test
    fun `axis aligned quad has zero skew`() {
        val quad = Quad(Pt(10f, 10f), Pt(90f, 10f), Pt(90f, 190f), Pt(10f, 190f))
        assertEquals(0f, quad.maxSkewDegrees(), 0.001f)
    }

    @Test
    fun `a slanted top edge is reported as skew`() {
        val quad = Quad(Pt(0f, 0f), Pt(100f, 20f), Pt(100f, 220f), Pt(0f, 200f))
        val skew = quad.maxSkewDegrees()
        assertTrue("expected skew near 11 deg, was $skew", skew > 10f && skew < 13f)
    }

    @Test
    fun `scaled keeps shape and multiplies coordinates`() {
        val quad = Quad(Pt(1f, 2f), Pt(3f, 2f), Pt(3f, 4f), Pt(1f, 4f)).scaled(2f, 3f)
        assertEquals(2f, quad.topLeft.x, 0.001f)
        assertEquals(6f, quad.topLeft.y, 0.001f)
        assertEquals(6f, quad.bottomRight.x, 0.001f)
        assertEquals(12f, quad.bottomRight.y, 0.001f)
    }

    @Test
    fun `crop of an upright white square reads white in the middle`() {
        val image = GrayImage(100, 100, ByteArray(100 * 100) { 20 })
        for (y in 20 until 80) for (x in 20 until 80) image.pixels[y * 100 + x] = 230.toByte()
        val quad = Quad(Pt(20f, 20f), Pt(80f, 20f), Pt(80f, 80f), Pt(20f, 80f))
        val cropped = PerspectiveWarp.cropGray(image, quad, 60, 60)
        assertEquals(230, cropped.at(30, 30))
        assertEquals(230, cropped.at(1, 1))
    }

    @Test
    fun `crop size caps the long side`() {
        val quad = Quad(Pt(0f, 0f), Pt(3000f, 0f), Pt(3000f, 2000f), Pt(0f, 2000f))
        val (width, height) = PerspectiveWarp.outputSize(quad, 1600)
        assertEquals(1600, width)
        assertEquals(1066, height)
    }
}
