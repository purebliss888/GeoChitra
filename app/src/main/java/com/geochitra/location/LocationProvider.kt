package com.geochitra.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val LOCATION_TIMEOUT_MS = 15_000L

class LocationProvider(
    context: Context
) {
    private var hasReceivedFirstLocation = false
    private val fusedLocationClient =
        LocationServices.getFusedLocationProviderClient(context)

    private val locationRequest =
        LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            2000L
        )
            .setMinUpdateIntervalMillis(1000L)
            .build()

    private var callback: LocationCallback? = null

    private val _locationState = MutableStateFlow(LocationState())

    val locationState: StateFlow<LocationState> =
        _locationState.asStateFlow()

    private val geocoder = Geocoder(
        context,
        Locale.getDefault()
    )

    private var lastGeocodeTime = 0L

    private companion object {
        const val GEOCODE_INTERVAL_MS = 15_000L
    }

    @SuppressLint("MissingPermission")
    fun startLocationUpdates() {
        _locationState.value =
            _locationState.value.copy(
                status = LocationStatus.FETCHING
            )

        callback = object : LocationCallback() {
            override fun onLocationResult(
                result: LocationResult
            ) {
                hasReceivedFirstLocation = true
                result.lastLocation?.let { location ->
                    publishLocation(location)
                }
            }
        }
        hasReceivedFirstLocation = false

        fusedLocationClient.lastLocation
            .addOnSuccessListener { location ->

                location?.let {

                    hasReceivedFirstLocation = true

                    publishLocation(it)
                }
            }

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            callback!!,
            Looper.getMainLooper()
        )
        Handler(Looper.getMainLooper()).postDelayed({

            if (!hasReceivedFirstLocation) {

                _locationState.value =
                    _locationState.value.copy(
                        status = LocationStatus.ERROR
                    )
            }

        }, LOCATION_TIMEOUT_MS)
    }

    fun stopLocationUpdates() {
        callback?.let {
            fusedLocationClient.removeLocationUpdates(it)
        }
    }

    @SuppressLint("MissingPermission")
    private fun publishLocation(
        location: android.location.Location
    ) {

        _locationState.value =
            _locationState.value.copy(
                status = LocationStatus.AVAILABLE,
                latitude = location.latitude,
                longitude = location.longitude,
                lastLocationTime = System.currentTimeMillis()
            )

        if (shouldGeocode()) {

            getAddress(
                location.latitude,
                location.longitude
            ) { address, countryCode ->
                _locationState.value =
                    _locationState.value.copy(
                        address = address,
                        countryCode = countryCode
                    )
            }
        }
    }

    fun getAddress(
        latitude: Double,
        longitude: Double,
        onResult: (String, String?) -> Unit
    ) {
        if (!Geocoder.isPresent()) {
            onResult("--", null)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Modern async approach for Android 13+ (API 33+)
            geocoder.getFromLocation(
                latitude,
                longitude,
                1,
                object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        processAddress(addresses.firstOrNull(), onResult)
                    }

                    override fun onError(errorMessage: String?) {
                        onResult("--", null)
                    }
                }
            )
        } else {
            // Legacy synchronous approach for API < 33
            // Wrapped in a coroutine to prevent blocking the main UI thread
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(latitude, longitude, 1)

                    withContext(Dispatchers.Main) {
                        processAddress(addresses?.firstOrNull(), onResult)
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        onResult("--", null)
                    }
                }
            }
        }
    }

    private fun processAddress(address: Address?, onResult: (String, String?) -> Unit) {
        val landmark = address?.subLocality ?: address?.thoroughfare ?: ""
        val city = address?.locality ?: address?.subAdminArea ?: ""
        val state = address?.adminArea ?: ""
        val country = address?.countryName ?: ""
        val countryCode = address?.countryCode ?: ""

        val formattedAddress = listOf(
            landmark,
            city,
            state,
            country
        )
            .filter { it.isNotBlank() }
            .joinToString(", ")

        onResult(
            formattedAddress.ifBlank { "--" }, countryCode
        )
    }

    private fun shouldGeocode(): Boolean {

        if (_locationState.value.address.isNullOrBlank()) {
            lastGeocodeTime = System.currentTimeMillis()
            return true
        }

        val now = System.currentTimeMillis()

        if (now - lastGeocodeTime >= GEOCODE_INTERVAL_MS) {
            lastGeocodeTime = now
            return true
        }

        return false
    }
}