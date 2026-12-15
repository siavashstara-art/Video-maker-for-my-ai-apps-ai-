package com.example.afrina.core.image

import android.graphics.BitmapFactory
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Verifies that generated image outputs actually exist on disk, exceed minimum byte thresholds,
 * decode into real bitmap pixels with positive dimensions, and carry a SHA-256 integrity digest.
 */
class AndroidImageGenerationOutputVerifier : ImageGenerationOutputVerifier {

    override fun verify(file: File, outputUriString: String): Result<ImageOutputMetadata> = runCatching {
        require(file.exists() && file.isFile) {
            "Generated image file does not exist on disk."
        }
        val sizeBytes = file.length()
        require(sizeBytes > ImageGenerationLimits.MIN_VERIFIED_IMAGE_BYTES) {
            "Generated image file is empty or corrupted ($sizeBytes bytes)."
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        val mimeType = bounds.outMimeType
        require(width > 0 && height > 0 && !mimeType.isNullOrBlank()) {
            "Generated image header could not be decoded as a valid bitmap."
        }

        val decodedBitmap = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw IllegalStateException("Generated image pixels could not be decoded.")
        try {
            require(decodedBitmap.width > 0 && decodedBitmap.height > 0) {
                "Decoded bitmap has zero dimensions."
            }
        } finally {
            decodedBitmap.recycle()
        }

        val sha256 = computeSha256Hex(file)
        ImageOutputMetadata(
            outputUriString = outputUriString,
            filePath = file.absolutePath,
            fileSizeBytes = sizeBytes,
            width = width,
            height = height,
            mimeType = mimeType,
            sha256Hex = sha256,
            verifiedAtEpochMs = System.currentTimeMillis(),
        )
    }

    private fun computeSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        FileInputStream(file).use { input ->
            var read = input.read(buffer)
            while (read >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read)
                }
                read = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
