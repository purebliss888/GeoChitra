package com.geochitra.camera

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.camera.core.ImageCapture
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geochitra.R
import com.geochitra.model.Watermark
import com.geochitra.storage.MediaStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun CameraScreen(
    hasPermission: Boolean,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val mediaStorageManager = remember { MediaStorageManager(context) }
    val coroutineScope = rememberCoroutineScope()

    val cameraPrefs = remember { CameraPreferences(context) }

    val cameraManager = remember {
        CameraManager(
            context = context,
            lifecycleOwner = lifecycleOwner,
            initialFlashMode = cameraPrefs.flashMode,
            initialAspectRatio = cameraPrefs.aspectRatio
        )
    }

    val viewModel: CameraViewModel = viewModel()

    // UI States
    var flashMode by remember { mutableIntStateOf(cameraPrefs.flashMode) }
    var timerMode by remember { mutableIntStateOf(cameraPrefs.timerMode) }
    var aspectRatio by remember { mutableStateOf(cameraPrefs.aspectRatio) }
    var countdownValue by remember { mutableIntStateOf(0) }
    var lastCapturedUri by remember { mutableStateOf(cameraPrefs.lastCapturedUri) }
    var isVideoRecording by remember { mutableStateOf(false) }
    var isTorchOn by remember { mutableStateOf(false) }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            viewModel.startLocationUpdates()
        } else {
            viewModel.stopLocationUpdates()
        }
    }

    DisposableEffect(lifecycleOwner) {
        activity?.window?.attributes = activity.window.attributes.apply {
            rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                coroutineScope.launch(Dispatchers.IO) {
                    val latestUri = mediaStorageManager.getLatestMediaUri()

                    withContext(Dispatchers.Main) {
                        if (lastCapturedUri != latestUri) {
                            lastCapturedUri = latestUri
                            cameraPrefs.lastCapturedUri = latestUri
                        }
                    }
                }
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.captureMode) {
        if (uiState.captureMode == CaptureMode.PHOTO && isTorchOn) {
            isTorchOn = false
            cameraManager.enableTorch(false)
        }
    }

    BoxWithConstraints(modifier = modifier
        .fillMaxSize()
        .background(Color.Black)) {

        val isActuallyLandscape = maxWidth > maxHeight
        val sensorRotation = rememberDeviceRotationFollowingSensor()

        val targetIconRotation = when (sensorRotation) {
            Surface.ROTATION_90 -> 90f
            Surface.ROTATION_270 -> -90f
            else -> 0f
        }

        val animatedIconRotation by animateFloatAsState(
            targetValue = targetIconRotation,
            animationSpec = tween(durationMillis = 300),
            label = "icon_rotation"
        )

        val basePortraitAspectRatio =
            if (aspectRatio == AspectRatio.RATIO_4_3) 3f / 4f else 9f / 16f
        val effectiveAspectRatio =
            if (isActuallyLandscape) 1f / basePortraitAspectRatio else basePortraitAspectRatio

        CameraPreviewContainer(
            hasPermission = hasPermission,
            cameraManager = cameraManager,
            watermark = uiState.watermark,
            sensorRotation = sensorRotation,
            aspectRatio = effectiveAspectRatio,
            modifier = Modifier.align(Alignment.Center)
        )

        if (countdownValue > 0) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = countdownValue.toString(),
                    color = Color.White,
                    fontSize = 120.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.graphicsLayer { rotationZ = animatedIconRotation }
                )
            }
        }

        Column(
            modifier = Modifier.align(Alignment.TopCenter),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TopControls(
                flashMode = flashMode,
                timerMode = timerMode,
                aspectRatio = aspectRatio,
                isAspectRatioEnabled = !isVideoRecording,
                isSettingsEnabled = !isVideoRecording,
                onSettingsClick = onOpenSettings,
                isTorchOn = isTorchOn,
                captureMode = uiState.captureMode,
                iconRotation = animatedIconRotation,
                onFlashToggle = {
                    if (uiState.captureMode == CaptureMode.VIDEO) {
                        isTorchOn = !isTorchOn
                        cameraManager.enableTorch(isTorchOn)
                    } else {
                        flashMode = cameraManager.toggleFlashMode()
                        cameraPrefs.flashMode = flashMode
                    }
                },
                onTimerToggle = {
                    timerMode = if (timerMode == 0) 3 else if (timerMode == 3) 10 else 0
                    cameraPrefs.timerMode = timerMode
                },
                onAspectRatioToggle = {
                    if (!isVideoRecording) {
                        aspectRatio = cameraManager.toggleAspectRatio()
                        cameraPrefs.aspectRatio = aspectRatio
                    }
                }
            )

            AnimatedContent(
                targetState = isVideoRecording,
                transitionSpec = {
                    fadeIn(animationSpec = tween(250)) togetherWith fadeOut(
                        animationSpec = tween(
                            100
                        )
                    )
                },
                label = "top_mode_timer_switch"
            ) { recording ->
                if (recording) {
                    RecordingTimerOverlay(modifier = Modifier.padding(top = 8.dp))
                } else {
                    CaptureModeSelector(
                        selectedMode = uiState.captureMode,
                        onModeSelected = viewModel::setCaptureMode,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }

        BottomControls(
            cameraManager = cameraManager,
            getLatestWatermark = { viewModel.getCapturedWatermark() },
            captureMode = uiState.captureMode,
            timerMode = timerMode,
            lastCapturedUri = lastCapturedUri,
            iconRotation = animatedIconRotation,
            onCountdownChange = { countdownValue = it },
            onMediaCaptured = { uri ->
                lastCapturedUri = uri
                cameraPrefs.lastCapturedUri = uri
            },
            isVideoRecording = isVideoRecording,
            onVideoRecordingChange = { isVideoRecording = it },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@SuppressLint("SourceLockedOrientationActivity")
@Composable
private fun rememberDeviceRotationFollowingSensor(
    debounceMillis: Long = 350L
): Int {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    var committedRotation by remember {
        mutableIntStateOf(Surface.ROTATION_0)
    }

    var pendingTargetOrientation by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(activity) {
        if (activity == null) return@DisposableEffect onDispose { }

        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return

                val targetOrientation = when (orientation) {
                    in 330..359, in 0..30 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    in 60..120 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                    in 150..210 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    in 240..300 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else -> pendingTargetOrientation ?: ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }

                if (pendingTargetOrientation != targetOrientation) {
                    pendingTargetOrientation = targetOrientation
                }
            }
        }
        listener.enable()
        onDispose {
            listener.disable()
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    LaunchedEffect(pendingTargetOrientation) {
        val target = pendingTargetOrientation ?: return@LaunchedEffect
        delay(debounceMillis.milliseconds)

        committedRotation = when (target) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> Surface.ROTATION_90
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> Surface.ROTATION_270
            else -> Surface.ROTATION_0
        }
    }

    return committedRotation
}

internal fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
private fun TopControls(
    flashMode: Int,
    timerMode: Int,
    aspectRatio: AspectRatio,
    isAspectRatioEnabled: Boolean,
    isSettingsEnabled: Boolean,
    isTorchOn: Boolean,
    captureMode: CaptureMode,
    iconRotation: Float,
    onFlashToggle: () -> Unit,
    onTimerToggle: () -> Unit,
    onAspectRatioToggle: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .displayCutoutPadding()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onFlashToggle,
            modifier = Modifier.graphicsLayer { rotationZ = iconRotation }
        ) {
            Icon(
                imageVector = if (captureMode == CaptureMode.VIDEO) {
                    if (isTorchOn) ImageVector.vectorResource(R.drawable.ic_flash_on) else ImageVector.vectorResource(
                        R.drawable.ic_flash_off
                    )
                } else {
                    when (flashMode) {
                        ImageCapture.FLASH_MODE_ON -> ImageVector.vectorResource(R.drawable.ic_flash_on)
                        ImageCapture.FLASH_MODE_AUTO -> ImageVector.vectorResource(R.drawable.ic_flash_auto)
                        else -> ImageVector.vectorResource(R.drawable.ic_flash_off)
                    }
                },
                contentDescription = "Flash",
                tint = if (captureMode == CaptureMode.VIDEO && isTorchOn) Color.Yellow else Color.White
            )
        }

        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onTimerToggle)
                .padding(8.dp)
                .graphicsLayer { rotationZ = iconRotation },
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (timerMode > 0) {
                    Text(
                        text = "${timerMode}s",
                        color = Color.Yellow,
                        fontSize = 12.sp,
                    )
                }
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_timer),
                    contentDescription = "Timer",
                    tint = if (timerMode > 0) Color.Yellow else Color.White
                )
            }
        }

        IconButton(
            onClick = onAspectRatioToggle,
            enabled = isAspectRatioEnabled,
            modifier = Modifier.graphicsLayer { rotationZ = iconRotation }
        ) {
            Text(
                text = if (aspectRatio == AspectRatio.RATIO_4_3) "4:3" else "16:9",
                color = if (isAspectRatioEnabled) Color.White else Color.Gray,
                softWrap = false
            )
        }

        IconButton(
            onClick = onSettingsClick,
            enabled = isSettingsEnabled,
            modifier = Modifier.graphicsLayer { rotationZ = iconRotation }
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_settings),
                contentDescription = "Settings",
                tint = if (isSettingsEnabled) Color.White else Color.Gray
            )
        }
    }
}

