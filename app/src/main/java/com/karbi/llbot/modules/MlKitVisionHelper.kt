package com.karbi.llbot.modules

import android.content.Context
import android.net.Uri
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

    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val imageLabeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder()
            .setConfidenceThreshold(0.62f)
            .build()
    )

    suspend fun analyzeImage(uri: Uri): MlKitScanResult = withContext(Dispatchers.IO) {
        val image = runCatching { InputImage.fromFilePath(context, uri) }
            .getOrElse { return@withContext MlKitScanResult.Failure("Could not load image: ${it.message}") }

        val ocrText = recognizeText(image)
        val labels = labelImage(image)

        val cleanedOcr = ocrText
            ?.lines()
            ?.map { it.trim() }
            ?.filter { it.count { ch -> ch.isLetter() } >= 2 }
            ?.joinToString(" ")
            ?.replace(Regex("\\s+"), " ")
            ?.take(120)
            ?.trim()
            .orEmpty()

        if (cleanedOcr.length >= 3) {
            val topObj = labels.firstOrNull()?.first
            val detail = if (topObj != null) "OCR Text • Also seen: $topObj" else "Offline Text OCR"
            return@withContext MlKitScanResult.Success(cleanedOcr, "ML Kit OCR", detail)
        }

        if (labels.isNotEmpty()) {
            val best = labels.first().first
            val summary = labels.take(3).joinToString(", ") { "${it.first} (${(it.second * 100).toInt()}%)" }
            return@withContext MlKitScanResult.Success(best, "ML Kit Object Scan", "Detected: $summary")
        }

        MlKitScanResult.Failure("No clear text or object detected. Try better lighting or move closer.")
    }

    private suspend fun recognizeText(image: InputImage): String? = suspendCancellableCoroutine { cont ->
        textRecognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result.text)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
    }

    private suspend fun labelImage(image: InputImage): List<Pair<String, Float>> = suspendCancellableCoroutine { cont ->
        imageLabeler.process(image)
            .addOnSuccessListener { list ->
                val ranked = list
                    .sortedByDescending { it.confidence }
                    .map { it.text.trim() to it.confidence }
                    .filter { it.first.isNotBlank() }
                if (cont.isActive) cont.resume(ranked)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(emptyList())
            }
    }

    fun close() {
        runCatching { textRecognizer.close() }
        runCatching { imageLabeler.close() }
    }
}
