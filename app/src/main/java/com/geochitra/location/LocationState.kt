package com.geochitra.location

data class LocationState(

    val status: LocationStatus = LocationStatus.FETCHING,

    val latitude: Double? = null,

    val longitude: Double? = null,

    val address: String? = null,

    val countryCode: String? = null,

    val lastLocationTime: Long = 0L

)

enum class LocationStatus {
    FETCHING,
    AVAILABLE,
    ERROR
}