package com.geochitra.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.geochitra.model.Watermark
import com.geochitra.video.WatermarkedVideoRecorder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.milliseconds

class CameraManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    initialFlashMode: Int = ImageCapture.FLASH_MODE_OFF,
    initialAspectRatio: AspectRatio = AspectRatio.RATIO_4_3
) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var imageCapture: ImageCapture? = null
    private var preview: Preview? = null

    private val _previewReady = MutableStateFlow(false)

    val previewReady: StateFlow<Boolean> = _previewReady.asStateFlow()

    private val videoExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var videoRecorder: WatermarkedVideoRecorder? = null

    @Volatile
    private var pendingDisplaySurface: Surface? = null

    @Volatile
    private var pendingDisplayWidth = 0

    @Volatile
    private var pendingDisplayHeight = 0

    @Volatile
    private var cameraGeneration = 0

    @Volatile
    private var isRecording = false

    private var pendingVideoFile: File? = null
    private var pendingOnFinalized: ((File) -> Unit)? = null
    private var pendingOnError: ((Throwable) -> Unit)? = null

    private var currentRotation = Surface.ROTATION_0
    private var pendingTargetRotation: Int? = null
    private var rotationJob: Job? = null
    private val debounceMillis = 350L

    var aspectRatio = initialAspectRatio
        private set

    var flashMode = initialFlashMode
        private set

    private val orientationEventListener: OrientationEventListener by lazy {
        object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return

                val targetRotation = when (orientation) {
                    in 330..359, in 0..30 -> Surface.ROTATION_0
                    in 60..120 -> Surface.ROTATION_270
                    in 150..210 -> Surface.ROTATION_180
                    in 240..300 -> Surface.ROTATION_90
                    else -> pendingTargetRotation ?: currentRotation
                }

                if (pendingTargetRotation != targetRotation) {
                    pendingTargetRotation = targetRotation

                    rotationJob?.cancel()
                    rotationJob = lifecycleOwner.lifecycleScope.launch {
                        delay(debounceMillis.milliseconds)
                        if (currentRotation != targetRotation) {
                            currentRotation = targetRotation
                            imageCapture?.targetRotation = targetRotation
                            preview?.targetRotation = targetRotation
                        }
                    }
                }
            }
        }
    }

    fun startCamera() {
        val generation = ++cameraGeneration
        _previewReady.value = false

        val previousRecorder = videoRecorder
        videoRecorder = null
        if (previousRecorder != null) {
            videoExecutor.execute { previousRecorder.release() }
        }

        imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setTargetRotation(currentRotation)
            .setResolutionSelector(buildResolutionSelector())
            .setFlashMode(flashMode)
            .build()

        orientationEventListener.enable()

        val future = ProcessCameraProvider.getInstance(context)

        future.addListener({
            if (generation != cameraGeneration) return@addListener
            cameraProvider = future.get()

            val newPreview = Preview.Builder()
                .setResolutionSelector(buildResolutionSelector())
                .setTargetRotation(currentRotation)
                .build()

            preview = newPreview

            newPreview.setSurfaceProvider(videoExecutor) { request ->
                val newRecorder = WatermarkedVideoRecorder()

                newRecorder.onFirstDisplayFrame = {
                    if (videoRecorder === newRecorder) _previewReady.value = true
                }

                try {
                    val surface = newRecorder.prepare(
                        request.resolution.width,
                        request.resolution.height
                    )

                    if (generation != cameraGeneration) {
                        newRecorder.release()
                        request.willNotProvideSurface()
                        return@setSurfaceProvider
                    }

                    request.provideSurface(surface, videoExecutor) { }

                    videoRecorder = newRecorder

                    pendingDisplaySurface?.takeIf { it.isValid }?.let { displaySurface ->
                        newRecorder.attachDisplaySurface(
                            displaySurface,
                            pendingDisplayWidth,
                            pendingDisplayHeight
                        )
                    }
                } catch (_: Throwable) {
                    request.willNotProvideSurface()
                }
            }

            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            cameraProvider?.unbindAll()

            camera = cameraProvider?.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                newPreview,
                imageCapture
            )
        }, ContextCompat.getMainExecutor(context))
    }

    fun attachDisplaySurface(surface: Surface, width: Int, height: Int) {
        pendingDisplaySurface = surface
        pendingDisplayWidth = width
        pendingDisplayHeight = height
        videoRecorder?.attachDisplaySurface(surface, width, height)
    }

    fun detachDisplaySurface() {
        pendingDisplaySurface = null
        videoRecorder?.detachDisplaySurface()
    }

    fun enableTorch(enable: Boolean) {
        camera?.cameraControl?.enableTorch(enable)
    }

    fun switchCamera() {
        if (isRecording) return

        lensFacing =
            if (lensFacing == CameraSelector.LENS_FACING_BACK)
                CameraSelector.LENS_FACING_FRONT
            else
                CameraSelector.LENS_FACING_BACK

        startCamera()
    }

    fun stopCamera() {
        cameraGeneration++
        _previewReady.value = false

        orientationEventListener.disable()
        rotationJob?.cancel()
        cameraProvider?.unbindAll()

        val recorder = videoRecorder
        videoRecorder = null
        if (recorder != null) {
            videoExecutor.execute { recorder.release() }
        }
    }

    fun toggleFlashMode(): Int {
        flashMode = when (flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON
            ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_AUTO
            else -> ImageCapture.FLASH_MODE_OFF
        }

        imageCapture?.flashMode = flashMode

        return flashMode
    }

    fun toggleAspectRatio(): AspectRatio {
        val newRatio =
            if (aspectRatio == AspectRatio.RATIO_4_3) {
                AspectRatio.RATIO_16_9
            } else {
                AspectRatio.RATIO_4_3
            }

        setAspectRatio(newRatio)
        return aspectRatio
    }

    private fun setAspectRatio(ratio: AspectRatio) {
        if (isRecording) return
        if (aspectRatio == ratio) return

        aspectRatio = ratio

        startCamera()
    }

    fun capturePhoto(
        onSuccess: (File) -> Unit,
        onError: (ImageCaptureException) -> Unit
    ) {
        val capture = imageCapture ?: return

        val photoFile = createTempImageFile()

        val outputOptions =
            ImageCapture.OutputFileOptions.Builder(photoFile)
                .build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {

                override fun onImageSaved(
                    outputFileResults: ImageCapture.OutputFileResults
                ) {
                    onSuccess(photoFile)
                }

                override fun onError(
                    exception: ImageCaptureException
                ) {
                    onError(exception)
                }
            }
        )
    }

    fun startVideoRecording(
        watermark: Watermark,
        recordAudio: Boolean,
        onFinalized: (File) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        if (isRecording) return

        val recorder = videoRecorder ?: run {
            onError(IllegalStateException("Camera is not ready"))
            return
        }

        val videoFile = createTempVideoFile()

        val audioAllowed = recordAudio &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        isRecording = true
        pendingVideoFile = videoFile
        pendingOnFinalized = onFinalized
        pendingOnError = onError

        recorder.startRecording(
            outputFile = videoFile,
            watermark = watermark,
            deviceRotation = currentRotation,
            recordAudio = audioAllowed,
            onError = { error ->
                isRecording = false
                videoFile.delete()
                val callback = pendingOnError
                pendingVideoFile = null
                pendingOnFinalized = null
                pendingOnError = null
                callback?.invoke(error)
            }
        )
    }

    fun stopVideoRecording() {
        val recorder = videoRecorder ?: return
        val videoFile = pendingVideoFile ?: return

        recorder.stopRecording(
            onFinished = {
                isRecording = false
                val callback = pendingOnFinalized
                pendingVideoFile = null
                pendingOnFinalized = null
                pendingOnError = null
                callback?.invoke(videoFile)
            },
            onError = { error ->
                isRecording = false

                val callback = pendingOnError
                pendingVideoFile = null
                pendingOnFinalized = null
                pendingOnError = null

                videoFile.delete()
                callback?.invoke(error)
            }
        )
    }

    private fun createTempImageFile(): File {
        return File.createTempFile(
            "IMG_${System.currentTimeMillis()}_",
            ".jpg",
            context.cacheDir
        )
    }

    private fun createTempVideoFile(): File {
        return File.createTempFile(
            "VID_${System.currentTimeMillis()}_",
            ".mp4",
            context.cacheDir
        )
    }

    private fun buildResolutionSelector(): ResolutionSelector {
        val strategy =
            when (aspectRatio) {
                AspectRatio.RATIO_4_3 ->
                    AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

                AspectRatio.RATIO_16_9 ->
                    AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
            }

        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(strategy)
            .build()
    }
}
