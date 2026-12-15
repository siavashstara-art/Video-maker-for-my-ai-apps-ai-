package com.example.afrina.core.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlin.math.max

/**
 * Memory-bounded Android image validator & decoder.
 * Validates dimensions and format via bounds-only pass before decoding downsampled bitmaps
 * and normalizing EXIF orientation so mid-range devices never hold full-res photos in RAM.
 */
object AndroidImageDecoder {

    private val SUPPORTED_IMAGE_MIMES = setOf(
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp",
        "image/heic",
        "image/heif",
    )

    fun probeAndValidateImage(
        context: Context,
        item: VideoImageItem,
    ): Result<ValidatedImageMetadata> = runCatching {
        val uri = Uri.parse(item.uriString)
        val resolver = context.contentResolver
        val reportedMime = resolver.getType(uri)?.lowercase()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: throw IllegalArgumentException("Unable to open selected image: ${item.uriString}")

        val detectedMime = bounds.outMimeType?.lowercase() ?: reportedMime
            ?: throw IllegalArgumentException("Unsupported or unreadable image format: ${item.uriString}")

        if (detectedMime !in SUPPORTED_IMAGE_MIMES && !detectedMime.startsWith("image/")) {
            throw IllegalArgumentException("Unsupported image MIME type: $detectedMime")
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("Invalid image dimensions (${bounds.outWidth}x${bounds.outHeight})")
        }

        val orientation = readExifOrientation(context, uri)
        val swapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

        ValidatedImageMetadata(
            uriString = item.uriString,
            mimeType = detectedMime,
            width = if (swapped) bounds.outHeight else bounds.outWidth,
            height = if (swapped) bounds.outWidth else bounds.outHeight,
            caption = item.caption.trim(),
            overlayPipUriString = item.overlayPipUriString?.takeIf { it.isNotBlank() },
            overlayTag = item.overlayTag?.takeIf { it.isNotBlank() },
        )
    }

    fun decodeBoundedBitmap(
        context: Context,
        uriString: String,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap {
        val uri = Uri.parse(uriString)
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: throw IllegalStateException("Cannot open image stream: $uriString")

        val maxDesiredSide = (max(targetWidth, targetHeight) * 1.35f).toInt().coerceAtLeast(720)
        val sampleSize = computeInSampleSize(
            srcW = bounds.outWidth,
            srcH = bounds.outHeight,
            reqMaxSide = maxDesiredSide,
        )

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }

        val raw = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: throw IllegalStateException("Failed to decode image bitmap: $uriString")

        val orientation = readExifOrientation(context, uri)
        return applyExifTransform(raw, orientation)
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifTransform(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return source
        }
        val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (transformed != source) {
            source.recycle()
        }
        return transformed
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, reqMaxSide: Int): Int {
        var inSampleSize = 1
        var maxSide = max(srcW, srcH)
        while ((maxSide / inSampleSize) > reqMaxSide * 2) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
