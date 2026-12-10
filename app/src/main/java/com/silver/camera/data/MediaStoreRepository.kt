package com.silver.camera.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class PhotoExifMetadata(
    val filmStock: FilmStock,
    val bwFilter: BwLightFilter,
    val aspectFrame: AspectFrame,
    val exposureMode: ExposureMode,
    val exposureTimeNs: Long,
    val iso: Int,
    val focalLength35mm: Float,
    val whiteBalanceSummary: String,
    val filmDisplayName: String = filmStock.displayName,
    val supportsBwFilters: Boolean = filmStock.supportsBwFilters,
    val halationEnabled: Boolean = false,
    val isHdr: Boolean = false,
)

/**
 * Saves processed film JPEGs to DCIM/SilverCamera with full photographic EXIF metadata,
 * and loads the latest-shot thumbnail for the viewfinder gallery pill.
 */
class MediaStoreRepository(private val context: Context) {

    companion object {
        private const val RELATIVE_DIR = "DCIM/SilverCamera"
    }

    fun newCaptureTimestamp(): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    }

    suspend fun savePhotoWithExif(
        jpegBytes: ByteArray,
        metadata: PhotoExifMetadata,
        baseTimestamp: String? = null,
    ): Uri = withContext(Dispatchers.IO) {
        val now = Date()
        val fileTimestamp = baseTimestamp ?: SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(now)
        val exifTimestamp = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(now)
        val fileName = "SILVER_$fileTimestamp.jpg"

        val tempFile = File.createTempFile("silver_exif_", ".jpg", context.cacheDir)
        try {
            tempFile.writeBytes(jpegBytes)
            writeExifTags(tempFile, exifTimestamp, metadata)

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to insert MediaStore entry")

            resolver.openOutputStream(uri)?.use { out ->
                tempFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            } ?: error("Failed to open MediaStore output stream")

            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, publishValues, null, null)
            uri
        } finally {
            tempFile.delete()
        }
    }

    suspend fun saveDng(
        dngBytes: ByteArray,
        baseTimestamp: String? = null,
    ): Uri = withContext(Dispatchers.IO) {
        val fileTimestamp = baseTimestamp ?: newCaptureTimestamp()
        val fileName = "SILVER_$fileTimestamp.dng"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Failed to insert MediaStore DNG entry")
        resolver.openOutputStream(uri)?.use { out ->
            out.write(dngBytes)
        } ?: error("Failed to open MediaStore DNG output stream")
        val publishValues = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        resolver.update(uri, publishValues, null, null)
        uri
    }

    suspend fun loadLatestPhotoUri(): Uri? = withContext(Dispatchers.IO) {
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("$RELATIVE_DIR%")
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    suspend fun loadThumbnail(uri: Uri, sizePx: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
        }.getOrNull() ?: runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }

    private fun writeExifTags(
        file: File,
        exifTimestamp: String,
        metadata: PhotoExifMetadata,
    ) {
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL.toString(),
        )
        exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Silver Camera")
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifTimestamp)
        exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, exifTimestamp)

        val expSeconds = (metadata.exposureTimeNs / 1_000_000_000.0).coerceAtLeast(0.0001)
        exif.setAttribute(
            ExifInterface.TAG_EXPOSURE_TIME,
            String.format(Locale.US, "%.6f", expSeconds),
        )
        exif.setAttribute(
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            metadata.iso.coerceAtLeast(1).toString(),
        )
        exif.setAttribute(
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            metadata.focalLength35mm.roundToInt().coerceAtLeast(1).toString(),
        )

        val filterDesc = if (metadata.supportsBwFilters &&
            metadata.bwFilter != BwLightFilter.NONE
        ) {
            " (${metadata.bwFilter.displayName})"
        } else {
            ""
        }
        val halationDesc = if (metadata.halationEnabled) " · Halation" else ""
        val hdrDesc = if (metadata.isHdr) " · HDR" else ""
        val description = "${metadata.filmDisplayName}$filterDesc$halationDesc$hdrDesc · ${metadata.aspectFrame.label}"
        exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description)
        exif.setAttribute(
            ExifInterface.TAG_USER_COMMENT,
            "Film=${metadata.filmDisplayName}; WB=${metadata.whiteBalanceSummary}; " +
                "Filter=${metadata.bwFilter.displayName}; Halation=${metadata.halationEnabled}; " +
                "HDR=${if (metadata.isHdr) "ON" else "OFF"}; Frame=${metadata.aspectFrame.label}; " +
                "Mode=${metadata.exposureMode.name}; Eq35mm=${metadata.focalLength35mm.roundToInt()}mm",
        )
        exif.saveAttributes()
    }
}
