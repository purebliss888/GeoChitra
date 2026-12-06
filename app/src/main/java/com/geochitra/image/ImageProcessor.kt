package com.geochitra.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.geochitra.model.Watermark
import com.geochitra.watermark.WatermarkRenderer
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Turns the camera's raw JPEG into the final watermarked JPEG, entirely in memory.
 *
 * This runs on a full-resolution photo (typically ~12 megapixels, ~48 MB once decoded),
 * so the cost is dominated by moving that much data around: every extra full-size copy,
 * file rewrite or re-encode is felt directly as capture-to-saved delay. The steps below are
 * deliberately kept to the minimum: one decode, at most one rotation, one draw, one encode.
 */
class ImageProcessor {

    private companion object {
        const val DEFAULT_JPEG_QUALITY = 95
        const val INITIAL_OUTPUT_CAPACITY_BYTES = 4 * 1024 * 1024
    }

    /**
     * Decodes [imageFile], rotates it upright, burns [watermark] into it and returns the
     * encoded JPEG. [imageFile] itself is left untouched; the caller owns deleting it.
     */
    fun process(
        imageFile: File, watermark: Watermark, jpegQuality: Int = DEFAULT_JPEG_QUALITY
    ): ByteArray {
        val orientation = readOrientation(imageFile)
        val upright = toUprightMutable(decode(imageFile), orientation)

        try {
            WatermarkRenderer.draw(
                canvas = Canvas(upright),
                width = upright.width,
                height = upright.height,
                watermark = watermark
            )

            return encodeJpeg(upright, jpegQuality)
        } finally {
            upright.recycle()
        }
    }

    private fun readOrientation(imageFile: File): Int {
        return ExifInterface(imageFile).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    }

    private fun decode(imageFile: File): Bitmap {
        val options = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        return BitmapFactory.decodeFile(imageFile.absolutePath, options)
            ?: throw IllegalArgumentException(
                "Unable to decode image:\n${imageFile.absolutePath}"
            )
    }

    private fun toUprightMutable(source: Bitmap, orientation: Int): Bitmap {
        val matrix = matrixFor(orientation)

        val result = if (matrix == null) {
            source
        } else {
            Bitmap.createBitmap(
                source, 0, 0, source.width, source.height, matrix, false
            )
        }

        if (result !== source) {
            source.recycle()
        }

        if (result.isMutable) return result

        return result.copy(Bitmap.Config.ARGB_8888, true).also { result.recycle() }
    }

    // null means the pixels are already upright and need no transform.
    private fun matrixFor(orientation: Int): Matrix? {
        val matrix = Matrix()

        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return null
        }

        return matrix
    }

    private fun encodeJpeg(bitmap: Bitmap, jpegQuality: Int): ByteArray {
        val output = ByteArrayOutputStream(INITIAL_OUTPUT_CAPACITY_BYTES)

        check(bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, output)) {
            "Unable to encode JPEG"
        }

        return output.toByteArray()
    }
}
