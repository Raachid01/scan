package com.example.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.model.DocType
import com.example.model.PdfQuality
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Generates high-resolution multi-page A4 PDF documents and provides PdfRenderer previews.
 */
object PdfGenerator {

    fun generatePdf(
        pages: List<Bitmap>,
        outputFile: File,
        quality: PdfQuality = PdfQuality.HIGH,
        docType: DocType = DocType.DOCUMENT
    ): Result<File> {
        return try {
            require(pages.isNotEmpty()) { "No pages available for PDF export." }
            outputFile.parentFile?.mkdirs()

            // A4 aspect ratio (1 : 1.414) scaled according to quality
            val (pageW, pageH) = when (quality) {
                PdfQuality.HIGH -> 1654 to 2339
                PdfQuality.STANDARD -> 1240 to 1754
                PdfQuality.COMPACT -> 827 to 1169
            }

            val pdfDocument = PdfDocument()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            if (docType == DocType.ID_CARD && pages.size >= 2) {
                // Place pairs of ID card sides (front + back) onto A4 pages cleanly
                val chunks = pages.chunked(2)
                chunks.forEachIndexed { idx, pair ->
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                    val page = pdfDocument.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)

                    val margin = pageW * 0.12f
                    val slotW = pageW - margin * 2f
                    val slotH = (pageH - margin * 3f) * 0.42f

                    pair.forEachIndexed { slotIdx, bmp ->
                        val topOffset = if (slotIdx == 0) margin * 1.3f else margin * 2.0f + slotH
                        drawBitmapCentered(canvas, bmp, RectF(margin, topOffset, margin + slotW, topOffset + slotH), paint)
                    }
                    pdfDocument.finishPage(page)
                }
            } else {
                pages.forEachIndexed { idx, bmp ->
                    val isLandscape = bmp.width > bmp.height
                    val pw = if (isLandscape) pageH else pageW
                    val ph = if (isLandscape) pageW else pageH

                    val pageInfo = PdfDocument.PageInfo.Builder(pw, ph, idx + 1).create()
                    val page = pdfDocument.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)

                    val pad = pw * 0.025f
                    drawBitmapCentered(
                        canvas,
                        bmp,
                        RectF(pad, pad, pw - pad, ph - pad),
                        paint
                    )
                    pdfDocument.finishPage(page)
                }
            }

            FileOutputStream(outputFile).use { out ->
                pdfDocument.writeTo(out)
            }
            pdfDocument.close()
            Result.success(outputFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun drawBitmapCentered(
        canvas: Canvas,
        bmp: Bitmap,
        bounds: RectF,
        paint: Paint
    ) {
        val scale = min(bounds.width() / bmp.width.toFloat(), bounds.height() / bmp.height.toFloat())
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        val left = bounds.left + (bounds.width() - drawW) * 0.5f
        val top = bounds.top + (bounds.height() - drawH) * 0.5f
        canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), paint)
    }

    fun renderPdfPages(pdfFile: File, maxWidthPx: Int = 1400): List<Bitmap> {
        if (!pdfFile.exists()) return emptyList()
        val result = ArrayList<Bitmap>()
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            for (i in 0 until renderer.pageCount) {
                renderer.openPage(i).use { page ->
                    val scale = min(2.0f, maxWidthPx.toFloat() / page.width.toFloat())
                    val bw = (page.width * scale).toInt().coerceAtLeast(100)
                    val bh = (page.height * scale).toInt().coerceAtLeast(100)
                    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    result.add(bmp)
                }
            }
        } catch (_: Exception) {
            // Return whatever rendered safely
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
        return result
    }
}
