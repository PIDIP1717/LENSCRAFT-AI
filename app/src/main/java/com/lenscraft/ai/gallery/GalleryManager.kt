package com.lenscraft.ai.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import java.io.IOException
import java.io.OutputStream

data class Photo(val uri: Uri, val name: String, val mimeType: String)

/** Scoped-storage access to Pictures/LenscraftAI. No storage permission is needed on API 29+. */
class GalleryManager(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun save(name: String, mimeType: String, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore rejected $name")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: throw IOException("Cannot open $name")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    fun list(): List<Photo> {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        return resolver.query(
            collection,
            projection,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("$FOLDER%"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Photo(
                            ContentUris.withAppendedId(collection, cursor.getLong(0)),
                            cursor.getString(1).orEmpty(),
                            cursor.getString(2) ?: "image/*",
                        )
                    )
                }
            }
        }.orEmpty()
    }

    fun thumbnail(photo: Photo): Bitmap? =
        runCatching { resolver.loadThumbnail(photo.uri, Size(360, 360), null) }.getOrNull()

    private companion object {
        const val FOLDER = "Pictures/LenscraftAI"
    }
}
