package com.geochitra.watermark

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

object WatermarkLayoutCalculator {

    data class WatermarkLayout(
        val panelRect: RectF,
        val qrSize: Float,
        val qrLeft: Float,
        val qrTop: Float,
        val textStart: Float,
        val textSize: Float,
        val lineSpacing: Float,
        val panelPadding: Float,
        val verticalPadding: Float,
        val addressLines: List<String>
    )

    fun compute(
        width: Float,
        height: Float,
        timeText: String,
        dateText: String,
        coordinatesText: String,
        addressText: String?
    ): WatermarkLayout {

        val shortSide = minOf(width, height)

        val panelHeight = shortSide * WatermarkDimensions.PANEL_HEIGHT_RATIO
        val panelPadding = shortSide * WatermarkDimensions.PANEL_PADDING_RATIO

        val margin = shortSide * WatermarkDimensions.PANEL_MARGIN_RATIO
        val verticalPadding = panelHeight * WatermarkDimensions.PANEL_PADDING_RATIO
        val qrSize = panelHeight * WatermarkDimensions.QR_SIZE_RATIO

        // 1. Determine maximum horizontal space for text
        val maxAllowedWidth = shortSide - (2 * margin)
        val maxTextWidth = maxAllowedWidth - (3 * panelPadding) - qrSize

        // 2. Initial paint setup at MAXIMUM desired text size to calculate word wrapping
        val desiredTextSize = panelHeight * WatermarkDimensions.TEXT_SIZE_RATIO
        val measuringPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                this.textSize = desiredTextSize
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }

        // 3. Word-Wrap Algorithm for Address
        val addressLines = mutableListOf<String>()
        if (addressText != null) {
            val words = addressText.split(" ")
            var currentLine = ""

            for (word in words) {
                val testLine = if (currentLine.isEmpty()) word else "$currentLine $word"
                if (measuringPaint.measureText(testLine) <= maxTextWidth) {
                    currentLine = testLine
                } else {
                    if (currentLine.isNotEmpty()) addressLines.add(currentLine)
                    currentLine = word
                }
            }
            if (currentLine.isNotEmpty()) addressLines.add(currentLine)
        }

        val totalLines = 2 + addressLines.size
        val availableTextHeight = panelHeight - (2 * verticalPadding)
        val lineSpacing = availableTextHeight / totalLines

        val maxTextSizeForSpacing = lineSpacing / WatermarkDimensions.LINE_SPACING_MULTIPLIER
        val textSize = minOf(desiredTextSize, maxTextSizeForSpacing)

        measuringPaint.textSize = textSize

        val timeWidth = measuringPaint.measureText(timeText)
        val dateWidth = measuringPaint.measureText(dateText)
        val timeDateRowWidth = timeWidth + panelPadding + dateWidth
        val coordsWidth = measuringPaint.measureText(coordinatesText)

        val addressWidth = addressLines.maxOfOrNull { measuringPaint.measureText(it) } ?: 0f

        val maxTextRowWidth = maxOf(timeDateRowWidth, coordsWidth, addressWidth)

        val contentWidth = panelPadding + qrSize + panelPadding + maxTextRowWidth + panelPadding
        val panelWidth = minOf(contentWidth, maxAllowedWidth)

        val panelLeft = margin
        val panelTop = height - panelHeight - margin

        val panelRect = RectF(
            panelLeft,
            panelTop,
            panelLeft + panelWidth,
            panelTop + panelHeight
        )

        val qrLeft = panelRect.left + panelPadding
        val qrTop = panelRect.top + (panelHeight - qrSize) / 2f
        val textStart = qrLeft + qrSize + panelPadding

        return WatermarkLayout(
            panelRect = panelRect,
            qrSize = qrSize,
            qrLeft = qrLeft,
            qrTop = qrTop,
            textStart = textStart,
            textSize = textSize,
            lineSpacing = lineSpacing,
            panelPadding = panelPadding,
            verticalPadding = verticalPadding,
            addressLines = addressLines
        )
    }
}