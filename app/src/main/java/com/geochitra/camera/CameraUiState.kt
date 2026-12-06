package com.geochitra.camera

import com.geochitra.location.LocationStatus

data class CameraUiState(
    val error: String? = null,
    val watermark: WatermarkUiState = WatermarkUiState(),
    val captureMode: CaptureMode = CaptureMode.PHOTO
)

data class WatermarkUiState(
    val latitude: String = "--",
    val longitude: String = "--",
    val address: String? = null,
    val countryCode: String? = null,
    val date: String = "--",
    val time: String = "--",
    val locationStatus: LocationStatus = LocationStatus.FETCHING,
)