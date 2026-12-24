package com.personal.videosaver.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

sealed interface PublishResult {
    data class Saved(val uri: Uri) : PublishResult
    data object AlreadyExists : PublishResult
}

/**
 * Publishes finished downloads to public albums on Android 10+:
 * videos -> Movies/Douyin, gallery images -> Pictures/Douyin.
 */
class MediaStorePublisher(private val context: Context) {
    private val videoCollection: Uri =
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val imageCollection: Uri =
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun findExistingVideo(displayName: String): Boolean =
        findExisting(videoCollection, VIDEO_ALBUM_RELATIVE_PATH, displayName)

    fun findExistingImage(displayName: String): Boolean =
        findExisting(imageCollection, IMAGE_ALBUM_RELATIVE_PATH, displayName)

    private fun findExisting(collection: Uri, relativePath: String, displayName: String): Boolean {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
        )
        return try {
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(displayName),
                null,
            )?.use { cursor ->
                val pathColumn = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val path = if (pathColumn >= 0) cursor.getString(pathColumn).orEmpty() else ""
                    if (path.trimEnd('/').equals(relativePath.trimEnd('/'), ignoreCase = true)) {
                        return@use true
                    }
                }
                false
            } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun publishVideoIfAbsent(file: File, displayName: String): PublishResult {
        return publish(videoCollection, VIDEO_ALBUM_RELATIVE_PATH, file, displayName, "video/mp4")
    }

    fun publishImageIfAbsent(file: File, displayName: String, mimeType: String): PublishResult {
        return publish(imageCollection, IMAGE_ALBUM_RELATIVE_PATH, file, displayName, mimeType)
    }

    private fun publish(
        collection: Uri,
        relativePath: String,
        file: File,
        displayName: String,
        mimeType: String,
    ): PublishResult {
        if (findExisting(collection, relativePath, displayName)) {
            return PublishResult.AlreadyExists
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.SIZE, file.length())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            context.contentResolver.insert(collection, values)
                ?: throw UserFacingException("无法在相册中创建文件")
        } catch (e: SecurityException) {
            throw UserFacingException("没有访问相册的权限，无法保存文件", e)
        }
        try {
            context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            } ?: throw IOException("Cannot open MediaStore output")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            val updated = context.contentResolver.update(uri, values, null, null)
            if (updated <= 0) throw IOException("Cannot finalize MediaStore item")
            return PublishResult.Saved(uri)
        } catch (e: Exception) {
            try {
                context.contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
                // The original failure below is the useful one.
            }
            if (e is SecurityException) {
                throw UserFacingException("没有访问相册的权限，无法保存文件", e)
            }
            throw e
        }
    }

    companion object {
        val VIDEO_ALBUM_RELATIVE_PATH: String = Environment.DIRECTORY_MOVIES + "/Douyin/"
        val IMAGE_ALBUM_RELATIVE_PATH: String = Environment.DIRECTORY_PICTURES + "/Douyin/"
    }
}
