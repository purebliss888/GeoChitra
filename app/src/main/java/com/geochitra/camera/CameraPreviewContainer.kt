package com.geochitra.camera

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import com.geochitra.location.LocationStatus
import com.geochitra.watermark.QrCodeGenerator
import com.geochitra.watermark.WatermarkDimensions
import com.geochitra.watermark.WatermarkFormatter
import com.geochitra.watermark.WatermarkLayoutCalculator
import kotlin.math.abs

private const val ASPECT_TRANSITION_MS = 300
private const val SCRIM_FADE_IN_MS = 120
private const val SCRIM_FADE_OUT_MS = 220

@Composable
fun CameraPreviewContainer(
    hasPermission: Boolean,
    cameraManager: CameraManager,
    watermark: WatermarkUiState,
    sensorRotation: Int,
    aspectRatio: Float,
    modifier: Modifier = Modifier
) {
    val animatedAspectRatio by animateFloatAsState(
        targetValue = aspectRatio,
        animationSpec = tween(
            durationMillis = ASPECT_TRANSITION_MS,
            easing = FastOutSlowInEasing
        ),
        label = "previewAspectRatio"
    )
    val isResizing = abs(animatedAspectRatio - aspectRatio) > 0.002f

    val previewReady by cameraManager.previewReady.collectAsState()
    var holdScrim by remember { mutableStateOf(true) }
    LaunchedEffect(previewReady, isResizing) {
        holdScrim = !previewReady || (holdScrim && isResizing)
    }
    val scrimAlpha by animateFloatAsState(
        targetValue = if (holdScrim) 1f else 0f,
        animationSpec = tween(durationMillis = if (holdScrim) SCRIM_FADE_IN_MS else SCRIM_FADE_OUT_MS),
        label = "previewScrim"
    )

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {

        val density = LocalDensity.current

        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }

        val widthConstrainedByHeight = maxHeightPx * animatedAspectRatio

        val containerWidthPx = minOf(maxWidthPx, widthConstrainedByHeight)
        val containerHeightPx = containerWidthPx / animatedAspectRatio

        val containerWidth = with(density) { containerWidthPx.toDp() }
        val containerHeight = with(density) { containerHeightPx.toDp() }

        Box(
            modifier = Modifier
                .width(containerWidth)
                .height(containerHeight)
                .align(Alignment.Center)
        ) {

            CameraPreview(
                hasPermission = hasPermission,
                cameraManager = cameraManager,
                modifier = Modifier.matchParentSize()
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = scrimAlpha }
                    .background(Color.Black)
            )

            WatermarkOverlay(
                watermark = watermark,
                sensorRotation = sensorRotation,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@Composable
private fun CameraPreview(
    hasPermission: Boolean,
    cameraManager: CameraManager,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val surfaceView = remember { SurfaceView(context) }

    AndroidView(
        modifier = modifier,
        factory = { surfaceView }
    )

    DisposableEffect(surfaceView) {
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                cameraManager.attachDisplaySurface(
                    holder.surface,
                    surfaceView.width,
                    surfaceView.height
                )
            }

            override fun surfaceChanged(
                holder: SurfaceHolder,
                format: Int,
                width: Int,
                height: Int
            ) {
                cameraManager.attachDisplaySurface(holder.surface, width, height)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                cameraManager.detachDisplaySurface()
            }
        }

        surfaceView.holder.addCallback(callback)

        onDispose {
            cameraManager.detachDisplaySurface()
            surfaceView.holder.removeCallback(callback)
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            cameraManager.startCamera()
        } else {
            cameraManager.stopCamera()
        }
    }

    DisposableEffect(Unit) {
        onDispose { cameraManager.stopCamera() }
    }
}

