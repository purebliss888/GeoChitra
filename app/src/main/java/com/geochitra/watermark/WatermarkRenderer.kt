package com.geochitra.watermark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.geochitra.model.Watermark

object WatermarkRenderer {

    fun draw(
        canvas: Canvas, width: Int, height: Int, watermark: Watermark
    ) {
        val renderer = PreparedRenderer(
            width = width, height = height, watermark = watermark
        )

        try {
            renderer.draw(canvas)
        } finally {
            renderer.release()
        }
    }

    class PreparedRenderer(
        private val width: Int, private val height: Int, watermark: Watermark
    ) {

        private val timeText = WatermarkFormatter.formatTime(
            watermark.time
        )

        private val dateText = WatermarkFormatter.formatDate(
            watermark.date
        )

        private val coordinatesText = WatermarkFormatter.formatCoordinates(
            watermark.latitude, watermark.longitude
        )

        private val addressText = watermark.address?.let {
            WatermarkFormatter.formatAddress(
                address = it, countryCode = watermark.countryCode
            )
        }

        private val layout = WatermarkLayoutCalculator.compute(
            width = width.toFloat(),
            height = height.toFloat(),
            timeText = timeText,
            dateText = dateText,
            coordinatesText = coordinatesText,
            addressText = addressText
        )

        private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(
                204, 0, 0, 0
            )
        }

        private val textPaint = Paint(
            Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        ).apply {
            color = Color.WHITE
            textSize = layout.textSize
            typeface = Typeface.create(
                Typeface.DEFAULT, Typeface.NORMAL
            )
        }

        private val qrFallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = layout.qrSize * WatermarkDimensions.QR_TEXT_RATIO
            typeface = Typeface.DEFAULT_BOLD
        }

        private val qrDestinationRect = RectF()

        private val mapsUrl = WatermarkFormatter.buildGoogleMapsUrl(
            watermark.latitude, watermark.longitude
        )

        private val qrBitmap: Bitmap? = mapsUrl?.let {
            QrCodeGenerator.createBitmap(
                it, 512
            )
        }

        fun draw(canvas: Canvas) {
            drawWatermarkBackground(canvas)
            drawWatermarkContent(canvas)
        }

        private fun drawWatermarkBackground(
            canvas: Canvas
        ) {
            val radius = width * WatermarkDimensions.PANEL_CORNER_RADIUS_RATIO

            canvas.drawRoundRect(
                layout.panelRect, radius, radius, backgroundPaint
            )
        }

        private fun drawWatermarkContent(
            canvas: Canvas
        ) {
            drawQr(canvas)

            var y =
                layout.panelRect.top + layout.verticalPadding + (layout.lineSpacing / 2f) - (textPaint.ascent() + textPaint.descent()) / 2f

            canvas.drawText(
                timeText, layout.textStart, y, textPaint
            )

            val timeWidth = textPaint.measureText(timeText)

            canvas.drawText(
                dateText, layout.textStart + layout.panelPadding + timeWidth, y, textPaint
            )

            y += layout.lineSpacing

            canvas.drawText(
                coordinatesText, layout.textStart, y, textPaint
            )

            layout.addressLines.forEach { line ->
                y += layout.lineSpacing

                canvas.drawText(
                    line, layout.textStart, y, textPaint
                )
            }
        }

        private fun drawQr(
            canvas: Canvas
        ) {
            val bitmap = qrBitmap

            if (bitmap != null) {

                qrDestinationRect.set(
                    layout.qrLeft,
                    layout.qrTop,
                    layout.qrLeft + layout.qrSize,
                    layout.qrTop + layout.qrSize
                )

                canvas.drawBitmap(
                    bitmap, null, qrDestinationRect, null
                )

            } else {
                drawQrFallback(canvas)
            }
        }

        private fun drawQrFallback(
            canvas: Canvas
        ) {
            val x = layout.qrLeft + layout.qrSize / 2f

            val y =
                layout.qrTop + layout.qrSize / 2f - (qrFallbackPaint.descent() + qrFallbackPaint.ascent()) / 2f

            canvas.drawText(
                "QR", x, y, qrFallbackPaint
            )
        }

        fun release() {
            qrBitmap?.recycle()
        }
    }
}