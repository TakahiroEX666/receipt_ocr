package com.aksonocr.receipt.capture

import androidx.camera.core.ImageProxy

/** Reads the Y (luma) plane of a camera frame into a small [GrayImage] — no Bitmap allocation. */
object ImageProxyGray {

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
