package com.geochitra.watermark

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import com.geochitra.model.Watermark

object WatermarkBitmapRenderer {

    fun buildOverlayBitmap(width: Int, height: Int, watermark: Watermark): Bitmap {
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)

        WatermarkRenderer.draw(
            canvas = canvas,
            width = width,
            height = height,
            watermark = watermark
        )

        return bitmap
    }
}
