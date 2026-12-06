package com.geochitra.camera

import androidx.compose.animation.Crossfade
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.geochitra.R
import com.geochitra.model.Watermark

private enum class ShutterIcon { PHOTO, VIDEO, STOP, CANCEL }

@Composable
private fun ShutterIcon.vector(): ImageVector = when (this) {
    ShutterIcon.PHOTO -> ImageVector.vectorResource(R.drawable.ic_camera)
    ShutterIcon.VIDEO -> ImageVector.vectorResource(R.drawable.ic_videocam)
    ShutterIcon.STOP -> ImageVector.vectorResource(R.drawable.ic_stop)
    ShutterIcon.CANCEL -> ImageVector.vectorResource(R.drawable.ic_close)
}

private fun ShutterIcon.description(): String = when (this) {
    ShutterIcon.PHOTO -> "Capture photo"
    ShutterIcon.VIDEO -> "Record video"
    ShutterIcon.STOP -> "Stop recording"
    ShutterIcon.CANCEL -> "Cancel countdown"
}

@Composable
fun CaptureButton(
    cameraManager: CameraManager,
    getLatestWatermark: () -> Watermark,
    captureMode: CaptureMode,
    timerMode: Int,
    iconRotation: Float,
    onCountdownChange: (Int) -> Unit,
    onMediaCaptured: (String) -> Unit,
    isVideoRecording: Boolean,
    onVideoRecordingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val controller = rememberCaptureController(
        cameraManager = cameraManager,
        getLatestWatermark = getLatestWatermark,
        onCountdownChange = onCountdownChange,
        onMediaCaptured = onMediaCaptured,
        onVideoRecordingChange = onVideoRecordingChange
    )

    val microphone = rememberMicrophonePermission(
        onProceed = { controller.startRecording(timerMode) }
    )

    LaunchedEffect(captureMode) {
        controller.cancelCountdown()
    }

    val shownIcon = when {
        controller.isCountingDown -> ShutterIcon.CANCEL
        captureMode == CaptureMode.VIDEO && isVideoRecording -> ShutterIcon.STOP
        captureMode == CaptureMode.VIDEO -> ShutterIcon.VIDEO
        else -> ShutterIcon.PHOTO
    }

    FloatingActionButton(
        modifier = modifier,
        containerColor =
            if (isVideoRecording) {
                Color.Red
            } else {
                MaterialTheme.colorScheme.onPrimaryFixedVariant
            },
        contentColor = Color.White,

        onClick = {
            when {
                controller.isCountingDown -> controller.cancelCountdown()

                captureMode == CaptureMode.VIDEO && isVideoRecording -> controller.stopRecording()

                captureMode == CaptureMode.VIDEO ->
                    if (controller.recordAudioEnabled) {
                        microphone.requestOrProceed()
                    } else {
                        controller.startRecording(timerMode)
                    }

                else -> controller.takePhoto(timerMode)
            }
        }
    ) {
        Crossfade(targetState = shownIcon, label = "shutterIcon") { icon ->
            Icon(
                imageVector = icon.vector(),
                contentDescription = icon.description(),
                modifier = Modifier.graphicsLayer { rotationZ = iconRotation }
            )
        }
    }
}
