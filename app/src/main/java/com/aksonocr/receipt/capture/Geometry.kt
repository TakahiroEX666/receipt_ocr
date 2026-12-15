package com.aksonocr.receipt.capture

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class Pt(val x: Float, val y: Float)

fun distance(a: Pt, b: Pt): Float = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()

/** Paper quad in clockwise order starting top-left, as seen in the captured image. */
data class Quad(val topLeft: Pt, val topRight: Pt, val bottomRight: Pt, val bottomLeft: Pt) {

    fun corners(): List<Pt> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    /** Same quad in another pixel space (e.g. from the downscaled gate image to the full still). */
    fun scaled(scaleX: Float, scaleY: Float): Quad = Quad(
        Pt(topLeft.x * scaleX, topLeft.y * scaleY),
        Pt(topRight.x * scaleX, topRight.y * scaleY),
        Pt(bottomRight.x * scaleX, bottomRight.y * scaleY),
        Pt(bottomLeft.x * scaleX, bottomLeft.y * scaleY),
    )

    fun averageWidth(): Float = (distance(topLeft, topRight) + distance(bottomLeft, bottomRight)) / 2f

    fun averageHeight(): Float = (distance(topLeft, bottomLeft) + distance(topRight, bottomRight)) / 2f

    fun area(): Float {
        val p = corners()
        var sum = 0f
        for (i in p.indices) {
            val a = p[i]
            val b = p[(i + 1) % p.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) / 2f
    }

    /** Largest angle (degrees) by which any edge leans away from horizontal/vertical. */
    fun maxSkewDegrees(): Float {
        val horizontal = listOf(
            deviationFromHorizontal(topLeft, topRight),
            deviationFromHorizontal(bottomLeft, bottomRight),
        )
        val vertical = listOf(
            deviationFromVertical(topLeft, bottomLeft),
            deviationFromVertical(topRight, bottomRight),
        )
        return maxOf(horizontal.max(), vertical.max())
    }

    private fun deviationFromHorizontal(a: Pt, b: Pt): Float {
        var angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
        while (angle > 90f) angle -= 180f
        while (angle <= -90f) angle += 180f
        return abs(angle)
    }

    private fun deviationFromVertical(a: Pt, b: Pt): Float {
        var angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
        while (angle < 0f) angle += 180f
        while (angle >= 180f) angle -= 180f
        return abs(angle - 90f)
    }
}

/** Projective transform (3x3, row-major, last element fixed at 1). */
object Homography {

    /** Returns the matrix mapping [src] points onto [dst] points, or null when degenerate. */
    fun solve(src: List<Pt>, dst: List<Pt>): FloatArray? {
        if (src.size != 4 || dst.size != 4) return null
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = src[i].x.toDouble()
            val y = src[i].y.toDouble()
            val u = dst[i].x.toDouble()
            val v = dst[i].y.toDouble()
            a[i * 2][0] = x
            a[i * 2][1] = y
            a[i * 2][2] = 1.0
            a[i * 2][6] = -x * u
            a[i * 2][7] = -y * u
            a[i * 2][8] = u
            a[i * 2 + 1][3] = x
            a[i * 2 + 1][4] = y
            a[i * 2 + 1][5] = 1.0
            a[i * 2 + 1][6] = -x * v
            a[i * 2 + 1][7] = -y * v
            a[i * 2 + 1][8] = v
        }
        for (col in 0 until 8) {
            var pivot = col
            for (row in col + 1 until 8) {
                if (abs(a[row][col]) > abs(a[pivot][col])) pivot = row
            }
            if (abs(a[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val swap = a[pivot]
                a[pivot] = a[col]
                a[col] = swap
            }
            val divisor = a[col][col]
            for (j in col until 9) a[col][j] /= divisor
            for (row in 0 until 8) {
                if (row == col) continue
                val factor = a[row][col]
                if (factor == 0.0) continue
                for (j in col until 9) a[row][j] -= factor * a[col][j]
            }
        }
        val h = FloatArray(9)
        for (i in 0 until 8) h[i] = a[i][8].toFloat()
        h[8] = 1f
        return h
    }

    fun apply(h: FloatArray, x: Float, y: Float): Pt {
        val w = h[6] * x + h[7] * y + h[8]
        val safe = if (abs(w) < 1e-6f) 1e-6f else w
        return Pt((h[0] * x + h[1] * y + h[2]) / safe, (h[3] * x + h[4] * y + h[5]) / safe)
    }

    /** Matrix whose destination is the upright rectangle of [outWidth] x [outHeight]. */
    fun rectToQuad(quad: Quad, outWidth: Int, outHeight: Int): FloatArray? {
        val w = outWidth.toFloat()
        val h = outHeight.toFloat()
        val rect = listOf(Pt(0f, 0f), Pt(w, 0f), Pt(w, h), Pt(0f, h))
        return solve(rect, quad.corners())
    }
}
