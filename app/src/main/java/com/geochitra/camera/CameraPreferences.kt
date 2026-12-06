package com.geochitra.camera

import android.content.Context
import androidx.camera.core.ImageCapture
import androidx.core.content.edit

class CameraPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("camera_settings", Context.MODE_PRIVATE)

    var flashMode: Int
        get() = prefs.getInt("flash_mode", ImageCapture.FLASH_MODE_OFF)
        set(value) = prefs.edit { putInt("flash_mode", value) }

    var timerMode: Int
        get() = prefs.getInt("timer_mode", 0)
        set(value) = prefs.edit { putInt("timer_mode", value) }

    var lastCapturedUri: String?
        get() = prefs.getString("last_captured_uri", null)
        set(value) = prefs.edit { putString("last_captured_uri", value) }

    var aspectRatio: AspectRatio
        get() {
            val savedRatio = prefs.getString("aspect_ratio", AspectRatio.RATIO_4_3.name)
            return try {
                AspectRatio.valueOf(savedRatio ?: AspectRatio.RATIO_4_3.name)
            } catch (_: IllegalArgumentException) {
                AspectRatio.RATIO_4_3
            }
        }
        set(value) = prefs.edit { putString("aspect_ratio", value.name) }

    var recordAudio: Boolean
        get() = prefs.getBoolean("record_audio", true)
        set(value) {
            prefs.edit { putBoolean("record_audio", value) }
        }

    var photoQuality: PhotoQuality
        get() = runCatching {
            PhotoQuality.valueOf(prefs.getString("photo_quality", null) ?: PhotoQuality.HIGH.name)
        }.getOrDefault(PhotoQuality.HIGH)
        set(value) {
            prefs.edit { putString("photo_quality", value.name) }
        }
}