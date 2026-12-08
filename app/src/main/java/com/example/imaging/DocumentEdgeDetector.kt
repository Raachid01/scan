package com.example.imaging

import android.graphics.Bitmap
import com.example.model.DocumentCorners
import com.example.model.NormPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin automatic document edge detector.
 * Downscales the image, extracts Sobel gradient + paper-contrast boundary points along
 * horizontal and vertical scanlines, fits robust 4-edge lines with outlier rejection,
 * and computes the convex quadrilateral intersection corners.
 */
object DocumentEdgeDetector {

    fun detectCorners(bitmap: Bitmap): DocumentCorners {
        val targetMax = 280
        val scale = targetMax.toFloat() / max(bitmap.width, bitmap.height).toFloat()
        val w = max(32, (bitmap.width * min(1f, scale)).toInt())
        val h = max(32, (bitmap.height * min(1f, scale)).toInt())
        val small = if (w != bitmap.width || h != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }

        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small != bitmap) small.recycle()

        // 1. Grayscale luminance
        val gray = FloatArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // 2. 3x3 Gaussian blur to suppress paper texture / sensor noise
        val blurred = FloatArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                blurred[idx] = (
                    gray[idx - w - 1] + 2f * gray[idx - w] + gray[idx - w + 1] +
                        2f * gray[idx - 1] + 4f * gray[idx] + 2f * gray[idx + 1] +
                        gray[idx + w - 1] + 2f * gray[idx + w] + gray[idx + w + 1]
                    ) / 16f
            }
        }

        // 3. Sobel gradient magnitude + adaptive edge threshold
        val grad = FloatArray(w * h)
        var sumGrad = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                val gx = -blurred[idx - w - 1] + blurred[idx - w + 1] -
                    2f * blurred[idx - 1] + 2f * blurred[idx + 1] -
                    blurred[idx + w - 1] + blurred[idx + w + 1]
                val gy = -blurred[idx - w - 1] - 2f * blurred[idx - w] - blurred[idx - w + 1] +
                    blurred[idx + w - 1] + 2f * blurred[idx + w] + blurred[idx + w + 1]
                val mag = sqrt(gx * gx + gy * gy)
                grad[idx] = mag
                sumGrad += mag
                sumSq += mag * mag
                count++
            }
        }
        if (count == 0) return defaultFallback()

        val mean = (sumGrad / count).toFloat()
        val variance = max(0.0, sumSq / count - mean * mean)
        val stdDev = sqrt(variance).toFloat()
        val edgeThreshold = max(35f, mean + 1.15f * stdDev)

        // Estimate center paper luminance vs border background luminance
        val centerLuma = sampleRegionMean(blurred, w, h, 0.35f, 0.65f, 0.35f, 0.65f)
        val borderLuma = (
            sampleRegionMean(blurred, w, h, 0.01f, 0.12f, 0.01f, 0.99f) +
                sampleRegionMean(blurred, w, h, 0.88f, 0.99f, 0.01f, 0.99f)
            ) * 0.5f
        val hasBrightPaper = centerLuma - borderLuma > 18f

        // 4. Collect boundary candidate points from 4 sides across central 76% band
        val topPts = ArrayList<Pair<Float, Float>>()
        val bottomPts = ArrayList<Pair<Float, Float>>()
        val leftPts = ArrayList<Pair<Float, Float>>()
        val rightPts = ArrayList<Pair<Float, Float>>()

        val xStart = (w * 0.15f).toInt()
        val xEnd = (w * 0.85f).toInt()
        val yStart = (h * 0.15f).toInt()
        val yEnd = (h * 0.85f).toInt()

        val xStep = max(1, (xEnd - xStart) / 36)
        val yStep = max(1, (yEnd - yStart) / 36)

        // Scan top & bottom
        for (x in xStart..xEnd step xStep) {
            findFirstStrongEdgeY(grad, blurred, w, h, x, fromTop = true, threshold = edgeThreshold, hasBrightPaper = hasBrightPaper, borderLuma = borderLuma)?.let { y ->
                topPts.add(x.toFloat() to y.toFloat())
            }
            findFirstStrongEdgeY(grad, blurred, w, h, x, fromTop = false, threshold = edgeThreshold, hasBrightPaper = hasBrightPaper, borderLuma = borderLuma)?.let { y ->
                bottomPts.add(x.toFloat() to y.toFloat())
            }
        }

        // Scan left & right
        for (y in yStart..yEnd step yStep) {
            findFirstStrongEdgeX(grad, blurred, w, h, y, fromLeft = true, threshold = edgeThreshold, hasBrightPaper = hasBrightPaper, borderLuma = borderLuma)?.let { x ->
                leftPts.add(x.toFloat() to y.toFloat())
            }
            findFirstStrongEdgeX(grad, blurred, w, h, y, fromLeft = false, threshold = edgeThreshold, hasBrightPaper = hasBrightPaper, borderLuma = borderLuma)?.let { x ->
                rightPts.add(x.toFloat() to y.toFloat())
            }
        }

        if (topPts.size < 6 || bottomPts.size < 6 || leftPts.size < 6 || rightPts.size < 6) {
            return defaultFallback()
        }

        // 5. Fit lines y = mx + c (top/bottom) and x = my + c (left/right) with IRLS/trimmed outlier rejection
        val topLine = fitRobustLineYX(topPts) ?: return defaultFallback()
        val bottomLine = fitRobustLineYX(bottomPts) ?: return defaultFallback()
        val leftLine = fitRobustLineXY(leftPts) ?: return defaultFallback()
        val rightLine = fitRobustLineXY(rightPts) ?: return defaultFallback()

        val tl = intersectYXandXY(topLine, leftLine, w, h) ?: return defaultFallback()
        val tr = intersectYXandXY(topLine, rightLine, w, h) ?: return defaultFallback()
        val br = intersectYXandXY(bottomLine, rightLine, w, h) ?: return defaultFallback()
        val bl = intersectYXandXY(bottomLine, leftLine, w, h) ?: return defaultFallback()

        val candidate = DocumentCorners(tl, tr, br, bl)
        return if (isValidQuad(candidate)) candidate else defaultFallback()
    }

    private fun findFirstStrongEdgeY(
        grad: FloatArray,
        blurred: FloatArray,
        w: Int,
        h: Int,
        x: Int,
        fromTop: Boolean,
        threshold: Float,
        hasBrightPaper: Boolean,
        borderLuma: Float
    ): Int? {
        val maxDepth = (h * 0.45f).toInt()
        val range = if (fromTop) 3 until maxDepth else (h - 4) downTo (h - maxDepth)
        var bestY: Int? = null
        var bestScore = 0f
        for (y in range) {
            val mag = grad[y * w + x]
            if (mag >= threshold) {
                // If bright paper on darker desk, verify inward side is brighter
                val inwardY = if (fromTop) min(h - 3, y + 4) else max(2, y - 4)
                val inwardLuma = blurred[inwardY * w + x]
                val brightnessBonus = if (hasBrightPaper && inwardLuma > borderLuma + 14f) 1.35f else 1.0f
                val score = mag * brightnessBonus
                if (score > bestScore) {
                    bestScore = score
                    bestY = y
                    // Stop quickly on strong clean boundary
                    if (score > threshold * 1.45f) return y
                }
            }
        }
        return bestY
    }

    private fun findFirstStrongEdgeX(
        grad: FloatArray,
        blurred: FloatArray,
        w: Int,
        h: Int,
        y: Int,
        fromLeft: Boolean,
        threshold: Float,
        hasBrightPaper: Boolean,
        borderLuma: Float
    ): Int? {
        val maxDepth = (w * 0.45f).toInt()
        val range = if (fromLeft) 3 until maxDepth else (w - 4) downTo (w - maxDepth)
        var bestX: Int? = null
        var bestScore = 0f
        for (x in range) {
            val mag = grad[y * w + x]
            if (mag >= threshold) {
                val inwardX = if (fromLeft) min(w - 3, x + 4) else max(2, x - 4)
                val inwardLuma = blurred[y * w + inwardX]
                val brightnessBonus = if (hasBrightPaper && inwardLuma > borderLuma + 14f) 1.35f else 1.0f
                val score = mag * brightnessBonus
                if (score > bestScore) {
                    bestScore = score
                    bestX = x
                    if (score > threshold * 1.45f) return x
                }
            }
        }
        return bestX
    }

    private fun sampleRegionMean(
        arr: FloatArray,
        w: Int,
        h: Int,
        x0f: Float,
        x1f: Float,
        y0f: Float,
        y1f: Float
    ): Float {
        val x0 = (w * x0f).toInt().coerceIn(0, w - 1)
        val x1 = (w * x1f).toInt().coerceIn(x0 + 1, w)
        val y0 = (h * y0f).toInt().coerceIn(0, h - 1)
        val y1 = (h * y1f).toInt().coerceIn(y0 + 1, h)
        var sum = 0.0
        var n = 0
        for (y in y0 until y1 step 2) {
            val row = y * w
            for (x in x0 until x1 step 2) {
                sum += arr[row + x]
                n++
            }
        }
        return if (n > 0) (sum / n).toFloat() else 128f
    }

    // Line: y = m*x + b
    private data class LineCoeff(val m: Float, val b: Float)

    private fun fitRobustLineYX(points: List<Pair<Float, Float>>): LineCoeff? {
        var current = points
        repeat(3) {
            val fit = ols(current) ?: return null
            val residuals = current.map { (x, y) -> abs(y - (fit.m * x + fit.b)) }
            val sorted = residuals.sorted()
            val median = sorted[sorted.size / 2]
            val cutoff = max(4.5f, median * 2.0f)
            val filtered = current.filterIndexed { i, _ -> residuals[i] <= cutoff }
            if (filtered.size >= 4) current = filtered
        }
        return ols(current)
    }

    private fun fitRobustLineXY(points: List<Pair<Float, Float>>): LineCoeff? {
        // Swap (x, y) -> (y, x) so x = m*y + b
        val swapped = points.map { (x, y) -> y to x }
        return fitRobustLineYX(swapped)
    }

    private fun ols(pts: List<Pair<Float, Float>>): LineCoeff? {
        if (pts.size < 2) return null
        var sumX = 0.0
        var sumY = 0.0
        var sumXX = 0.0
        var sumXY = 0.0
        for ((x, y) in pts) {
            sumX += x
            sumY += y
            sumXX += x * x
            sumXY += x * y
        }
        val n = pts.size.toDouble()
        val denom = n * sumXX - sumX * sumX
        if (abs(denom) < 1e-4) return null
        val m = ((n * sumXY - sumX * sumY) / denom).toFloat()
        val b = ((sumY - m * sumX) / n).toFloat()
        return LineCoeff(m, b)
    }

    private fun intersectYXandXY(
        yxLine: LineCoeff,
        xyLine: LineCoeff,
        w: Int,
        h: Int
    ): NormPoint? {
        // y = m1*x + b1, x = m2*y + b2 => y = m1*(m2*y + b2) + b1 => y*(1 - m1*m2) = m1*b2 + b1
        val denom = 1f - yxLine.m * xyLine.m
        if (abs(denom) < 0.15f) return null
        val y = (yxLine.m * xyLine.b + yxLine.b) / denom
        val x = xyLine.m * y + xyLine.b
        val nx = (x / w.toFloat()).coerceIn(0.01f, 0.99f)
        val ny = (y / h.toFloat()).coerceIn(0.01f, 0.99f)
        return NormPoint(nx, ny)
    }

    private fun isValidQuad(c: DocumentCorners): Boolean {
        val pts = c.asList()
        // Ordering checks: TL left of TR, BL left of BR, TL above BL, TR above BR
        if (c.topRight.x - c.topLeft.x < 0.22f) return false
        if (c.bottomRight.x - c.bottomLeft.x < 0.22f) return false
        if (c.bottomLeft.y - c.topLeft.y < 0.22f) return false
        if (c.bottomRight.y - c.topRight.y < 0.22f) return false

        // Shoelace area (normalized [0..1])
        var area = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            area += (a.x * b.y - b.x * a.y)
        }
        area = abs(area) * 0.5f
        if (area < 0.16f || area > 0.98f) return false

        // Minimum edge length
        val edges = listOf(
            hypot(c.topRight.x - c.topLeft.x, c.topRight.y - c.topLeft.y),
            hypot(c.bottomRight.x - c.topRight.x, c.bottomRight.y - c.topRight.y),
            hypot(c.bottomLeft.x - c.bottomRight.x, c.bottomLeft.y - c.bottomRight.y),
            hypot(c.topLeft.x - c.bottomLeft.x, c.topLeft.y - c.bottomLeft.y)
        )
        return edges.all { it >= 0.2f }
    }

    private fun defaultFallback(): DocumentCorners = DocumentCorners(
        topLeft = NormPoint(0.08f, 0.08f),
        topRight = NormPoint(0.92f, 0.08f),
        bottomRight = NormPoint(0.92f, 0.92f),
        bottomLeft = NormPoint(0.08f, 0.92f)
    )
}
