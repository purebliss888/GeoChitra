package com.geochitra.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.scale
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun rememberMediaThumbnail(uri: String?, sizePx: Int = 256): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext

    return produceState(initialValue = null, uri, sizePx) {
        value = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                loadThumbnail(context, uri.toUri(), sizePx)?.asImageBitmap()
            }
        }
    }
}

private fun loadThumbnail(context: Context, uri: Uri, sizePx: Int): Bitmap? {
    return try {
        val resolver = context.contentResolver
        val isVideo = resolver.getType(uri)?.startsWith("video/") == true

        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                resolver.loadThumbnail(uri, Size(sizePx, sizePx), null)

            isVideo -> videoFrame(context, uri, sizePx)
            else -> decodeImage(context, uri, sizePx)
        }
    } catch (_: Exception) {
        null // deleted file, no access, unreadable: the caller shows the placeholder icon
    }
}

private fun decodeImage(context: Context, uri: Uri, sizePx: Int): Bitmap? {
    val resolver = context.contentResolver

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

    var sample = 1
    while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) {
        sample *= 2
    }

    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun videoFrame(context: Context, uri: Uri, sizePx: Int): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { frame ->
            val scale = sizePx.toFloat() / minOf(frame.width, frame.height)
            if (scale >= 1f) {
                frame
            } else {
                frame.scale((frame.width * scale).roundToInt(), (frame.height * scale).roundToInt())
            }
        }
    } finally {
        retriever.release()
    }
}