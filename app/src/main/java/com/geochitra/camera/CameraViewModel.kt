package com.geochitra.camera

import android.annotation.SuppressLint
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geochitra.location.LocationProvider
import com.geochitra.model.Watermark
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.milliseconds

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(CameraUiState())

    val uiState: StateFlow<CameraUiState> = _uiState

    private val locationProvider = LocationProvider(application)

    private var isLocationRunning = false

    init {
        viewModelScope.launch {

            while (true) {

                val now = LocalDateTime.now()

                _uiState.update {

                    it.copy(
                        watermark = it.watermark.copy(
                            time = now.format(
                                DateTimeFormatter.ofPattern("HH:mm:ss")
                            ), date = now.format(
                                DateTimeFormatter.ofPattern("dd MMM yyyy")
                            )
                        )
                    )
                }

                delay(1000.milliseconds)
            }
        }

        viewModelScope.launch {

            locationProvider.locationState.collect { location ->

                _uiState.update {

                    it.copy(
                        watermark = it.watermark.copy(

                            latitude = location.latitude?.let {
                                "%.7f".format(it)
                            } ?: "--",

                            longitude = location.longitude?.let {
                                "%.7f".format(it)
                            } ?: "--",

                            address = location.address,

                            countryCode = location.countryCode,

                            locationStatus = location.status))
                }
            }
        }
    }

    fun startLocationUpdates() {
        if (isLocationRunning) return
        isLocationRunning = true
        locationProvider.startLocationUpdates()
    }

    fun stopLocationUpdates() {
        if (!isLocationRunning) return
        isLocationRunning = false
        locationProvider.stopLocationUpdates()
    }

    fun setCaptureMode(mode: CaptureMode) {
        _uiState.update {
            it.copy(captureMode = mode)
        }
    }

    fun getCapturedWatermark(): Watermark {

        val watermark = uiState.value.watermark

        return Watermark(
            time = watermark.time,
            date = watermark.date,
            latitude = watermark.latitude,
            longitude = watermark.longitude,
            address = watermark.address,
            countryCode = watermark.countryCode
        )
    }

    @SuppressLint("EmptySuperCall")
    override fun onCleared() {
        super.onCleared()

        locationProvider.stopLocationUpdates()
    }
}


