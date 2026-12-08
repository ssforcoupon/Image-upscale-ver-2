package com.sharpscale.app

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.sharpscale.engine.UpscaleEngine
import com.sharpscale.meta.Meta
import com.sharpscale.meta.MetaReader
import com.sharpscale.meta.MetaWriter
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.ceil
import kotlin.math.sqrt

/** Adapts an Android [Bitmap] to the engine's platform-neutral [UpscaleEngine.PixelSource]. */
class BitmapSource(private val bmp: Bitmap) : UpscaleEngine.PixelSource {
    override fun width() = bmp.width
    override fun height() = bmp.height
    override fun hasAlpha() = bmp.hasAlpha()
    override fun getPixels(dst: IntArray, x: Int, y: Int, w: Int, h: Int) {
        bmp.getPixels(dst, 0, w, x, y, w, h)   // non-premultiplied ARGB, as the engine expects
    }
}

/** What was written, for the confirmation message. */
data class SaveResult(val uri: Uri, val kept: String, val notes: List<String>)

object Codec {

    /**
     * Decodes with EXIF rotation applied, in sRGB, into a software bitmap (hardware bitmaps cannot be read pixel-wise).
     * Very large sources are sub-sampled to [maxPixels]; the second value says whether that happened.
     */
    fun decode(context: Context, uri: Uri, maxPixels: Long = 48_000_000L): Pair<Bitmap, Boolean> {
        var sampled = false
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val px = info.size.width.toLong() * info.size.height
            if (px > maxPixels) {
                sampled = true
                decoder.setTargetSampleSize(ceil(sqrt(px.toDouble() / maxPixels)).toInt())
            }
        }
        return bmp to sampled
    }

    fun displayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

    /** Reads EXIF / XMP / IPTC / Content Credentials from the ORIGINAL file bytes. Never throws; returns an empty [Meta] on failure. */
    fun readMeta(context: Context, uri: Uri): Meta =
        try {
            openOriginal(context.contentResolver, uri)?.use { MetaReader.read(it) } ?: Meta()
        } catch (t: Throwable) {
            Meta()
        }

    /** Asks Android for the unredacted original (so GPS location survives) and falls back to the plain stream. */
    private fun openOriginal(resolver: ContentResolver, uri: Uri): InputStream? {
        val original = try {
            MediaStore.setRequireOriginal(uri)
        } catch (e: Exception) {
            uri
        }
        return try {
            resolver.openInputStream(original)
        } catch (e: Exception) {
            resolver.openInputStream(uri)
        }
    }

    /** Writes into Pictures/SharpScale through MediaStore (no storage permission required on Android 11+). */
    fun save(
        context: Context,
        bmp: Bitmap,
        fmt: OutFormat,
        quality: Int,
        baseName: String,
        meta: Meta?,
        keepMetadata: Boolean,
        keepCredentials: Boolean,
    ): SaveResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$baseName.${fmt.ext}")
            put(MediaStore.MediaColumns.MIME_TYPE, fmt.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SharpScale")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create the output file")
        try {
            val toWrite = if (fmt == OutFormat.JPEG && bmp.hasAlpha()) flattenOnWhite(bmp) else bmp
            val q = if (fmt.usesQuality) quality.coerceIn(1, 100) else 100
            val m = meta ?: Meta()
            val useMeta = !m.isEmpty() && (keepMetadata || keepCredentials)
            var kept = ""
            var notes: List<String> = emptyList()

            val stream = resolver.openOutputStream(uri) ?: throw IOException("Could not open the output file")
            if (!useMeta) {
                stream.use { out ->
                    if (!toWrite.compress(fmt.format, q, out)) throw IOException("The image encoder failed")
                }
            } else {
                // Encode to a temp file first, then stream it into place with the metadata inserted in the header.
                val tmp = File.createTempFile("sharpscale", ".tmp", context.cacheDir)
                try {
                    FileOutputStream(tmp).use { fo ->
                        if (!toWrite.compress(fmt.format, q, fo)) throw IOException("The image encoder failed")
                    }
                    val opts = MetaWriter.Options().also {
                        it.keepMetadata = keepMetadata
                        it.keepCredentials = keepCredentials
                        it.hasAlpha = toWrite.hasAlpha()
                        it.width = toWrite.width
                        it.height = toWrite.height
                    }
                    stream.use { raw ->
                        BufferedOutputStream(raw, 1 shl 16).use { buffered ->
                            FileInputStream(tmp).use { input ->
                                val r = MetaWriter.transfer(input, buffered, fmt.container, m, opts)
                                kept = r.keptSummary()
                                notes = r.notes
                            }
                        }
                    }
                } finally {
                    tmp.delete()
                }
            }
            if (toWrite !== bmp) toWrite.recycle()
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return SaveResult(uri, kept, notes)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }

    /** JPEG has no alpha: composite over white instead of letting transparent pixels turn black. */
    private fun flattenOnWhite(src: Bitmap): Bitmap {
        val copy = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(copy).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
        copy.setHasAlpha(false)
        return copy
    }
}
