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
 * Combines directional RGB+Luminance gradients, outward-vs-inward strip contrast verification,
 * and 2-point RANSAC line fitting to reject desk clutter, shadows, and interior text lines.
 */
object DocumentEdgeDetector {

    private data class CandidatePt(val u: Float, val v: Float, val score: Float)
    private data class LineModel(val m: Float, val b: Float, val support: Float)

    fun detectCorners(bitmap: Bitmap): DocumentCorners {
        val targetMax = 220
        val scale = targetMax.toFloat() / max(bitmap.width, bitmap.height).toFloat()
        val w = max(40, (bitmap.width * min(1f, scale)).toInt())
        val h = max(40, (bitmap.height * min(1f, scale)).toInt())
        val small = if (w != bitmap.width || h != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }

        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small != bitmap) small.recycle()

        val n = w * h
        val rArr = FloatArray(n)
        val gArr = FloatArray(n)
        val bArr = FloatArray(n)
        val luma = FloatArray(n)

        for (i in 0 until n) {
            val c = pixels[i]
            val r = ((c shr 16) and 0xFF).toFloat()
            val g = ((c shr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            rArr[i] = r
            gArr[i] = g
            bArr[i] = b
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // Smooth luma (3x3 Gaussian) to suppress paper grain and sensor noise
        val smoothL = FloatArray(n)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                smoothL[i] = (
                    luma[i - w - 1] + 2f * luma[i - w] + luma[i - w + 1] +
                        2f * luma[i - 1] + 4f * luma[i] + 2f * luma[i + 1] +
                        luma[i + w - 1] + 2f * luma[i + w] + luma[i + w + 1]
                    ) * 0.0625f
            }
        }

        // Directional RGB + Luma edge strength:
        // gradY responds strongly to horizontal borders (top/bottom edges)
        // gradX responds strongly to vertical borders (left/right edges)
        val gradX = FloatArray(n)
        val gradY = FloatArray(n)

        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val i = row + x

                val gxL = (-smoothL[i - w - 1] + smoothL[i - w + 1] -
                    2f * smoothL[i - 1] + 2f * smoothL[i + 1] -
                    smoothL[i + w - 1] + smoothL[i + w + 1]) * 0.25f
                val gxR = (rArr[i + 1] - rArr[i - 1])
                val gxG = (gArr[i + 1] - gArr[i - 1])
                val gxB = (bArr[i + 1] - bArr[i - 1])
                val gxColor = sqrt(gxR * gxR + gxG * gxG + gxB * gxB) * 0.58f
                gradX[i] = max(abs(gxL), gxColor)

                val gyL = (-smoothL[i - w - 1] - 2f * smoothL[i - w] - smoothL[i - w + 1] +
                    smoothL[i + w - 1] + 2f * smoothL[i + w] + smoothL[i + w + 1]) * 0.25f
                val gyR = (rArr[i + w] - rArr[i - w])
                val gyG = (gArr[i + w] - gArr[i - w])
                val gyB = (bArr[i + w] - bArr[i - w])
                val gyColor = sqrt(gyR * gyR + gyG * gyG + gyB * gyB) * 0.58f
                gradY[i] = max(abs(gyL), gyColor)
            }
        }

        // Check whether center appears brighter than the outer margin (classic bright paper on desk)
        val centerLuma = sampleRegionMean(smoothL, w, h, 0.32f, 0.68f, 0.32f, 0.68f)
        val outerLuma = (
            sampleRegionMean(smoothL, w, h, 0.01f, 0.09f, 0.05f, 0.95f) +
                sampleRegionMean(smoothL, w, h, 0.91f, 0.99f, 0.05f, 0.95f) +
                sampleRegionMean(smoothL, w, h, 0.05f, 0.95f, 0.01f, 0.09f) +
                sampleRegionMean(smoothL, w, h, 0.05f, 0.95f, 0.91f, 0.99f)
            ) * 0.25f
        val paperIsBrighter = centerLuma - outerLuma > 14f

        val topCandidates = collectVerticalScanCandidates(
            grad = gradY, rArr = rArr, gArr = gArr, bArr = bArr, luma = smoothL,
            w = w, h = h, fromTop = true, paperIsBrighter = paperIsBrighter
        )
        val bottomCandidates = collectVerticalScanCandidates(
            grad = gradY, rArr = rArr, gArr = gArr, bArr = bArr, luma = smoothL,
            w = w, h = h, fromTop = false, paperIsBrighter = paperIsBrighter
        )
        val leftCandidates = collectHorizontalScanCandidates(
            grad = gradX, rArr = rArr, gArr = gArr, bArr = bArr, luma = smoothL,
            w = w, h = h, fromLeft = true, paperIsBrighter = paperIsBrighter
        )
        val rightCandidates = collectHorizontalScanCandidates(
            grad = gradX, rArr = rArr, gArr = gArr, bArr = bArr, luma = smoothL,
            w = w, h = h, fromLeft = false, paperIsBrighter = paperIsBrighter
        )

        val topLine = fitRansacLine(topCandidates, maxSlope = 0.42f, inlierDist = 3.2f)
        val bottomLine = fitRansacLine(bottomCandidates, maxSlope = 0.42f, inlierDist = 3.2f)
        val leftLine = fitRansacLine(leftCandidates, maxSlope = 0.42f, inlierDist = 3.2f)
        val rightLine = fitRansacLine(rightCandidates, maxSlope = 0.42f, inlierDist = 3.2f)

        if (topLine == null || bottomLine == null || leftLine == null || rightLine == null) {
            return defaultFallback()
        }

        val tl = intersectYXandXY(topLine, leftLine, w, h) ?: return defaultFallback()
        val tr = intersectYXandXY(topLine, rightLine, w, h) ?: return defaultFallback()
        val br = intersectYXandXY(bottomLine, rightLine, w, h) ?: return defaultFallback()
        val bl = intersectYXandXY(bottomLine, leftLine, w, h) ?: return defaultFallback()

        val candidate = DocumentCorners(tl, tr, br, bl)
        return if (isValidQuad(candidate)) candidate else defaultFallback()
    }

    /**
     * Scans vertical columns (x = 12%..88%) inward from top or bottom.
     * Scores peaks using directional gradient * 8px strip step-contrast so printed text lines
     * inside the paper (bright on both sides) get suppressed while true paper boundaries dominate.
     */
    private fun collectVerticalScanCandidates(
        grad: FloatArray,
        rArr: FloatArray,
        gArr: FloatArray,
        bArr: FloatArray,
        luma: FloatArray,
        w: Int,
        h: Int,
        fromTop: Boolean,
        paperIsBrighter: Boolean
    ): List<CandidatePt> {
        val result = ArrayList<CandidatePt>(96)
        val xStart = (w * 0.12f).toInt()
        val xEnd = (w * 0.88f).toInt()
        val step = max(1, (xEnd - xStart) / 44)
        val maxDepth = (h * 0.42f).toInt()
        val strip = 7

        for (x in xStart..xEnd step step) {
            var best1Y = -1
            var best1Score = 0f
            var best2Y = -1
            var best2Score = 0f

            val yStart = if (fromTop) 3 else h - 4
            val yLimit = if (fromTop) maxDepth else h - 1 - maxDepth
            val dir = if (fromTop) 1 else -1

            var y = yStart
            while ((fromTop && y < yLimit) || (!fromTop && y > yLimit)) {
                val g = grad[y * w + x]
                if (g >= 10f) {
                    // Local peak check along scan direction
                    val gPrev = grad[(y - dir) * w + x]
                    val gNext = grad[(y + dir) * w + x]
                    if (g >= gPrev && g >= gNext) {
                        val stepContrast = stripColorStepY(rArr, gArr, bArr, luma, w, h, x, y, dir, strip, paperIsBrighter)
                        if (stepContrast >= 11f) {
                            val depthRatio = abs(y - yStart).toFloat() / max(1, maxDepth)
                            val outerBias = 1.08f - 0.20f * depthRatio
                            val score = g * (0.35f + stepContrast / 28f) * outerBias
                            if (score > best1Score) {
                                if (abs(y - best1Y) > 6) {
                                    best2Score = best1Score
                                    best2Y = best1Y
                                }
                                best1Score = score
                                best1Y = y
                            } else if (score > best2Score && abs(y - best1Y) > 6) {
                                best2Score = score
                                best2Y = y
                            }
                        }
                    }
                }
                y += dir
            }

            if (best1Y >= 0 && best1Score > 14f) {
                result.add(CandidatePt(x.toFloat(), best1Y.toFloat(), best1Score))
            }
            if (best2Y >= 0 && best2Score > best1Score * 0.55f && best2Score > 16f) {
                result.add(CandidatePt(x.toFloat(), best2Y.toFloat(), best2Score * 0.85f))
            }
        }
        return result
    }

    /**
     * Scans horizontal rows (y = 12%..88%) inward from left or right.
     * Note: CandidatePt stores (u = y, v = x) so fitRansacLine fits x = m*y + b symmetrically.
     */
    private fun collectHorizontalScanCandidates(
        grad: FloatArray,
        rArr: FloatArray,
        gArr: FloatArray,
        bArr: FloatArray,
        luma: FloatArray,
        w: Int,
        h: Int,
        fromLeft: Boolean,
        paperIsBrighter: Boolean
    ): List<CandidatePt> {
        val result = ArrayList<CandidatePt>(96)
        val yStart = (h * 0.12f).toInt()
        val yEnd = (h * 0.88f).toInt()
        val step = max(1, (yEnd - yStart) / 44)
        val maxDepth = (w * 0.42f).toInt()
        val strip = 7

        for (y in yStart..yEnd step step) {
            var best1X = -1
            var best1Score = 0f
            var best2X = -1
            var best2Score = 0f

            val xStart = if (fromLeft) 3 else w - 4
            val xLimit = if (fromLeft) maxDepth else w - 1 - maxDepth
            val dir = if (fromLeft) 1 else -1

            var x = xStart
            while ((fromLeft && x < xLimit) || (!fromLeft && x > xLimit)) {
                val g = grad[y * w + x]
                if (g >= 10f) {
                    val gPrev = grad[y * w + (x - dir)]
                    val gNext = grad[y * w + (x + dir)]
                    if (g >= gPrev && g >= gNext) {
                        val stepContrast = stripColorStepX(rArr, gArr, bArr, luma, w, h, x, y, dir, strip, paperIsBrighter)
                        if (stepContrast >= 11f) {
                            val depthRatio = abs(x - xStart).toFloat() / max(1, maxDepth)
                            val outerBias = 1.08f - 0.20f * depthRatio
                            val score = g * (0.35f + stepContrast / 28f) * outerBias
                            if (score > best1Score) {
                                if (abs(x - best1X) > 6) {
                                    best2Score = best1Score
                                    best2X = best1X
                                }
                                best1Score = score
                                best1X = x
                            } else if (score > best2Score && abs(x - best1X) > 6) {
                                best2Score = score
                                best2X = x
                            }
                        }
                    }
                }
                x += dir
            }

            if (best1X >= 0 && best1Score > 14f) {
                result.add(CandidatePt(y.toFloat(), best1X.toFloat(), best1Score))
            }
            if (best2X >= 0 && best2Score > best1Score * 0.55f && best2Score > 16f) {
                result.add(CandidatePt(y.toFloat(), best2X.toFloat(), best2Score * 0.85f))
            }
        }
        return result
    }

    private fun stripColorStepY(
        rArr: FloatArray, gArr: FloatArray, bArr: FloatArray, luma: FloatArray,
        w: Int, h: Int, x: Int, y: Int, inwardDir: Int, strip: Int, paperIsBrighter: Boolean
    ): Float {
        var outR = 0f; var outG = 0f; var outB = 0f; var outL = 0f; var outN = 0
        var inR = 0f; var inG = 0f; var inB = 0f; var inL = 0f; var inN = 0
        for (k in 2..strip) {
            val oy = y - inwardDir * k
            if (oy in 0 until h) {
                val idx = oy * w + x
                outR += rArr[idx]; outG += gArr[idx]; outB += bArr[idx]; outL += luma[idx]; outN++
            }
            val iy = y + inwardDir * k
            if (iy in 0 until h) {
                val idx = iy * w + x
                inR += rArr[idx]; inG += gArr[idx]; inB += bArr[idx]; inL += luma[idx]; inN++
            }
        }
        if (outN == 0 || inN == 0) return 0f
        val dR = inR / inN - outR / outN
        val dG = inG / inN - outG / outN
        val dB = inB / inN - outB / outN
        val colorDist = sqrt(dR * dR + dG * dG + dB * dB) * 0.58f
        val lumaStep = inL / inN - outL / outN
        return if (paperIsBrighter) {
            if (lumaStep > 6f) colorDist * 1.35f else colorDist * 0.45f
        } else {
            colorDist
        }
    }

    private fun stripColorStepX(
        rArr: FloatArray, gArr: FloatArray, bArr: FloatArray, luma: FloatArray,
        w: Int, h: Int, x: Int, y: Int, inwardDir: Int, strip: Int, paperIsBrighter: Boolean
    ): Float {
        var outR = 0f; var outG = 0f; var outB = 0f; var outL = 0f; var outN = 0
        var inR = 0f; var inG = 0f; var inB = 0f; var inL = 0f; var inN = 0
        val row = y * w
        for (k in 2..strip) {
            val ox = x - inwardDir * k
            if (ox in 0 until w) {
                val idx = row + ox
                outR += rArr[idx]; outG += gArr[idx]; outB += bArr[idx]; outL += luma[idx]; outN++
            }
            val ix = x + inwardDir * k
            if (ix in 0 until w) {
                val idx = row + ix
                inR += rArr[idx]; inG += gArr[idx]; inB += bArr[idx]; inL += luma[idx]; inN++
            }
        }
        if (outN == 0 || inN == 0) return 0f
        val dR = inR / inN - outR / outN
        val dG = inG / inN - outG / outN
        val dB = inB / inN - outB / outN
        val colorDist = sqrt(dR * dR + dG * dG + dB * dB) * 0.58f
        val lumaStep = inL / inN - outL / outN
        return if (paperIsBrighter) {
            if (lumaStep > 6f) colorDist * 1.35f else colorDist * 0.45f
        } else {
            colorDist
        }
    }

    /**
     * Deterministic 2-point RANSAC over candidate points (u, v) fitting v = m * u + b,
     * followed by weighted least-squares refinement over all inliers.
     */
    private fun fitRansacLine(
        pts: List<CandidatePt>,
        maxSlope: Float,
        inlierDist: Float
    ): LineModel? {
        if (pts.size < 6) return null

        val sortedByU = pts.sortedBy { it.u }
        // Pick up to 16 strong seed points well-distributed along U
        val seeds = ArrayList<CandidatePt>()
        val stride = max(1, sortedByU.size / 18)
        var i = 0
        while (i < sortedByU.size) {
            val chunkEnd = min(sortedByU.size, i + stride)
            var bestInChunk = sortedByU[i]
            for (k in i until chunkEnd) {
                if (sortedByU[k].score > bestInChunk.score) bestInChunk = sortedByU[k]
            }
            seeds.add(bestInChunk)
            i += stride
        }
        if (seeds.size < 2) return null

        var bestModel: LineModel? = null
        var bestSupport = -1f

        for (aIdx in 0 until seeds.size - 1) {
            val a = seeds[aIdx]
            for (bIdx in aIdx + 1 until seeds.size) {
                val b = seeds[bIdx]
                val du = b.u - a.u
                if (abs(du) < 12f) continue
                val m = (b.v - a.v) / du
                if (abs(m) > maxSlope) continue
                val intercept = a.v - m * a.u

                var support = 0f
                var inlierCount = 0
                val normDenom = sqrt(1f + m * m)
                for (p in pts) {
                    val perpDist = abs(p.v - (m * p.u + intercept)) / normDenom
                    if (perpDist <= inlierDist) {
                        support += p.score * (1f - 0.35f * (perpDist / inlierDist))
                        inlierCount++
                    }
                }
                if (inlierCount >= 6 && support > bestSupport) {
                    bestSupport = support
                    bestModel = LineModel(m, intercept, support)
                }
            }
        }

        val initial = bestModel ?: return null
        val normDenom = sqrt(1f + initial.m * initial.m)
        val inliers = pts.filter { p ->
            abs(p.v - (initial.m * p.u + initial.b)) / normDenom <= inlierDist
        }
        return weightedLeastSquares(inliers, initial.support) ?: initial
    }

    private fun weightedLeastSquares(pts: List<CandidatePt>, support: Float): LineModel? {
        if (pts.size < 2) return null
        var sw = 0.0
        var swu = 0.0
        var swv = 0.0
        var swuu = 0.0
        var swuv = 0.0
        for (p in pts) {
            val w = p.score.toDouble()
            sw += w
            swu += w * p.u
            swv += w * p.v
            swuu += w * p.u * p.u
            swuv += w * p.u * p.v
        }
        val denom = sw * swuu - swu * swu
        if (abs(denom) < 1e-4) return null
        val m = ((sw * swuv - swu * swv) / denom).toFloat()
        val b = ((swv - m * swu) / sw).toFloat()
        return LineModel(m, b, support)
    }

    private fun intersectYXandXY(
        yxLine: LineModel,
        xyLine: LineModel,
        w: Int,
        h: Int
    ): NormPoint? {
        val denom = 1f - yxLine.m * xyLine.m
        if (abs(denom) < 0.20f) return null
        val y = (yxLine.m * xyLine.b + yxLine.b) / denom
        val x = xyLine.m * y + xyLine.b
        val nx = (x / w.toFloat()).coerceIn(0.01f, 0.99f)
        val ny = (y / h.toFloat()).coerceIn(0.01f, 0.99f)
        return NormPoint(nx, ny)
    }

    private fun isValidQuad(c: DocumentCorners): Boolean {
        val pts = c.asList()
        if (c.topRight.x - c.topLeft.x < 0.20f) return false
        if (c.bottomRight.x - c.bottomLeft.x < 0.20f) return false
        if (c.bottomLeft.y - c.topLeft.y < 0.20f) return false
        if (c.bottomRight.y - c.topRight.y < 0.20f) return false

        // Convexity & area check
        var sign = 0
        var area = 0f
        for (i in 0 until 4) {
            val p0 = pts[i]
            val p1 = pts[(i + 1) % 4]
            val p2 = pts[(i + 2) % 4]
            val dx1 = p1.x - p0.x
            val dy1 = p1.y - p0.y
            val dx2 = p2.x - p1.x
            val dy2 = p2.y - p1.y
            val cross = dx1 * dy2 - dy1 * dx2
            val s = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
            if (s == 0) return false
            if (sign == 0) sign = s else if (sign != s) return false

            // Corner angle cosine guard (~50..130 deg)
            val len1 = hypot(dx1, dy1)
            val len2 = hypot(dx2, dy2)
            if (len1 < 0.18f || len2 < 0.18f) return false
            val dotCos = (dx1 * dx2 + dy1 * dy2) / (len1 * len2)
            if (abs(dotCos) > 0.65f) return false

            area += (p0.x * p1.y - p1.x * p0.y)
        }
        area = abs(area) * 0.5f
        return area in 0.14f..0.985f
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

    private fun defaultFallback(): DocumentCorners = DocumentCorners(
        topLeft = NormPoint(0.05f, 0.05f),
        topRight = NormPoint(0.95f, 0.05f),
        bottomRight = NormPoint(0.95f, 0.95f),
        bottomLeft = NormPoint(0.05f, 0.95f)
    )
}
