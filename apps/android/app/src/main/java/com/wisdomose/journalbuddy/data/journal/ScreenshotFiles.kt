package com.wisdomose.journalbuddy.data.journal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import com.wisdomose.journalbuddy.data.UuidV7
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Copies picked images into the app's own storage, so a screenshot added offline survives until it is
 * uploaded and still shows afterwards. The server takes PNG, JPEG and WebP up to 10 MB (PLAN.md §7);
 * anything else the photo picker hands over (HEIC, say) is decoded and saved as JPEG, and so is an image
 * over the limit, scaled down until it fits.
 */
class ScreenshotFiles(private val context: Context) {
    data class Imported(
        val id: String,
        val path: String,
        val contentType: String,
        val bytes: Long,
        val width: Long?,
        val height: Long?,
        val label: String? = null,
    )

    val dir: File get() = File(context.filesDir, "screenshots").apply { mkdirs() }

    suspend fun import(uris: List<Uri>): List<Imported> = withContext(Dispatchers.IO) {
        uris.mapNotNull { uri -> runCatching { importOne(uri) }.getOrNull() }
    }

    private fun importOne(uri: Uri): Imported {
        val id = UuidV7.new()
        val resolver = context.contentResolver
        val declared = resolver.getType(uri) ?: sniff(uri)
        val type = declared?.takeIf { it in ACCEPTED }
        var file: File
        var contentType: String
        if (type != null) {
            contentType = type
            file = File(dir, "$id.${EXTENSIONS.getValue(type)}")
            resolver.openInputStream(uri).use { input -> file.outputStream().use { input!!.copyTo(it) } }
        } else {
            contentType = JPEG
            file = File(dir, "$id.jpg")
            writeJpeg(decode(uri), file, 1f)
        }
        var scale = 1f
        while (file.length() > MAX_BYTES && scale > 0.2f) {
            scale *= 0.75f
            val bitmap = decode(uri)
            file.delete()
            contentType = JPEG
            file = File(dir, "$id.jpg")
            writeJpeg(bitmap, file, scale)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return Imported(
            id = id,
            path = file.path,
            contentType = contentType,
            bytes = file.length(),
            width = bounds.outWidth.takeIf { it > 0 }?.toLong(),
            height = bounds.outHeight.takeIf { it > 0 }?.toLong(),
        )
    }

    private fun sniff(uri: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        return bounds.outMimeType
    }

    private fun decode(uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    private fun writeJpeg(bitmap: Bitmap, file: File, scale: Float) {
        val scaled = if (scale >= 1f) bitmap else Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    companion object {
        private const val JPEG = "image/jpeg"
        const val MAX_BYTES = 10L * 1024 * 1024
        private val EXTENSIONS = mapOf("image/png" to "png", JPEG to "jpg", "image/webp" to "webp")
        val ACCEPTED = EXTENSIONS.keys
    }
}
