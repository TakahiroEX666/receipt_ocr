package com.aksonocr.receipt.capture

import androidx.camera.core.ImageProxy

/** Reads the Y (luma) plane of a camera frame into a small [GrayImage] — no Bitmap allocation. */
object ImageProxyGray {

    /** Luma plus chroma saturation for the same downscaled grid. */
    fun toFrame(image: ImageProxy, maxSide: Int = Bitmaps.GATE_MAX_SIDE): FrameImage? {
        val gray = toGray(image, maxSide) ?: return null
        val saturation = saturation(image, gray.width, gray.height)
        return FrameImage(gray, saturation)
    }

    /**
     * Saturation from the U/V planes: 0 for a colourless pixel (paper), high for skin, wood or a
     * painted wall. Scaled so the usual range is 0..255.
     */
    private fun saturation(image: ImageProxy, outWidth: Int, outHeight: Int): GrayImage? {
        if (image.planes.size < 3) return null
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        if (uBuffer.remaining() <= 0 || vBuffer.remaining() <= 0) return null
        val width = image.width
        val height = image.height
        val out = ByteArray(outWidth * outHeight)
        for (oy in 0 until outHeight) {
            val y = (oy * height / outHeight).coerceIn(0, height - 1)
            val cy = y / 2
            for (ox in 0 until outWidth) {
                val x = (ox * width / outWidth).coerceIn(0, width - 1)
                val cx = x / 2
                val uIndex = cy * uPlane.rowStride + cx * uPlane.pixelStride
                val vIndex = cy * vPlane.rowStride + cx * vPlane.pixelStride
                if (uIndex < 0 || uIndex >= uBuffer.limit() || vIndex < 0 || vIndex >= vBuffer.limit()) continue
                val du = (uBuffer.get(uIndex).toInt() and 0xFF) - 128
                val dv = (vBuffer.get(vIndex).toInt() and 0xFF) - 128
                val value = (2 * maxOf(kotlin.math.abs(du), kotlin.math.abs(dv))).coerceIn(0, 255)
                out[oy * outWidth + ox] = value.toByte()
            }
        }
        return GrayImage(outWidth, outHeight, out)
    }

    fun toGray(image: ImageProxy, maxSide: Int = Bitmaps.GATE_MAX_SIDE): GrayImage? {
        if (image.planes.isEmpty()) return null
        val plane = image.planes[0]
        val buffer = plane.buffer
        val width = image.width
        val height = image.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (width <= 0 || height <= 0 || buffer.remaining() <= 0) return null

        val longSide = maxOf(width, height)
        val step = maxOf(1, longSide / maxSide)
        val outWidth = width / step
        val outHeight = height / step
        if (outWidth <= 0 || outHeight <= 0) return null

        val out = ByteArray(outWidth * outHeight)
        for (oy in 0 until outHeight) {
            val y = oy * step
            val rowOffset = y * rowStride
            for (ox in 0 until outWidth) {
                val x = ox * step
                val index = rowOffset + x * pixelStride
                if (index < 0 || index >= buffer.limit()) continue
                out[oy * outWidth + ox] = buffer.get(index)
            }
        }
        return GrayImage(outWidth, outHeight, out)
    }
}