@Composable
private fun CaptureModeSelector(
    selectedMode: CaptureMode,
    onModeSelected: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CaptureModeItem(
            text = "Photo",
            selected = selectedMode == CaptureMode.PHOTO,
            onClick = { onModeSelected(CaptureMode.PHOTO) }
        )

        CaptureModeItem(
            text = "Video",
            selected = selectedMode == CaptureMode.VIDEO,
            onClick = { onModeSelected(CaptureMode.VIDEO) }
        )
    }
}

@Composable
private fun CaptureModeItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .background(
                if (selected) MaterialTheme.colorScheme.onSecondaryFixedVariant else Color.Transparent
            )
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else Color.LightGray,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
private fun BottomControls(
    cameraManager: CameraManager,
    onMediaCaptured: (String) -> Unit,
    getLatestWatermark: () -> Watermark,
    captureMode: CaptureMode,
    timerMode: Int,
    iconRotation: Float,
    onCountdownChange: (Int) -> Unit,
    isVideoRecording: Boolean,
    onVideoRecordingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    lastCapturedUri: String?
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        GalleryButton(
            lastCapturedUri = lastCapturedUri,
            iconRotation = iconRotation,
            enabled = !isVideoRecording
        )

        CaptureButton(
            cameraManager = cameraManager,
            getLatestWatermark = getLatestWatermark,
            captureMode = captureMode,
            timerMode = timerMode,
            iconRotation = iconRotation,
            onCountdownChange = onCountdownChange,
            onMediaCaptured = onMediaCaptured,
            isVideoRecording = isVideoRecording,
            onVideoRecordingChange = onVideoRecordingChange
        )

        IconButton(
            onClick = { cameraManager.switchCamera() },
            enabled = !isVideoRecording,
            modifier = Modifier.graphicsLayer { rotationZ = iconRotation }
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_flip_camera_android),
                contentDescription = "Flip Camera",
                tint = if (isVideoRecording) Color.Gray else Color.White,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
private fun GalleryButton(
    lastCapturedUri: String?,
    iconRotation: Float,
    enabled: Boolean
) {
    val context = LocalContext.current
    val thumbnail by rememberMediaThumbnail(lastCapturedUri)
    var isAnimating by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (isAnimating) 1.2f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "gallery_scale"
    )

    LaunchedEffect(lastCapturedUri) {
        if (lastCapturedUri != null) {
            isAnimating = true
            delay(150.milliseconds)
            isAnimating = false
        }
    }

    IconButton(
        onClick = { openLastCapturedMedia(context, lastCapturedUri) },
        enabled = enabled,
        modifier = Modifier
            .scale(scale)
            .graphicsLayer { rotationZ = iconRotation }
    ) {
        val bitmap = thumbnail

        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "Gallery Thumbnail",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape),
                alpha = if (enabled) 1f else 0.5f
            )
        } else {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_photo_library),
                contentDescription = "Gallery",
                tint = if (enabled) Color.White else Color.Gray,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}


private fun openLastCapturedMedia(
    context: Context,
    mediaUri: String?
) {
    if (mediaUri.isNullOrBlank()) {
        Toast.makeText(
            context,
            "No captured media available",
            Toast.LENGTH_SHORT
        ).show()
        return
    }

    val uri = mediaUri.toUri()
    val mimeType = context.contentResolver.getType(uri) ?: "*/*"

    val intent = Intent(
        Intent.ACTION_VIEW
    ).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    try {
        context.startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        Toast.makeText(
            context,
            "No media viewer available",
            Toast.LENGTH_SHORT
        ).show()
    }
}

@Composable
private fun RecordingTimerOverlay(modifier: Modifier = Modifier) {
    var durationSeconds by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L.milliseconds)
            durationSeconds++
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "blink")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(500),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_alpha"
    )

    val minutes = durationSeconds / 60
    val seconds = durationSeconds % 60
    val timeString =
        String.format(LocalLocale.current.platformLocale, "%02d:%02d", minutes, seconds)

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(Color.Red.copy(alpha = alpha))
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = timeString,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
    }
}
