package com.geochitra.watermark

object WatermarkDimensions {

    /** Outer margin around the watermark panel. */
    const val PANEL_MARGIN_RATIO = 0.01f

    /** Watermark panel height relative to image height. */
    const val PANEL_HEIGHT_RATIO = 0.25f

    /** Inner padding inside the watermark panel. */
    const val PANEL_PADDING_RATIO = 0.03f

    /** Rounded corner radius for the panel relative to image width. */
    const val PANEL_CORNER_RADIUS_RATIO = 0.03f

    /** QR box size relative to panel height. */
    const val QR_SIZE_RATIO = 0.75f

    /** QR placeholder text size relative to QR size. */
    const val QR_TEXT_RATIO = 0.22f

    /** Main watermark text size relative to image width. */
    const val TEXT_SIZE_RATIO = 0.17f

    /** Vertical spacing between text lines relative to image height. */
    const val LINE_SPACING_MULTIPLIER = 1.2f
}