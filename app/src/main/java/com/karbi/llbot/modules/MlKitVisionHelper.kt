package com.karbi.llbot.modules

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

sealed class MlKitScanResult {
    data class Success(
        val detectedEnglish: String,
        val scanType: String,
        val detail: String
    ) : MlKitScanResult()

    data class Failure(val reason: String) : MlKitScanResult()
}

class MlKitVisionHelper(private val context: Context) {

    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val imageLabeler by lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.40f)
                .build()
        )
    }

    suspend fun analyzeImage(uri: Uri): MlKitScanResult = withContext(Dispatchers.IO) {
        val loaded = runCatching { loadScaledBitmap(uri, 1280) }
            .getOrElse { return@withContext MlKitScanResult.Failure("Image load error: ${it.message}") }
            ?: return@withContext MlKitScanResult.Failure("Captured photo was empty or unreadable.")

        val (bitmap, rotation) = loaded
        try {
            val image = InputImage.fromBitmap(bitmap, rotation)
            val (ocrText, ocrErr) = recognizeText(image)
            val (labels, labelErr) = labelImage(image)

            val cleanedOcr = ocrText
                ?.lines()
                ?.map { it.trim() }
                ?.filter { it.count { ch -> ch.isLetter() } >= 2 }
                ?.joinToString(" ")
                ?.replace(Regex("\\s+"), " ")
                ?.take(120)
                ?.trim()
                .orEmpty()

            if (cleanedOcr.length >= 2) {
                val topObj = labels.firstOrNull()?.first
                val detail = if (topObj != null) "OCR Text • Also seen: $topObj" else "Offline Text OCR"
                return@withContext MlKitScanResult.Success(cleanedOcr, "ML Kit OCR", detail)
            }

            if (labels.isNotEmpty()) {
                val generic = setOf("room", "wall", "floor", "pattern", "material", "space", "surface", "darkness", "monochrome")
                val preferred = labels.firstOrNull { it.first.lowercase() !in generic } ?: labels.first()
                val summary = labels.take(3).joinToString(", ") { "${it.first} (${(it.second * 100).toInt()}%)" }
                return@withContext MlKitScanResult.Success(preferred.first, "ML Kit Object Scan", "Detected: $summary")
            }

            if (ocrErr != null || labelErr != null) {
                return@withContext MlKitScanResult.Failure(
                    "ML Kit error — OCR: ${ocrErr ?: "none"} | Object: ${labelErr ?: "none"}"
                )
            }

            MlKitScanResult.Failure(
                "No text or object detected (${bitmap.width}x${bitmap.height}). Point at printed text or a clear object in good light."
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun loadScaledBitmap(uri: Uri, maxDim: Int): Pair<Bitmap, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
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
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text to null)
                }
                .addOnFailureListener { e ->
                    if (cont.isActive) cont.resume(null to (e.message ?: e::class.java.simpleName))
                }
        }.onFailure { e ->
            if (cont.isActive) cont.resume(null to (e.message ?: e::class.java.simpleName))
        }
    }

    private suspend fun labelImage(image: InputImage): Pair<List<Pair<String, Float>>, String?> = suspendCancellableCoroutine { cont ->
        runCatching {
            imageLabeler.process(image)
                .addOnSuccessListener { list ->
                    val ranked = list
                        .sortedByDescending { it.confidence }
                        .map { it.text.trim() to it.confidence }
                        .filter { it.first.isNotBlank() }
                    if (cont.isActive) cont.resume(ranked to null)
                }
                .addOnFailureListener { e ->
                    if (cont.isActive) cont.resume(emptyList<Pair<String, Float>>() to (e.message ?: e::class.java.simpleName))
                }
        }.onFailure { e ->
            if (cont.isActive) cont.resume(emptyList<Pair<String, Float>>() to (e.message ?: e::class.java.simpleName))
        }
    }

    fun close() {
        runCatching { textRecognizer.close() }
        runCatching { imageLabeler.close() }
    }
}
