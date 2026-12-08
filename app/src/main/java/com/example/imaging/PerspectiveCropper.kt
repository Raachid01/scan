package com.example.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.example.model.DocumentCorners
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * High-quality perspective rectifier using Matrix.setPolyToPoly.
 */
object PerspectiveCropper {

    fun warpAndCrop(
        source: Bitmap,
        corners: DocumentCorners,
        rotationDegrees: Int = 0,
        maxOutputDim: Int = 2480
    ): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()

        val tlX = corners.topLeft.x * w
        val tlY = corners.topLeft.y * h
        val trX = corners.topRight.x * w
        val trY = corners.topRight.y * h
        val brX = corners.bottomRight.x * w
        val brY = corners.bottomRight.y * h
        val blX = corners.bottomLeft.x * w
        val blY = corners.bottomLeft.y * h

        val topWidth = hypot(trX - tlX, trY - tlY)
        val bottomWidth = hypot(brX - blX, brY - blY)
        val leftHeight = hypot(blX - tlX, blY - tlY)
        val rightHeight = hypot(brX - trX, brY - trY)

        var outW = max(topWidth, bottomWidth).coerceAtLeast(100f)
        var outH = max(leftHeight, rightHeight).coerceAtLeast(100f)

        val maxDim = max(outW, outH)
        if (maxDim > maxOutputDim) {
            val scale = maxOutputDim.toFloat() / maxDim
            outW *= scale
            outH *= scale
        }

        val targetW = outW.roundToInt().coerceAtLeast(64)
        val targetH = outH.roundToInt().coerceAtLeast(64)

        val srcPoly = floatArrayOf(
            tlX, tlY,
            trX, trY,
            brX, brY,
            blX, blY
        )
        val dstPoly = floatArrayOf(
            0f, 0f,
            targetW.toFloat(), 0f,
            targetW.toFloat(), targetH.toFloat(),
            0f, targetH.toFloat()
        )

        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(srcPoly, 0, dstPoly, 0, 4)

        val output = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        if (ok) {
            canvas.drawBitmap(source, matrix, paint)
        } else {
            canvas.drawBitmap(
                Bitmap.createScaledBitmap(source, targetW, targetH, true),
                0f,
                0f,
                paint
            )
        }

        val normRot = ((rotationDegrees % 360) + 360) % 360
        if (normRot == 0) return output

        val rotMatrix = Matrix().apply { postRotate(normRot.toFloat()) }
        val rotated = Bitmap.createBitmap(output, 0, 0, output.width, output.height, rotMatrix, true)
        if (rotated != output) output.recycle()
        return rotated
    }

    fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val normRot = ((degrees % 360) + 360) % 360
        if (normRot == 0) return source
        val matrix = Matrix().apply { postRotate(normRot.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }
}
