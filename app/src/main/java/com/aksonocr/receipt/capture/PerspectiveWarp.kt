package com.aksonocr.receipt.capture

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Perspective correction: turns the paper quad into an upright rectangle.
 *
 * Pure maths over pixel buffers so the geometry can be unit-tested on the JVM; the Android
 * wrapper ([Bitmaps]) only converts Bitmap <-> IntArray.
 */
object PerspectiveWarp {

    /** Size of the upright crop for [quad], with the longer side capped at [maxSide]. */
    fun outputSize(quad: Quad, maxSide: Int): Pair<Int, Int> {
        val rawWidth = quad.averageWidth()
        val rawHeight = quad.averageHeight()
        val longSide = max(rawWidth, rawHeight)
        if (longSide <= 0f) return Pair(1, 1)
        val scale = if (longSide > maxSide) maxSide.toFloat() / longSide else 1f
        return Pair(
            max(1, (rawWidth * scale).roundToInt()),
            max(1, (rawHeight * scale).roundToInt()),
        )
    }

    fun cropGray(image: GrayImage, quad: Quad, outWidth: Int, outHeight: Int): GrayImage {
        val matrix = Homography.rectToQuad(quad, outWidth, outHeight)
            ?: return GrayImage(outWidth, outHeight, ByteArray(outWidth * outHeight))
        val out = ByteArray(outWidth * outHeight)
        for (y in 0 until outHeight) {
            for (x in 0 until outWidth) {
                val source = Homography.apply(matrix, x.toFloat() + 0.5f, y.toFloat() + 0.5f)
                out[y * outWidth + x] = sampleGray(image, source).toByte()
            }
        }
        return GrayImage(outWidth, outHeight, out)
    }

    /** ARGB (IntArray) version used on the captured Bitmap. */
    fun cropArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        quad: Quad,
        outWidth: Int,
        outHeight: Int,
    ): IntArray {
        val out = IntArray(outWidth * outHeight) { 0xFFFFFFFF.toInt() }
        val matrix = Homography.rectToQuad(quad, outWidth, outHeight) ?: return out
        for (y in 0 until outHeight) {
            for (x in 0 until outWidth) {
                val source = Homography.apply(matrix, x.toFloat() + 0.5f, y.toFloat() + 0.5f)
                out[y * outWidth + x] = sampleArgb(pixels, width, height, source)
            }
        }
        return out
    }

    private fun sampleGray(image: GrayImage, at: Pt): Int {
        val fx = (at.x - 0.5f).coerceIn(0f, image.width - 1.001f)
        val fy = (at.y - 0.5f).coerceIn(0f, image.height - 1.001f)
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val x1 = (x0 + 1).coerceAtMost(image.width - 1)
        val y1 = (y0 + 1).coerceAtMost(image.height - 1)
        val ax = fx - x0
        val ay = fy - y0
        val top = image.at(x0, y0) * (1f - ax) + image.at(x1, y0) * ax
        val bottom = image.at(x0, y1) * (1f - ax) + image.at(x1, y1) * ax
        return (top * (1f - ay) + bottom * ay).roundToInt().coerceIn(0, 255)
    }

    private fun sampleArgb(pixels: IntArray, width: Int, height: Int, at: Pt): Int {
        val fx = (at.x - 0.5f).coerceIn(0f, width - 1.001f)
        val fy = (at.y - 0.5f).coerceIn(0f, height - 1.001f)
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val ax = fx - x0
        val ay = fy - y0
        val topLeft = pixels[y0 * width + x0]
        val topRight = pixels[y0 * width + x1]
        val bottomLeft = pixels[y1 * width + x0]
        val bottomRight = pixels[y1 * width + x1]
        return blend(
            blend(topLeft, topRight, ax),
            blend(bottomLeft, bottomRight, ax),
            ay,
        )
    }

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val alpha = channel(a, 24) * (1f - ratio) + channel(b, 24) * ratio
        val red = channel(a, 16) * (1f - ratio) + channel(b, 16) * ratio
        val green = channel(a, 8) * (1f - ratio) + channel(b, 8) * ratio
        val blue = channel(a, 0) * (1f - ratio) + channel(b, 0) * ratio
        return (alpha.roundToInt() shl 24) or (red.roundToInt() shl 16) or
            (green.roundToInt() shl 8) or blue.roundToInt()
    }

    private fun channel(pixel: Int, shift: Int): Int = (pixel shr shift) and 0xFF
}
