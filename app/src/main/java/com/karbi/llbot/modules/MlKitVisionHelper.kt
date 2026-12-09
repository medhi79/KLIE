package com.karbi.llbot.modules

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

sealed class VisionScanResult {
    data class Success(
        val detectedEnglish: String,
        val scanType: String,
        val detail: String
    ) : VisionScanResult()

    data class Failure(val reason: String) : VisionScanResult()
}

class MlKitVisionHelper(private val context: Context) {

    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun scanTextOnly(uri: Uri): VisionScanResult = withContext(Dispatchers.IO) {
        val loaded = runCatching { loadScaledBitmap(uri, 1600) }
            .getOrElse { return@withContext VisionScanResult.Failure("Image load error: ${it.message}") }
            ?: return@withContext VisionScanResult.Failure("Captured photo was empty or unreadable.")

        val (bitmap, rotation) = loaded
        try {
            val image = InputImage.fromBitmap(bitmap, rotation)
            val (ocrText, ocrErr) = recognizeText(image)

            val cleanedOcr = ocrText
                ?.lines()
                ?.map { it.trim() }
                ?.filter { it.count { ch -> ch.isLetter() } >= 2 }
                ?.joinToString(" ")
                ?.replace(Regex("\\s+"), " ")
                ?.take(160)
                ?.trim()
                .orEmpty()

            if (cleanedOcr.length >= 2) {
                return@withContext VisionScanResult.Success(cleanedOcr, "ML Kit OCR", "Offline Text Recognition")
            }
            if (ocrErr != null) {
                return@withContext VisionScanResult.Failure("ML Kit OCR error: $ocrErr")
            }
            VisionScanResult.Failure("No clear printed text detected. Hold steady over printed text in good lighting.")
        } finally {
            bitmap.recycle()
        }
    }

    private fun loadScaledBitmap(uri: Uri, maxDim: Int): Pair<Bitmap, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val rotation = readExifRotation(uri)
        return bitmap to rotation
    }

    private fun readExifRotation(uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    private suspend fun recognizeText(image: InputImage): Pair<String?, String?> = suspendCancellableCoroutine { cont ->
        runCatching {
            textRecognizer.process(image)
                .addOnSuccessListener { res -> if (cont.isActive) cont.resume(res.text to null) }
                .addOnFailureListener { e -> if (cont.isActive) cont.resume(null to (e.message ?: e::class.java.simpleName)) }
        }.onFailure { e ->
            if (cont.isActive) cont.resume(null to (e.message ?: e::class.java.simpleName))
        }
    }

    fun close() {
        runCatching { textRecognizer.close() }
    }
}
