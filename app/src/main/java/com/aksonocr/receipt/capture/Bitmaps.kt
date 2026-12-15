package com.aksonocr.receipt.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

/** Android glue for the pure capture maths: Bitmap <-> buffers, EXIF rotation, JPEG encoding. */
object Bitmaps {

    /** Long side used for the paper gate: big enough for a paper edge, small enough per frame. */
    const val GATE_MAX_SIDE = 400

    /** Long side of the crop that is sent to the AI API (and read by the local fallback). */
    const val CROP_MAX_SIDE = 1600

    const val JPEG_QUALITY = 85

    fun toGray(bitmap: Bitmap, maxSide: Int): GrayImage {
        val longSide = maxOf(bitmap.width, bitmap.height)
        val scale = if (longSide > maxSide) maxSide.toFloat() / longSide else 1f
        val width = maxOf(1, (bitmap.width * scale).toInt())
        val height = maxOf(1, (bitmap.height * scale).toInt())
        val scaled = if (width == bitmap.width && height == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        val gray = ByteArray(width * height)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            gray[i] = ((red * 299 + green * 587 + blue * 114) / 1000).toByte()
        }
        if (scaled !== bitmap) scaled.recycle()
        return GrayImage(width, height, gray)
    }

    /** Luma + chroma saturation of a still image (used for the gate on the captured photo). */
    fun toFrame(bitmap: Bitmap, maxSide: Int): FrameImage {
        val longSide = maxOf(bitmap.width, bitmap.height)
        val scale = if (longSide > maxSide) maxSide.toFloat() / longSide else 1f
        val width = maxOf(1, (bitmap.width * scale).toInt())
        val height = maxOf(1, (bitmap.height * scale).toInt())
        val scaled = if (width == bitmap.width && height == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        val gray = ByteArray(width * height)
        val saturation = ByteArray(width * height)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            gray[i] = ((red * 299 + green * 587 + blue * 114) / 1000).toByte()
            val chroma = maxOf(red, green, blue) - minOf(red, green, blue)
            saturation[i] = (chroma * 2).coerceIn(0, 255).toByte()
        }
        if (scaled !== bitmap) scaled.recycle()
        return FrameImage(GrayImage(width, height, gray), GrayImage(width, height, saturation))
    }

    fun fromGray(image: GrayImage): Bitmap {
        val pixels = IntArray(image.width * image.height)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val v = image.at(x, y)
                pixels[y * image.width + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return Bitmap.createBitmap(pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
    }

    /** Upright crop of the paper, long side <= [maxSide]; null when the quad is unusable. */
    fun cropToQuad(bitmap: Bitmap, quad: Quad, maxSide: Int = CROP_MAX_SIDE): Bitmap? {
        val (outWidth, outHeight) = PerspectiveWarp.outputSize(quad, maxSide)
        if (outWidth < 8 || outHeight < 8) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val cropped = PerspectiveWarp.cropArgb(pixels, bitmap.width, bitmap.height, quad, outWidth, outHeight)
        return Bitmap.createBitmap(cropped, outWidth, outHeight, Bitmap.Config.ARGB_8888)
    }

    fun downscale(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longSide = maxOf(bitmap.width, bitmap.height)
        if (longSide <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longSide
        val width = maxOf(1, (bitmap.width * scale).toInt())
        val height = maxOf(1, (bitmap.height * scale).toInt())
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    fun encodeJpeg(bitmap: Bitmap, quality: Int = JPEG_QUALITY): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        return stream.toByteArray()
    }

    /** Decodes a camera JPEG and applies its EXIF orientation (CameraX writes rotation to EXIF). */
    fun decodeJpeg(bytes: ByteArray): Bitmap? {
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val rotation = when (ExifInterface(bytes.inputStream()).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (rotation == 0f) return decoded
        val matrix = Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }
}
