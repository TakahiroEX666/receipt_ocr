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
    /** Paper area over the whole frame. */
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
 *
 * The bright mask is **closed** (dilate then erode) before anything is measured: printed text is
 * dark and would otherwise cut the paper into horizontal strips, which used to make the gate
 * reject sharp receipts as "blurry" or "no paper" and made a shadow impossible to detect (a
 * shadow pixel is never bright). Measurements then run over the filled paper region.
 */
object PaperGate {

    data class Config(
        /**
         * A narrow receipt held at arm's length is about a fifth of the frame. 0.25 rejected those
         * (real /receipt photos measured 0.19-0.22) while still ignoring a hand or a wall blob.
         */
        val minPaperRatio: Float = 0.12f,
        val minSharpness: Float = 12f,
        val maxSkewDegrees: Float = 10f,
        val maxGlareRatio: Float = 0.12f,
        val maxShadowRatio: Float = 0.35f,
        /** A paper corner closer than this share of the short side to the edge is cut off. */
        val edgeMarginRatio: Float = 0.02f,
        /**
         * Pixels more colourful than this (0..255) are not paper. Skin, wood and painted walls
         * have nearly the same luma as a receipt; saturation is what separates them.
         */
        val maxSaturation: Int = 60,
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

    private class Region(val pixels: BooleanArray, val area: Int)

    private class Attempt(val threshold: Int, val mask: BooleanArray, val component: Component)

    /**
     * @param saturation optional chroma image the same size as [image]; when present, colourful
     * pixels are never paper — a bright arm or a beige wall otherwise merges with the receipt and
     * the quad jumps to the frame edge.
     */
    fun evaluate(image: GrayImage, saturation: GrayImage? = null, config: Config = Config()): PaperResult {
        val width = image.width
        val height = image.height
        val histogram = IntArray(256)
        for (value in image.pixels) histogram[value.toInt() and 0xFF]++
        val threshold = otsu(histogram, width * height)

        val usableSaturation = saturation?.takeIf { it.width == width && it.height == height }
        val radius = closingRadius(width, height)
        val minArea = MIN_PAPER_AREA_RATIO * width * height

        // One global Otsu cut is not enough: a light grey wall sits close to paper white, so the
        // wall merges with the receipt and the blob touches the frame edge — the gate then said
        // "edge cut off" while the receipt was fully inside. Try a few brighter cuts too and keep
        // the largest component that does NOT touch the frame.
        var attempt: Attempt? = null
        var lastComponents: List<Component> = emptyList()
        var lastThreshold = threshold
        for (candidate in candidateThresholds(histogram, width * height)) {
            val mask = BooleanArray(width * height) {
                val x = it % width
                val y = it / width
                image.at(x, y) > candidate &&
                    (usableSaturation == null || usableSaturation.at(x, y) <= config.maxSaturation)
            }
            // Vertical-only growth: printed text is dark and splits the paper into strips, but
            // growing sideways would merge the receipt with a bright neighbour.
            val grown = dilateVertical(mask, width, height, radius)
            val found = components(grown, width, height, config.maxComponents)
            lastComponents = found
            lastThreshold = candidate
            val pick = found
                .filter { it.minX > 0 && it.maxX < width - 1 && it.minY > 0 && it.maxY < height - 1 }
                .filter { it.area >= minArea }
                .maxByOrNull { it.area }
                ?: continue
            if (attempt == null || pick.area > attempt.component.area) {
                attempt = Attempt(candidate, grown, pick)
            }
        }

        if (attempt == null) {
            // A big bright blob that touches the frame is the paper held too close (or a bright
            // background merged with it) — say "move it inside the frame" instead of "no paper".
            val largest = lastComponents.maxByOrNull { it.area }
            val touchingBorder = largest != null && largest.area >= minArea
            return PaperResult(
                passed = false,
                issues = listOf(if (touchingBorder) PaperIssue.EDGE_CUT_OFF else PaperIssue.NO_PAPER),
                quad = null,
                metrics = PaperMetrics(
                    paperRatio = (largest?.area ?: 0).toFloat() / (width * height).toFloat(),
                    sharpness = 0f,
                    glareRatio = 0f,
                    shadowRatio = 0f,
                    skewDegrees = 0f,
                    components = lastComponents.size,
                    otsu = lastThreshold,
                ),
            )
        }

        val paper = attempt.component
        val grown = attempt.mask

        // The closing dilated the paper outwards; eroding the filled region restores its edges
        // while keeping the text inside the region (text is interior, so it survives the erosion).
        val filled = fillRegion(grown, width, height, paper.topLeft)
        val eroded = erodeVertical(filled.pixels, width, height, radius)
        val region = when {
            count(eroded) * 2 >= filled.area -> eroded
            else -> filled.pixels
        }

        var topLeft = paper.topLeft
        var topRight = paper.topRight
        var bottomRight = paper.bottomRight
        var bottomLeft = paper.bottomLeft
        var topLeftScore = Int.MAX_VALUE
        var topRightScore = Int.MIN_VALUE
        var bottomRightScore = Int.MIN_VALUE
        var bottomLeftScore = Int.MAX_VALUE
        var paperPixels = 0
        var minX = width - 1
        var maxX = 0
        var minY = height - 1
        var maxY = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!region[index]) continue
                paperPixels++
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
            }
        }

        val quad = Quad(
            topLeft = pointOf(topLeft, width),
            topRight = pointOf(topRight, width),
            bottomRight = pointOf(bottomRight, width),
            bottomLeft = pointOf(bottomLeft, width),
        )
        val paperRatio = paperPixels.toFloat() / (width * height).toFloat()
        val margin = config.edgeMarginRatio * min(width, height)
        val borderXs = listOf(quad.topLeft.x, quad.topRight.x, quad.bottomRight.x, quad.bottomLeft.x)
        val borderYs = listOf(quad.topLeft.y, quad.topRight.y, quad.bottomRight.y, quad.bottomLeft.y)
        val cutOff = borderXs.any { it <= margin || it >= width - 1 - margin } ||
            borderYs.any { it <= margin || it >= height - 1 - margin }

        val sharpness = sharpness(image, region, minX, minY, maxX, maxY)
        var glare = 0
        var shadow = 0
        for (y in minY..maxY) {
            for (x in minX..maxX) {
                if (!region[y * width + x]) continue
                val value = image.at(x, y)
                if (value >= GLARE_LEVEL) glare++
                if (value <= SHADOW_LEVEL) shadow++
            }
        }
        val glareRatio = if (paperPixels > 0) glare.toFloat() / paperPixels.toFloat() else 0f
        val shadowRatio = if (paperPixels > 0) shadow.toFloat() / paperPixels.toFloat() else 0f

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
                components = lastComponents.size,
                otsu = attempt.threshold,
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

    /** Otsu plus brighter cuts so a grey wall can drop out of the mask. */
    private fun candidateThresholds(histogram: IntArray, total: Int): List<Int> {
        val values = ArrayList<Int>(8)
        values += otsu(histogram, total)
        for (fraction in PERCENTILES) values += percentile(histogram, total, fraction)
        return values.filter { it in 1..253 }.distinct().sorted()
    }

    private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
        val target = (total * fraction).toInt()
        var accumulated = 0
        for (value in 0 until 256) {
            accumulated += histogram[value]
            if (accumulated >= target) return value
        }
        return 255
    }

    /** Closing radius: wide enough to bridge a printed text line at gate resolution. */
    private fun closingRadius(width: Int, height: Int): Int = (min(width, height) / 100).coerceIn(2, 6)

    private fun count(mask: BooleanArray): Int {
        var total = 0
        for (value in mask) if (value) total++
        return total
    }

    private fun pointOf(index: Int, width: Int): Pt =
        Pt((index % width).toFloat(), (index / width).toFloat())

    /** Vertical box dilation with a sliding window count (bridges printed text lines). */
    private fun dilateVertical(mask: BooleanArray, width: Int, height: Int, radius: Int): BooleanArray {
        val out = BooleanArray(mask.size)
        for (x in 0 until width) {
            var count = 0
            for (j in 0..min(height - 1, radius)) if (mask[j * width + x]) count++
            for (y in 0 until height) {
                out[y * width + x] = count > 0
                val remove = y - radius
                if (remove >= 0 && mask[remove * width + x]) count--
                val add = y + radius + 1
                if (add < height && mask[add * width + x]) count++
            }
        }
        return out
    }

    /** Vertical box erosion: restores the top/bottom the dilation added. */
    private fun erodeVertical(mask: BooleanArray, width: Int, height: Int, radius: Int): BooleanArray {
        val out = BooleanArray(mask.size)
        for (x in 0 until width) {
            var count = 0
            for (j in 0..min(height - 1, radius)) if (mask[j * width + x]) count++
            for (y in 0 until height) {
                val window = min(height - 1, y + radius) - max(0, y - radius) + 1
                out[y * width + x] = count == window
                val remove = y - radius
                if (remove >= 0 && mask[remove * width + x]) count--
                val add = y + radius + 1
                if (add < height && mask[add * width + x]) count++
            }
        }
        return out
    }

    /** Flood fills one component and fills every row between its leftmost and rightmost pixel. */
    private fun fillRegion(mask: BooleanArray, width: Int, height: Int, seed: Int): Region {
        val visited = BooleanArray(mask.size)
        val stack = IntArray(mask.size)
        var top = 0
        stack[top++] = seed
        visited[seed] = true
        val rowMin = IntArray(height) { Int.MAX_VALUE }
        val rowMax = IntArray(height) { -1 }
        while (top > 0) {
            val index = stack[--top]
            val x = index % width
            val y = index / width
            if (x < rowMin[y]) rowMin[y] = x
            if (x > rowMax[y]) rowMax[y] = x
            if (x > 0) pushIf(mask, visited, stack, index - 1)?.let { stack[top++] = it }
            if (x < width - 1) pushIf(mask, visited, stack, index + 1)?.let { stack[top++] = it }
            if (y > 0) pushIf(mask, visited, stack, index - width)?.let { stack[top++] = it }
            if (y < height - 1) pushIf(mask, visited, stack, index + width)?.let { stack[top++] = it }
        }
        val region = BooleanArray(mask.size)
        var area = 0
        for (y in 0 until height) {
            if (rowMax[y] < 0) continue
            for (x in rowMin[y]..rowMax[y]) {
                region[y * width + x] = true
                area++
            }
        }
        return Region(region, area)
    }

    /** 4-connected components of the mask, in scan order; capped for speed. */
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

    /** Variance of the 4-neighbour Laplacian over the paper region (text edges included). */
    private fun sharpness(image: GrayImage, region: BooleanArray, minX: Int, minY: Int, maxX: Int, maxY: Int): Float {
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
                if (!region[index]) continue
                if (!region[index - 1] || !region[index + 1] || !region[index - width] || !region[index + width]) continue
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
    private const val MIN_PAPER_AREA_RATIO = 0.04f
    private const val MIN_SHARPNESS_SAMPLES = 200
    private val PERCENTILES = floatArrayOf(0.60f, 0.68f, 0.75f, 0.82f, 0.88f, 0.93f)
    private const val GLARE_LEVEL = 250
    private const val SHADOW_LEVEL = 40
}
