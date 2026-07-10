package com.pocketstream.app.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Saves captured media (screenshots, recordings) to the shared
 * Pictures/PocketStream collection.
 *
 * Replaces the two near-identical MediaStore pipelines that lived inside
 * FullscreenVideoActivity. Construct with an *application* context so saves
 * can outlive the capturing activity without leaking it.
 */
class MediaSaver(private val context: Context) {

    companion object {
        private const val TAG = "MediaSaver"

        // Both images and videos historically land in Pictures/PocketStream;
        // preserved so existing user workflows keep finding files there.
        private const val RELATIVE_DIR = "Pictures/PocketStream"
        private const val JPEG_QUALITY = 95
    }

    /**
     * Saves a bitmap as a JPEG screenshot.
     * @return the user-visible path on success.
     */
    suspend fun saveScreenshot(bitmap: Bitmap, filename: String): Result<String> =
        save(filename, "image/jpeg", MediaStore.Images.Media.EXTERNAL_CONTENT_URI) { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }

    /**
     * Copies a finished recording from the cache into the media collection
     * and deletes the temp file on success. The caller must ensure VLC has
     * finished writing (player stopped) before invoking this.
     * @return the user-visible path on success.
     */
    suspend fun saveRecording(tempFile: File, filename: String): Result<String> {
        if (!tempFile.exists()) {
            return Result.failure(IOException("Recording file not found: ${tempFile.name}"))
        }
        val result = save(filename, "video/mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI) { out ->
            tempFile.inputStream().use { it.copyTo(out) }
        }
        if (result.isSuccess) {
            tempFile.delete()
        }
        return result
    }

    private suspend fun save(
        filename: String,
        mimeType: String,
        collection: Uri,
        write: (OutputStream) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStore(filename, mimeType, collection, write)
            } else {
                saveLegacy(filename, mimeType, write)
            }
            Log.i(TAG, "Saved $mimeType: $filename")
            "$RELATIVE_DIR/$filename"
        }.onFailure { e ->
            Log.e(TAG, "Error saving $filename", e)
        }
    }

    private fun saveViaMediaStore(
        filename: String,
        mimeType: String,
        collection: Uri,
        write: (OutputStream) -> Unit,
    ) {
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(collection, contentValues)
            ?: throw IOException("Failed to create MediaStore entry")

        try {
            resolver.openOutputStream(uri)?.use(write)
                ?: throw IOException("Failed to open MediaStore output stream")

            contentValues.clear()
            contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, contentValues, null, null)
        } catch (e: Exception) {
            // Don't leave orphaned pending entries behind.
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun saveLegacy(
        filename: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ) {
        val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val appDir = File(picturesDir, "PocketStream")
        appDir.mkdirs()

        val file = File(appDir, filename)
        FileOutputStream(file).use(write)

        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf(mimeType),
            null
        )
    }
}
