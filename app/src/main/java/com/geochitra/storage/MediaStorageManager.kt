package com.geochitra.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.geochitra.R
import com.geochitra.model.Watermark
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class MediaStorageManager(
    private val context: Context
) {

    fun saveImage(
        jpegBytes: ByteArray,
        watermark: Watermark
    ): String {
        val resolver = context.contentResolver

        val capturedDateTime = LocalDateTime.parse(
            "${watermark.date} ${watermark.time}",
            DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss")
        )

        val fileName = capturedDateTime.format(
            DateTimeFormatter.ofPattern("'${context.getString(R.string.app_name)}_'yyyy-MM-dd_HH-mm-ss'.jpg'")
        )

        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_DCIM + "/${context.getString(R.string.app_name)}"
                )
            }
        }

        val uri = resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ) ?: throw IllegalStateException("Unable to create MediaStore entry for image.")

        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("Unable to open MediaStore entry for image.")

            output.use { it.write(jpegBytes) }
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }

        return uri.toString()
    }

    fun saveVideo(
        sourceFile: File,
        watermark: Watermark
    ): String {
        val resolver = context.contentResolver

        val capturedDateTime = LocalDateTime.parse(
            "${watermark.date} ${watermark.time}",
            DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss")
        )

        val fileName = capturedDateTime.format(
            DateTimeFormatter.ofPattern("'${context.getString(R.string.app_name)}_'yyyy-MM-dd_HH-mm-ss'.mp4'")
        )

        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_DCIM + "/${context.getString(R.string.app_name)}"
                )
            }
        }

        val uri = resolver.insert(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ) ?: throw IllegalStateException("Unable to create MediaStore entry for video.")

        resolver.openOutputStream(uri)?.use { output ->
            sourceFile.inputStream().use { input ->
                input.copyTo(output)
            }
        }

        return uri.toString()
    }

    fun getLatestMediaUri(): String? {
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DATE_ADDED
        )

        val selection =
            "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?) AND ${MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            context.getString(R.string.app_name)
        )

        val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"

        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val typeColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val id = cursor.getLong(idColumn)
                val mediaType = cursor.getInt(typeColumn)

                val baseUri = if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }

                return ContentUris.withAppendedId(baseUri, id).toString()
            }
        }

        return null
    }
}