package com.example.imaging

import android.graphics.Bitmap
import com.example.model.FilterMode
import kotlin.math.max
import kotlin.math.min

/**
 * High-speed document image enhancement filters matching CamScanner presets.
 */
object DocumentFilterEngine {

    fun applyFilter(source: Bitmap, mode: FilterMode): Bitmap {
        if (mode == FilterMode.ORIGINAL) return source.copy(Bitmap.Config.ARGB_8888, false)

        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        when (mode) {
            FilterMode.ORIGINAL -> Unit
            FilterMode.MAGIC_COLOR -> applyMagicColor(pixels)
            FilterMode.BW -> applyAdaptiveBw(pixels, w, h)
            FilterMode.GRAYSCALE -> applyGrayscale(pixels)
            FilterMode.LIGHTEN -> applyLighten(pixels)
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyMagicColor(pixels: IntArray) {
        // Sample 92nd percentile brightness to normalize white paper background
        val hist = IntArray(256)
        val step = max(1, pixels.size / 12000)
        var samples = 0
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val luma = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
            hist[luma]++
            samples++
            i += step
        }
        var acc = 0
        var whitePoint = 230
        val targetCount = (samples * 0.90f).toInt()
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= targetCount) {
                whitePoint = max(145, v)
                break
            }
        }

        var blackPoint = 25
        acc = 0
        val darkTarget = (samples * 0.05f).toInt()
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= darkTarget) {
                blackPoint = min(90, v)
                break
            }
        }

        val range = max(40f, (whitePoint - blackPoint).toFloat())
        val gain = 255f / range

        for (idx in pixels.indices) {
            val c = pixels[idx]
            val r0 = (c shr 16) and 0xFF
            val g0 = (c shr 8) and 0xFF
            val b0 = c and 0xFF

            // Contrast stretch relative to paper black/white points
            var r = ((r0 - blackPoint) * gain).toInt().coerceIn(0, 255)
            var g = ((g0 - blackPoint) * gain).toInt().coerceIn(0, 255)
            var b = ((b0 - blackPoint) * gain).toInt().coerceIn(0, 255)

            // Clean near-white paper pixels & boost ink/stamp saturation slightly
            val luma = (77 * r + 150 * g + 29 * b) shr 8
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val chroma = maxC - minC

            if (luma > 205 && chroma < 28) {
                r = 252
                g = 252
                b = 252
            } else if (chroma > 22) {
                // Vivid color preservation for stamps/signatures/photos
                r = (luma + ((r - luma) * 1.24f)).toInt().coerceIn(0, 255)
                g = (luma + ((g - luma) * 1.24f)).toInt().coerceIn(0, 255)
                b = (luma + ((b - luma) * 1.24f)).toInt().coerceIn(0, 255)
            }

            pixels[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /**
     * Integral-image local adaptive threshold (Bradley-Roth) for ultra-crisp B&W documents
     * even under uneven lighting or shadows.
     */
    private fun applyAdaptiveBw(pixels: IntArray, w: Int, h: Int) {
        val luma = IntArray(w * h)
        val integral = LongArray((w + 1) * (h + 1))

        for (y in 0 until h) {
            var rowSum = 0L
            val yOffset = y * w
            val intRow = (y + 1) * (w + 1)
            val prevIntRow = y * (w + 1)
            for (x in 0 until w) {
                val c = pixels[yOffset + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val yVal = (77 * r + 150 * g + 29 * b) shr 8
                luma[yOffset + x] = yVal
                rowSum += yVal
                integral[intRow + x + 1] = integral[prevIntRow + x + 1] + rowSum
            }
        }

        val radius = max(10, min(w, h) / 24)
        val tFactor = 0.88f

        for (y in 0 until h) {
            val y1 = max(0, y - radius)
            val y2 = min(h - 1, y + radius)
            val yOff = y * w
            for (x in 0 until w) {
                val x1 = max(0, x - radius)
                val x2 = min(w - 1, x + radius)
                val area = (x2 - x1 + 1) * (y2 - y1 + 1)

                val sum = integral[(y2 + 1) * (w + 1) + (x2 + 1)] -
                    integral[y1 * (w + 1) + (x2 + 1)] -
                    integral[(y2 + 1) * (w + 1) + x1] +
                    integral[y1 * (w + 1) + x1]

                val localMean = sum.toFloat() / area.toFloat()
                val v = luma[yOff + x]
                val out = if (v < localMean * tFactor && v < 215) 18 else 255
                pixels[yOff + x] = (0xFF shl 24) or (out shl 16) or (out shl 8) or out
            }
        }
    }

    private fun applyGrayscale(pixels: IntArray) {
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (77 * r + 150 * g + 29 * b) shr 8
            val contrasted = ((y - 128) * 1.25f + 136f).toInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (contrasted shl 16) or (contrasted shl 8) or contrasted
        }
    }

    private fun applyLighten(pixels: IntArray) {
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (((c shr 16) and 0xFF) * 1.15f + 24f).toInt().coerceIn(0, 255)
            val g = (((c shr 8) and 0xFF) * 1.15f + 24f).toInt().coerceIn(0, 255)
            val b = ((c and 0xFF) * 1.15f + 24f).toInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
