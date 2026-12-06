package com.geochitra.camera

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.geochitra.image.ImageProcessor
import com.geochitra.model.Watermark
import com.geochitra.storage.MediaStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds


private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

class CaptureController internal constructor(
    private val appContext: Context,
    private val cameraManager: CameraManager,
    private val scope: CoroutineScope,
    private val settings: CameraPreferences,
    private val getLatestWatermark: () -> Watermark,
    private val onCountdownChange: (Int) -> Unit,
    private val onMediaCaptured: (String) -> Unit,
    private val onVideoRecordingChange: (Boolean) -> Unit
) {

    private val imageProcessor = ImageProcessor()
    private val mediaStorageManager = MediaStorageManager(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var countdownJob: Job? = null
    private var isPhotoCapturing = false

    var isCountingDown by mutableStateOf(false)
        private set

    val recordAudioEnabled: Boolean
        get() = settings.recordAudio

    fun takePhoto(timerSeconds: Int) {
        if (isCountingDown || isPhotoCapturing) return

        isPhotoCapturing = true

        runAfterCountdown(timerSeconds) { capturePhoto() }
    }

    fun startRecording(timerSeconds: Int) {
        if (isCountingDown) return

        runAfterCountdown(timerSeconds) { beginRecording() }
    }

    fun stopRecording() {
        cameraManager.stopVideoRecording()
        onVideoRecordingChange(false)
    }

    fun cancelCountdown() {
        if (!isCountingDown) return

        countdownJob?.cancel()
        countdownJob = null

        isCountingDown = false
        isPhotoCapturing = false
        onCountdownChange(0)
    }

    private fun runAfterCountdown(seconds: Int, action: () -> Unit) {
        countdownJob = scope.launch {
            if (seconds > 0) {
                isCountingDown = true

                try {
                    for (remaining in seconds downTo 1) {
                        onCountdownChange(remaining)
                        delay(1000.milliseconds)
                    }
                } finally {
                    isCountingDown = false
                    onCountdownChange(0)
                }
            }

            action()
        }
    }

    private fun capturePhoto() {
        val watermark = getLatestWatermark()
        val jpegQuality = settings.photoQuality.jpegQuality

        cameraManager.capturePhoto(
            onSuccess = { photoFile ->
                isPhotoCapturing = false

                saveScope.launch {
                    try {
                        val jpegBytes = imageProcessor.process(photoFile, watermark, jpegQuality)

                        withContext(Dispatchers.IO) {
                            val imageUri = mediaStorageManager.saveImage(jpegBytes, watermark)

                            withContext(Dispatchers.Main) {
                                onMediaCaptured(imageUri)
                            }
                        }
                    } catch (t: Throwable) {
                        showToast(t.message ?: "Failed to save photo")
                    } finally {
                        photoFile.delete()
                    }
                }
            },

            onError = { error ->
                isPhotoCapturing = false
                showToast(error.message ?: "Photo capture failed")
            })
    }

    private fun beginRecording() {
        val watermark = getLatestWatermark()

        onVideoRecordingChange(true)

        cameraManager.startVideoRecording(
            watermark = watermark, recordAudio = settings.recordAudio,
            onFinalized = { videoFile ->
                saveScope.launch(Dispatchers.IO) {
                    try {
                        val videoUri = mediaStorageManager.saveVideo(
                            sourceFile = videoFile, watermark = watermark
                        )

                        withContext(Dispatchers.Main) {
                            onMediaCaptured(videoUri)
                        }
                    } catch (t: Throwable) {
                        showToast(t.message ?: "Failed to save video")
                    } finally {
                        videoFile.delete()
                    }
                }
            },

            onError = { error ->
                onVideoRecordingChange(false)
                showToast(error.message ?: "Video recording failed")
            })
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
fun rememberCaptureController(
    cameraManager: CameraManager,
    getLatestWatermark: () -> Watermark,
    onCountdownChange: (Int) -> Unit,
    onMediaCaptured: (String) -> Unit,
    onVideoRecordingChange: (Boolean) -> Unit
): CaptureController {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    val latestWatermark by rememberUpdatedState(getLatestWatermark)
    val latestCountdown by rememberUpdatedState(onCountdownChange)
    val latestCaptured by rememberUpdatedState(onMediaCaptured)
    val latestRecording by rememberUpdatedState(onVideoRecordingChange)

    return remember(cameraManager) {
        CaptureController(
            appContext = appContext,
            cameraManager = cameraManager,
            scope = scope,
            settings = CameraPreferences(appContext),
            getLatestWatermark = { latestWatermark() },
            onCountdownChange = { latestCountdown(it) },
            onMediaCaptured = { latestCaptured(it) },
            onVideoRecordingChange = { latestRecording(it) })
    }
}
