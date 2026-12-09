package com.karbi.llbot.modules

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class GeminiVisionHelper(private val context: Context) {

    private val models = listOf("gemini-2.5-flash", "gemini-2.0-flash")

    suspend fun identifyObject(uri: Uri, apiKey: String): VisionScanResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext VisionScanResult.Failure("No Gemini API key configured.")
        }
        val jpegBytes = runCatching { encodeDownscaledJpeg(uri, 768) }
            .getOrElse { return@withContext VisionScanResult.Failure("Could not prepare photo: ${it.message}") }
            ?: return@withContext VisionScanResult.Failure("Captured photo was empty.")

        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val prompt = "Identify the single main physical object in this photo. Reply ONLY with 1 to 3 simple lowercase English words (for example: red pen, black backpack, water bottle, two pens). No punctuation, no sentences, no explanation."

        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", prompt))
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", b64)
                    }))
                })
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.1)
                put("maxOutputTokens", 16)
            })
        }.toString()

        var lastError = "Gemini Vision request failed."
        for (model in models) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$cleanKey"
            val attempt = runCatching { postJson(url, body) }
            val resp = attempt.getOrNull()
            if (resp != null) {
                val text = extractText(resp)
                if (!text.isNullOrBlank()) {
                    val cleaned = cleanObjectPhrase(text)
                    if (cleaned.isNotBlank()) {
                        return@withContext VisionScanResult.Success(
                            detectedEnglish = cleaned,
                            scanType = "Gemini Vision",
                            detail = "Hybrid English Object ID → Offline Karbi"
                        )
                    }
                }
            } else {
                lastError = attempt.exceptionOrNull()?.message ?: lastError
            }
        }
        VisionScanResult.Failure(lastError)
    }

    private fun postJson(urlStr: String, payload: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("Gemini HTTP $code")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun extractText(rawJson: String): String? = runCatching {
        val root = JSONObject(rawJson)
        val parts = root.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
        buildString {
            for (i in 0 until parts.length()) {
                val t = parts.getJSONObject(i).optString("text", "")
                if (t.isNotBlank()) append(t).append(' ')
            }
        }.trim()
    }.getOrNull()

    private fun cleanObjectPhrase(raw: String): String = raw
        .replace(Regex("^(this is |it is |the main object is |a |an |the )", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[^a-zA-Z0-9\\s-]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .split(" ")
        .take(4)
        .joinToString(" ")

    private fun encodeDownscaledJpeg(uri: Uri, maxDim: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rot = readExifRotation(uri)
        val oriented = if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { raw.recycle() }
        } else raw

        val scale = minOf(1f, maxDim.toFloat() / maxOf(oriented.width, oriented.height).toFloat())
        val finalBmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                oriented,
                (oriented.width * scale).toInt().coerceAtLeast(1),
                (oriented.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { oriented.recycle() }
        } else oriented

        return try {
            ByteArrayOutputStream().use { out ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                out.toByteArray()
            }
        } finally {
            finalBmp.recycle()
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { s ->
                when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }
}
