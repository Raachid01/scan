package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * Manages high-resolution local page scans, PDF exports, and bounded Base64 encoding for cloud sync.
 */
class LocalFileStore(context: Context) {

    private val appContext = context.applicationContext

    fun getTempCaptureFile(): File {
        val dir = File(appContext.cacheDir, "captures").apply { mkdirs() }
        return File(dir, "capture_${System.currentTimeMillis()}.jpg")
    }

    fun getPageFile(userId: String, docId: String, pageId: String): File {
        val dir = File(appContext.filesDir, "scans/$userId/$docId").apply { mkdirs() }
        return File(dir, "$pageId.jpg")
    }

    fun getPdfFile(userId: String, docId: String, safeTitle: String): File {
        val dir = File(appContext.filesDir, "pdfs/$userId").apply { mkdirs() }
        val sanitized = safeTitle.replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF ]"), "_").trim().ifBlank { docId }
        return File(dir, "${sanitized}_${docId.take(6)}.pdf")
    }

    fun saveHighResPage(userId: String, docId: String, pageId: String, bitmap: Bitmap): File {
        val file = getPageFile(userId, docId, pageId)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        return file
    }

    fun loadLocalPageOrDecodeCloud(
        userId: String,
        docId: String,
        pageId: String,
        cloudBase64: String?
    ): Bitmap? {
        val localFile = getPageFile(userId, docId, pageId)
        if (localFile.exists()) {
            BitmapFactory.decodeFile(localFile.absolutePath)?.let { return it }
        }
        if (!cloudBase64.isNullOrBlank()) {
            val decoded = decodeBase64Bitmap(cloudBase64)
            if (decoded != null) {
                saveHighResPage(userId, docId, pageId, decoded)
                return decoded
            }
        }
        return null
    }

    fun deleteDocumentFiles(userId: String, docId: String) {
        File(appContext.filesDir, "scans/$userId/$docId").deleteRecursively()
        val pdfDir = File(appContext.filesDir, "pdfs/$userId")
        pdfDir.listFiles()?.filter { it.name.contains(docId.take(6)) }?.forEach { it.delete() }
    }

    fun encodeThumbnailBase64(bitmap: Bitmap): String {
        return encodeBoundedBase64(bitmap, maxSide = 260, maxChars = 110_000, initialQuality = 78)
    }

    fun encodeCloudPageBase64(bitmap: Bitmap): String {
        return encodeBoundedBase64(bitmap, maxSide = 1280, maxChars = 480_000, initialQuality = 82)
    }

    fun decodeBase64Bitmap(base64: String?): Bitmap? {
        if (base64.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeBoundedBase64(
        bitmap: Bitmap,
        maxSide: Int,
        maxChars: Int,
        initialQuality: Int
    ): String {
        val curMax = max(bitmap.width, bitmap.height)
        val scaled = if (curMax > maxSide) {
            val ratio = maxSide.toFloat() / curMax.toFloat()
            val nw = (bitmap.width * ratio).toInt().coerceAtLeast(32)
            val nh = (bitmap.height * ratio).toInt().coerceAtLeast(32)
            Bitmap.createScaledBitmap(bitmap, nw, nh, true)
        } else {
            bitmap
        }

        var quality = initialQuality
        var encoded = ""
        while (quality >= 35) {
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            if (encoded.length <= maxChars) break
            quality -= 12
        }

        if (scaled != bitmap) scaled.recycle()
        return if (encoded.length <= maxChars) encoded else encoded.take(maxChars)
    }
}
