package com.aksonocr.receipt.capture

import kotlin.math.max
import kotlin.math.min

/** Why the frame is not ready yet. The UI maps each one to a short Thai hint. */
enum class PaperIssue {
    NO_PAPER,
    TOO_SMALL,
    EDGE_CUT_OFF,
    SKEWED,
    BLURRY,
    GLARE,
    SHADOW,
}

data class PaperMetrics(
    /** Largest bright component (the paper) over the whole frame. */
    val paperRatio: Float,
    /** Variance of the Laplacian inside the paper: low means motion/defocus blur. */
    val sharpness: Float,
    /** Share of near-white paper pixels (>= 250) — specular highlights wipe out text. */
    val glareRatio: Float,
    /** Share of dark paper pixels (<= 40) — a phone shadow makes the paper unreadable. */
    val shadowRatio: Float,
    val skewDegrees: Float,
    val components: Int,
    val otsu: Int,
)

data class PaperResult(
    val passed: Boolean,
    val issues: List<PaperIssue>,
    val quad: Quad?,
    val metrics: PaperMetrics,
)

/**
 * Capture-time gate: is the paper fully in frame, straight, sharp and evenly lit?
 *
 * It never runs OCR — the AI path only needs a clean crop, and the local fallback reads the
 * crop afterwards. Every threshold is a heuristic and is reported through [PaperMetrics] so a
 * failing frame shows the numbers that failed instead of a silent "no".
 */
object PaperGate {

    data class Config(
        val minPaperRatio: Float = 0.25f,
        val minSharpness: Float = 12f,
        val maxSkewDegrees: Float = 10f,
        val maxGlareRatio: Float = 0.12f,
        val maxShadowRatio: Float = 0.35f,
        /** A paper corner closer than this share of the short side to the edge is cut off. */
        val edgeMarginRatio: Float = 0.02f,
        val maxComponents: Int = 16,
    )

    private class Component(
        val area: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val topLeft: Int,
        val topRight: Int,
        val bottomRight: Int,
        val bottomLeft: Int,
    )

    fun evaluate(image: GrayImage, config: Config = Config()): PaperResult {
        val width = image.width
        val height = image.height
        val histogram = IntArray(256)
        for (value in image.pixels) histogram[value.toInt() and 0xFF]++
        val threshold = otsu(histogram, width * height)

        val mask = BooleanArray(width * height) { image.at(it % width, it / width) > threshold }
        val components = components(mask, width, height, config.maxComponents)
        val paper = components.maxByOrNull { it.area }

        if (paper == null || paper.area < MAX_PAPER_MISSING_RATIO * width * height) {
            return PaperResult(
                passed = false,
                issues = listOf(PaperIssue.NO_PAPER),
                quad = null,
                metrics = PaperMetrics(
                    paperRatio = (paper?.area ?: 0).toFloat() / (width * height).toFloat(),
                    sharpness = sharpness(image, mask, 0, 0, width - 1, height - 1),
                    glareRatio = 0f,
                    shadowRatio = 0f,
                    skewDegrees = 0f,
                    components = components.size,
                    otsu = threshold,
                ),
            )
        }

        val quad = Quad(
            topLeft = pointOf(paper.topLeft, width),
            topRight = pointOf(paper.topRight, width),
            bottomRight = pointOf(paper.bottomRight, width),
            bottomLeft = pointOf(paper.bottomLeft, width),
        )
        val paperRatio = paper.area.toFloat() / (width * height).toFloat()
        val margin = config.edgeMarginRatio * min(width, height)
        val borderXs = listOf(quad.topLeft.x, quad.topRight.x, quad.bottomRight.x, quad.bottomLeft.x)
        val borderYs = listOf(quad.topLeft.y, quad.topRight.y, quad.bottomRight.y, quad.bottomLeft.y)
        val cutOff = borderXs.any { it <= margin || it >= width - 1 - margin } ||
            borderYs.any { it <= margin || it >= height - 1 - margin }

        val sharpness = sharpness(image, mask, paper.minX, paper.minY, paper.maxX, paper.maxY)
        var glare = 0
        var shadow = 0
        var inside = 0
        for (y in paper.minY..paper.maxY) {
            for (x in paper.minX..paper.maxX) {
                val index = y * width + x
                if (!mask[index]) continue
                inside++
                val value = image.at(x, y)
                if (value >= 250) glare++
                if (value <= 40) shadow++
            }
        }
        val glareRatio = if (inside > 0) glare.toFloat() / inside.toFloat() else 0f
        val shadowRatio = if (inside > 0) shadow.toFloat() / inside.toFloat() else 0f

        val issues = ArrayList<PaperIssue>()
        if (paperRatio < config.minPaperRatio) issues += PaperIssue.TOO_SMALL
        if (cutOff) issues += PaperIssue.EDGE_CUT_OFF
        if (quad.maxSkewDegrees() > config.maxSkewDegrees) issues += PaperIssue.SKEWED
        if (sharpness < config.minSharpness) issues += PaperIssue.BLURRY
        if (glareRatio > config.maxGlareRatio) issues += PaperIssue.GLARE
        if (shadowRatio > config.maxShadowRatio) issues += PaperIssue.SHADOW

        return PaperResult(
            passed = issues.isEmpty(),
            issues = issues,
            quad = quad,
            metrics = PaperMetrics(
                paperRatio = paperRatio,
                sharpness = sharpness,
                glareRatio = glareRatio,
                shadowRatio = shadowRatio,
                skewDegrees = quad.maxSkewDegrees(),
                components = components.size,
                otsu = threshold,
            ),
        )
    }

