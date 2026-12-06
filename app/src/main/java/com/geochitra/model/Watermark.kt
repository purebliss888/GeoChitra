package com.geochitra.model

data class Watermark(
    val time: String,
    val date: String,
    val latitude: String,
    val longitude: String,
    val address: String?,
    val countryCode: String?
)