package com.aksonocr.receipt.capture

/**
 * A single-channel 8-bit image, the only image type the capture-time checks use.
 *
 * Deliberately free of `android.graphics`: the gate runs on the camera's Y plane (no Bitmap
 * allocation per frame) and is unit-testable on the JVM.
 */
class GrayImage(val width: Int, val height: Int, val pixels: ByteArray) {

    init {
        require(width > 0 && height > 0) { "empty image: ${width}x${height}" }
        require(pixels.size == width * height) {
            "pixel buffer holds ${pixels.size} bytes, expected ${width * height}"
        }
    }

    fun at(x: Int, y: Int): Int = pixels[y * width + x].toInt() and 0xFF

    /** Average-box downscale: keeps the paper edge and the noise floor honest for the gate. */
    fun downscaled(maxSide: Int): GrayImage {
        val longSide = maxOf(width, height)
        if (longSide <= maxSide) return this
        val scale = maxSide.toFloat() / longSide.toFloat()
        val outWidth = maxOf(1, (width * scale).toInt())
        val outHeight = maxOf(1, (height * scale).toInt())
        val out = ByteArray(outWidth * outHeight)
        for (oy in 0 until outHeight) {
            val y0 = oy * height / outHeight
            val y1 = maxOf(y0 + 1, (oy + 1) * height / outHeight)
            for (ox in 0 until outWidth) {
                val x0 = ox * width / outWidth
                val x1 = maxOf(x0 + 1, (ox + 1) * width / outWidth)
                var sum = 0
                var count = 0
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        sum += pixels[row + x].toInt() and 0xFF
                        count++
                    }
                }
                out[oy * outWidth + ox] = (sum / maxOf(1, count)).toByte()
            }
        }
        return GrayImage(outWidth, outHeight, out)
    }
}