@Composable
private fun WatermarkOverlay(
    watermark: WatermarkUiState,
    sensorRotation: Int,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    Crossfade(
        targetState = sensorRotation,
        animationSpec = tween(durationMillis = 50),
        label = "watermark_crossfade",
        modifier = modifier
    ) { currentRotation ->

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val containerWidthPx = with(density) { maxWidth.toPx() }
            val containerHeightPx = with(density) { maxHeight.toPx() }

            val isLandscape =
                currentRotation == Surface.ROTATION_90 || currentRotation == Surface.ROTATION_270

            val targetAngle = when (currentRotation) {
                Surface.ROTATION_90 -> 90f
                Surface.ROTATION_270 -> -90f
                Surface.ROTATION_180 -> 180f
                else -> 0f
            }

            val layoutWidthPx = if (isLandscape) containerHeightPx else containerWidthPx
            val layoutHeightPx = if (isLandscape) containerWidthPx else containerHeightPx

            val layoutWidth = with(density) { layoutWidthPx.toDp() }
            val layoutHeight = with(density) { layoutHeightPx.toDp() }

            val timeText = WatermarkFormatter.formatTime(watermark.time)
            val dateText = WatermarkFormatter.formatDate(watermark.date)

            val coordinatesText = when (watermark.locationStatus) {
                LocationStatus.FETCHING -> "📍 Locating..."
                LocationStatus.AVAILABLE -> WatermarkFormatter.formatCoordinates(
                    watermark.latitude,
                    watermark.longitude
                )

                LocationStatus.ERROR -> "⚠ Location unavailable"
            }

            val addressText = watermark.address?.let {
                WatermarkFormatter.formatAddress(it, watermark.countryCode)
            }

            val layout = remember(
                layoutWidthPx,
                layoutHeightPx,
                timeText,
                dateText,
                coordinatesText,
                addressText
            ) {
                WatermarkLayoutCalculator.compute(
                    width = layoutWidthPx,
                    height = layoutHeightPx,
                    timeText = timeText,
                    dateText = dateText,
                    coordinatesText = coordinatesText,
                    addressText = addressText
                )
            }

            val panelLeft = with(density) { layout.panelRect.left.toDp() }
            val panelTop = with(density) { layout.panelRect.top.toDp() }
            val panelWidth = with(density) { layout.panelRect.width().toDp() }
            val panelHeight = with(density) { layout.panelRect.height().toDp() }
            val cornerRadius =
                with(density) { (layoutWidthPx * WatermarkDimensions.PANEL_CORNER_RADIUS_RATIO).toDp() }

            val qrLeft = with(density) { layout.qrLeft.toDp() }
            val qrTop = with(density) { layout.qrTop.toDp() }
            val qrSize = with(density) { layout.qrSize.toDp() }

            val textStart = with(density) { layout.textStart.toDp() }
            val textSizeSp = with(density) { layout.textSize.toSp() }
            val panelPadding = with(density) { layout.panelPadding.toDp() }

            val availableTextHeight = with(density) {
                (layout.panelRect.height() - (2 * layout.verticalPadding)).toDp()
            }
            val textTopOffset =
                with(density) { (layout.panelRect.top + layout.verticalPadding).toDp() }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentSize(Alignment.Center)
            ) {
                Box(
                    modifier = Modifier
                        .requiredSize(layoutWidth, layoutHeight)
                        .graphicsLayer { rotationZ = targetAngle }
                ) {
                    Box(
                        modifier = Modifier
                            .offset(x = panelLeft, y = panelTop)
                            .size(width = panelWidth, height = panelHeight)
                            .background(
                                color = Color.Black.copy(alpha = 0.80f),
                                shape = RoundedCornerShape(cornerRadius)
                            )
                    )

                    QrTile(
                        watermark = watermark,
                        qrSize = qrSize,
                        modifier = Modifier
                            .offset(x = qrLeft, y = qrTop)
                            .size(qrSize)
                    )

                    Column(
                        modifier = Modifier
                            .offset(x = textStart, y = textTopOffset)
                            .height(availableTextHeight),
                        verticalArrangement = Arrangement.SpaceAround
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(panelPadding),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = timeText,
                                color = Color.White,
                                fontSize = textSizeSp,
                                maxLines = 1,
                                style = androidx.compose.ui.text.TextStyle(
                                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                        includeFontPadding = false
                                    )
                                )
                            )
                            Text(
                                text = dateText,
                                color = Color.White,
                                fontSize = textSizeSp,
                                maxLines = 1,
                                style = androidx.compose.ui.text.TextStyle(
                                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                        includeFontPadding = false
                                    )
                                )
                            )
                        }
                        Text(
                            text = coordinatesText,
                            color = if (watermark.locationStatus == LocationStatus.ERROR) Color.Red else Color.White,
                            fontSize = textSizeSp,
                            maxLines = 1,
                            style = androidx.compose.ui.text.TextStyle(
                                platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                    includeFontPadding = false
                                )
                            )
                        )
                        layout.addressLines.forEach { line ->
                            Text(
                                text = line,
                                color = Color.White,
                                fontSize = textSizeSp,
                                maxLines = 1,
                                style = androidx.compose.ui.text.TextStyle(
                                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                        includeFontPadding = false
                                    )
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QrTile(
    watermark: WatermarkUiState,
    qrSize: Dp,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val qrTextSize = with(density) { (qrSize.toPx() * WatermarkDimensions.QR_TEXT_RATIO).toSp() }

    val qrContent = remember(
        watermark.latitude,
        watermark.longitude,
        watermark.locationStatus
    ) {
        if (watermark.locationStatus == LocationStatus.AVAILABLE) {
            WatermarkFormatter.buildGoogleMapsUrl(
                latitude = watermark.latitude,
                longitude = watermark.longitude
            )
        } else {
            null
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (qrContent == null) {
            Text(
                text = "QR",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = qrTextSize
            )
        } else {
            val qrBitmap = remember(qrContent) {
                QrCodeGenerator.createBitmap(qrContent, 512)
            }

            Image(
                bitmap = qrBitmap.asImageBitmap(),
                contentDescription = "Google Maps QR code",
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}