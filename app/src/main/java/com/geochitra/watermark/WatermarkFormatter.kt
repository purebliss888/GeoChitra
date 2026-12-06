package com.geochitra.watermark

import android.net.Uri

object WatermarkFormatter {

    fun formatTime(time: String): String {
        return "🕒 $time"
    }

    fun formatDate(date: String): String {
        return "📅 $date"
    }

    fun formatCoordinates(latitude: String, longitude: String): String {
        return "📍 $latitude, $longitude"
    }

    fun buildGoogleMapsUrl(latitude: String, longitude: String): String? {
        val lat = latitude.toDoubleOrNull() ?: return null
        val lon = longitude.toDoubleOrNull() ?: return null

        val query = Uri.encode("$lat,$lon")
        return "https://www.google.com/maps/search/?api=1&query=$query"
    }

    fun formatAddress(address: String?, countryCode: String?): String {
        if (address.isNullOrBlank()) return ""

        val flag = countryCodeToEmoji(countryCode)

        return if (flag.isNotEmpty()) {
            "$flag $address"
        } else {
            "🌍 $address"
        }
    }

    fun countryCodeToEmoji(countryCode: String?): String {
        if (countryCode == null) {
            return ""
        }

        val code = countryCode.uppercase()

        val baseOffset = 0x1F1A5

        val firstChar = Character.codePointAt(code, 0) + baseOffset
        val secondChar = Character.codePointAt(code, 1) + baseOffset

        if (firstChar !in 0x1F1E6..0x1F1FF || secondChar !in 0x1F1E6..0x1F1FF) {
            return ""
        }

        return String(Character.toChars(firstChar)) + String(Character.toChars(secondChar))
    }

}