    /** Otsu's threshold over an 8-bit histogram. */
    fun otsu(histogram: IntArray, total: Int): Int {
        var sum = 0.0
        for (i in 0 until 256) sum += i.toDouble() * histogram[i]
        var sumBackground = 0.0
        var weightBackground = 0
        var best = -1.0
        var threshold = 127
        for (t in 0 until 256) {
            weightBackground += histogram[t]
            if (weightBackground == 0) continue
            val weightForeground = total - weightBackground
            if (weightForeground == 0) break
            sumBackground += t.toDouble() * histogram[t]
            val meanBackground = sumBackground / weightBackground
            val meanForeground = (sum - sumBackground) / weightForeground
            val between = weightBackground.toDouble() * weightForeground.toDouble() *
                (meanBackground - meanForeground) * (meanBackground - meanForeground)
            if (between > best) {
                best = between
                threshold = t
            }
        }
        return threshold
    }

    private fun pointOf(index: Int, width: Int): Pt =
        Pt((index % width).toFloat(), (index / width).toFloat())

    /** 4-connected components of the bright mask, in scan order; capped for speed. */
    private fun components(mask: BooleanArray, width: Int, height: Int, maxComponents: Int): List<Component> {
        val visited = BooleanArray(width * height)
        val stack = IntArray(width * height)
        val out = ArrayList<Component>()
        for (start in 0 until width * height) {
            if (!mask[start] || visited[start]) continue
            if (out.size >= maxComponents) break
            var top = 0
            stack[top++] = start
            visited[start] = true
            var area = 0
            var minX = width - 1
            var maxX = 0
            var minY = height - 1
            var maxY = 0
            var topLeft = start
            var topRight = start
            var bottomRight = start
            var bottomLeft = start
            var topLeftScore = Int.MAX_VALUE
            var topRightScore = Int.MIN_VALUE
            var bottomRightScore = Int.MIN_VALUE
            var bottomLeftScore = Int.MAX_VALUE
            while (top > 0) {
                val index = stack[--top]
                val x = index % width
                val y = index / width
                area++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                val sum = x + y
                val diff = x - y
                if (sum < topLeftScore) { topLeftScore = sum; topLeft = index }
                if (diff > topRightScore) { topRightScore = diff; topRight = index }
                if (sum > bottomRightScore) { bottomRightScore = sum; bottomRight = index }
                if (diff < bottomLeftScore) { bottomLeftScore = diff; bottomLeft = index }
                if (x > 0) pushIf(mask, visited, stack, index - 1)?.let { stack[top++] = it }
                if (x < width - 1) pushIf(mask, visited, stack, index + 1)?.let { stack[top++] = it }
                if (y > 0) pushIf(mask, visited, stack, index - width)?.let { stack[top++] = it }
                if (y < height - 1) pushIf(mask, visited, stack, index + width)?.let { stack[top++] = it }
            }
            out += Component(area, minX, maxX, minY, maxY, topLeft, topRight, bottomRight, bottomLeft)
        }
        return out
    }

    private fun pushIf(mask: BooleanArray, visited: BooleanArray, stack: IntArray, index: Int): Int? {
        if (!mask[index] || visited[index]) return null
        visited[index] = true
        return index
    }

    /** Variance of the 4-neighbour Laplacian over paper pixels inside the bounding box. */
    private fun sharpness(image: GrayImage, mask: BooleanArray, minX: Int, minY: Int, maxX: Int, maxY: Int): Float {
        val width = image.width
        val fromX = max(1, minX)
        val toX = min(width - 2, maxX)
        val fromY = max(1, minY)
        val toY = min(image.height - 2, maxY)
        if (toX < fromX || toY < fromY) return 0f
        var sum = 0.0
        var sumSquares = 0.0
        var count = 0
        for (y in fromY..toY) {
            for (x in fromX..toX) {
                val index = y * width + x
                if (!mask[index]) continue
                if (!mask[index - 1] || !mask[index + 1] || !mask[index - width] || !mask[index + width]) continue
                val lap = 4 * image.at(x, y) - image.at(x - 1, y) - image.at(x + 1, y) -
                    image.at(x, y - 1) - image.at(x, y + 1)
                sum += lap
                sumSquares += lap.toDouble() * lap.toDouble()
                count++
            }
        }
        if (count < MIN_SHARPNESS_SAMPLES) return 0f
        val mean = sum / count
        return (sumSquares / count - mean * mean).toFloat().coerceAtLeast(0f)
    }

    /** Below this share of the frame the brightest blob is not a paper. */
    private const val MAX_PAPER_MISSING_RATIO = 0.04f
    private const val MIN_SHARPNESS_SAMPLES = 200
}
