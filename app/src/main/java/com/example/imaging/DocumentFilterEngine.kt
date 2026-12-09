package com.example.imaging

import android.graphics.Bitmap
import com.example.model.FilterMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * High-speed document image enhancement filters.
 * Magic Color & Grayscale use local paper-illumination normalization (morphological background division)
 * to completely remove shadows and uneven lighting while keeping text crisp and stamps vivid.
 */
object DocumentFilterEngine {

    private val magicToneLut: IntArray = IntArray(256) { v ->
        val x = v / 255f
        when {
            v >= 224 -> {
                // Smoothly ease near-white paper into clean bright white without hard-threshold blotches
                val t = (v - 224) / 31f
                val smooth = t * t * (3f - 2f * t)
                (238 + smooth * 17f).toInt().coerceIn(0, 255)
            }
            else -> {
                // Crisp ink curve: deepen dark text and clear mid-tone noise smoothly
                val gamma = x.pow(1.22f)
                val stretched = ((gamma - 0.10f) / 0.78f).coerceIn(0f, 1f)
                (stretched * 238f).toInt().coerceIn(0, 255)
            }
        }
    }

    fun applyFilter(source: Bitmap, mode: FilterMode): Bitmap {
        if (mode == FilterMode.ORIGINAL) return source.copy(Bitmap.Config.ARGB_8888, false)

        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        when (mode) {
            FilterMode.ORIGINAL -> Unit
            FilterMode.MAGIC_COLOR -> applyMagicColor(pixels, w, h)
            FilterMode.BW -> applyAdaptiveBw(pixels, w, h)
            FilterMode.GRAYSCALE -> applyCleanGrayscale(pixels, w, h)
            FilterMode.LIGHTEN -> applyLighten(pixels)
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Local background-illumination normalization (CamScanner-style Magic Color):
     * 1. Estimate smooth local paper RGB envelope on a 1/8 downscaled grid via separable max + box blur.
     * 2. Divide every pixel by its local paper envelope (eliminates shadows & yellow bulb tint).
     * 3. Apply smooth paper-white + dark-ink LUT and gently boost colorful ink/stamps.
     */
    private fun applyMagicColor(pixels: IntArray, w: Int, h: Int) {
        val (bgR, bgG, bgB, gw, gh, step) = estimatePaperEnvelope(pixels, w, h)
        val lut = magicToneLut

        for (y in 0 until h) {
            val fy = (y.toFloat() / step).coerceIn(0f, (gh - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(gh - 1, y0 + 1)
            val wy = fy - y0
            val wy0 = 1f - wy
            val rowOff = y * w
            val bgRow0 = y0 * gw
            val bgRow1 = y1 * gw

            for (x in 0 until w) {
                val fx = (x.toFloat() / step).coerceIn(0f, (gw - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(gw - 1, x0 + 1)
                val wx = fx - x0
                val wx0 = 1f - wx

                val i00 = bgRow0 + x0
                val i10 = bgRow0 + x1
                val i01 = bgRow1 + x0
                val i11 = bgRow1 + x1

                val w00 = wx0 * wy0
                val w10 = wx * wy0
                val w01 = wx0 * wy
                val w11 = wx * wy

                val localR = max(48f, bgR[i00] * w00 + bgR[i10] * w10 + bgR[i01] * w01 + bgR[i11] * w11)
                val localG = max(48f, bgG[i00] * w00 + bgG[i10] * w10 + bgG[i01] * w01 + bgG[i11] * w11)
                val localB = max(48f, bgB[i00] * w00 + bgB[i10] * w10 + bgB[i01] * w01 + bgB[i11] * w11)

                val idx = rowOff + x
                val c = pixels[idx]
                val r0 = (c shr 16) and 0xFF
                val g0 = (c shr 8) and 0xFF
                val b0 = c and 0xFF

                val nr = min(255, ((r0 * 255f) / localR).toInt())
                val ng = min(255, ((g0 * 255f) / localG).toInt())
                val nb = min(255, ((b0 * 255f) / localB).toInt())

                var r = lut[nr]
                var g = lut[ng]
                var b = lut[nb]

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val chroma = maxC - minC
                if (chroma > 14) {
                    val luma = (77 * r + 150 * g + 29 * b) shr 8
                    val boost = 1f + 0.28f * min(1f, (chroma - 14) / 36f)
                    r = (luma + (r - luma) * boost).toInt().coerceIn(0, 255)
                    g = (luma + (g - luma) * boost).toInt().coerceIn(0, 255)
                    b = (luma + (b - luma) * boost).toInt().coerceIn(0, 255)
                }

                pixels[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private data class PaperEnvelope(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val gw: Int,
        val gh: Int,
        val step: Int
    )

    private fun estimatePaperEnvelope(pixels: IntArray, w: Int, h: Int): PaperEnvelope {
        val step = max(6, min(w, h) / 140)
        val gw = max(4, (w + step - 1) / step)
        val gh = max(4, (h + step - 1) / step)
        val size = gw * gh

        val cellR = FloatArray(size)
        val cellG = FloatArray(size)
        val cellB = FloatArray(size)

        // Pick brightest pixel per cell (ignores thin dark text ink while capturing paper color/lighting)
        for (gy in 0 until gh) {
            val py0 = gy * step
            val py1 = min(h, py0 + step)
            for (gx in 0 until gw) {
                val px0 = gx * step
                val px1 = min(w, px0 + step)
                var bestLuma = -1
                var bestR = 200
                var bestG = 200
                var bestB = 200
                var y = py0
                while (y < py1) {
                    val row = y * w
                    var x = px0
                    while (x < px1) {
                        val c = pixels[row + x]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val luma = r + (g shl 1) + b
                        if (luma > bestLuma) {
                            bestLuma = luma
                            bestR = r
                            bestG = g
                            bestB = b
                        }
                        x += 2
                    }
                    y += 2
                }
                val gi = gy * gw + gx
                cellR[gi] = bestR.toFloat()
                cellG[gi] = bestG.toFloat()
                cellB[gi] = bestB.toFloat()
            }
        }

        // Separable 1D morphological max filter (spans larger dark blocks/logos) + box smooth
        val maxRadius = max(5, min(gw, gh) / 14)
        dilateMaxSeparable(cellR, gw, gh, maxRadius)
        dilateMaxSeparable(cellG, gw, gh, maxRadius)
        dilateMaxSeparable(cellB, gw, gh, maxRadius)

        val blurRadius = max(3, maxRadius / 2)
        boxBlurSeparable(cellR, gw, gh, blurRadius)
        boxBlurSeparable(cellG, gw, gh, blurRadius)
        boxBlurSeparable(cellB, gw, gh, blurRadius)

        return PaperEnvelope(cellR, cellG, cellB, gw, gh, step)
    }

    private fun dilateMaxSeparable(data: FloatArray, w: Int, h: Int, radius: Int) {
        val temp = FloatArray(data.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                var m = 0f
                for (kx in x0..x1) {
                    val v = data[row + kx]
                    if (v > m) m = v
                }
                temp[row + x] = m
            }
        }
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val row = y * w
            for (x in 0 until w) {
                var m = 0f
                for (ky in y0..y1) {
                    val v = temp[ky * w + x]
                    if (v > m) m = v
                }
                data[row + x] = m
            }
        }
    }

    private fun boxBlurSeparable(data: FloatArray, w: Int, h: Int, radius: Int) {
        val temp = FloatArray(data.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                var sum = 0f
                for (kx in x0..x1) sum += data[row + kx]
                temp[row + x] = sum / (x1 - x0 + 1)
            }
        }
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val count = (y1 - y0 + 1).toFloat()
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f
                for (ky in y0..y1) sum += temp[ky * w + x]
                data[row + x] = sum / count
            }
        }
    }

    /**
     * Integral-image local adaptive threshold (Bradley-Roth) with anti-aliased edge smoothing
     * for razor-sharp B&W documents even under uneven lighting or shadows.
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

        val radius = max(12, min(w, h) / 28)

        for (y in 0 until h) {
            val y1 = max(0, y - radius)
            val y2 = min(h - 1, y + radius)
            val yOff = y * w
            val iRow1 = y1 * (w + 1)
            val iRow2 = (y2 + 1) * (w + 1)
            val dy = y2 - y1 + 1

            for (x in 0 until w) {
                val x1 = max(0, x - radius)
                val x2 = min(w - 1, x + radius)
                val area = (x2 - x1 + 1) * dy

                val sum = integral[iRow2 + (x2 + 1)] -
                    integral[iRow1 + (x2 + 1)] -
                    integral[iRow2 + x1] +
                    integral[iRow1 + x1]

                val localMean = sum / area
                val v = luma[yOff + x]
                val thresh = (localMean * 88) / 100
                val out = when {
                    v >= thresh || v >= 218 -> 255
                    v < thresh - 14 -> 14
                    else -> {
                        val t = (v - (thresh - 14)) / 14f
                        (14 + t * 241f).toInt().coerceIn(14, 255)
                    }
                }
                pixels[yOff + x] = (0xFF shl 24) or (out shl 16) or (out shl 8) or out
            }
        }
    }

    private fun applyCleanGrayscale(pixels: IntArray, w: Int, h: Int) {
        applyMagicColor(pixels, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (77 * r + 150 * g + 29 * b) shr 8
            pixels[i] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
        }
    }

    private fun applyLighten(pixels: IntArray) {
        val lut = IntArray(256) { v ->
            val x = v / 255f
            (x.pow(0.72f) * 255f).toInt().coerceIn(0, 255)
        }
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = lut[(c shr 16) and 0xFF]
            val g = lut[(c shr 8) and 0xFF]
            val b = lut[c and 0xFF]
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
