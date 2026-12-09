package com.karbi.llbot.modules

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed class SmolVlmDownloadState {
    object NotDownloaded : SmolVlmDownloadState()
    data class Downloading(
        val percent: Int,
        val downloadedMb: Int,
        val totalMb: Int,
        val currentFile: String
    ) : SmolVlmDownloadState()
    object Ready : SmolVlmDownloadState()
    data class Error(val message: String) : SmolVlmDownloadState()
}

class SmolVlmModelManager(context: Context) {

    private val baseUrl = "https://huggingface.co/HuggingFaceTB/SmolVLM-256M-Instruct/resolve/main"
    val modelDir = File(context.filesDir, "smolvlm_256m_onnx")

    val visionEncoderFile get() = File(modelDir, "vision_encoder_q4.onnx")
    val embedTokensFile get() = File(modelDir, "embed_tokens_int8.onnx")
    val decoderFile get() = File(modelDir, "decoder_model_merged_q4.onnx")
    val tokenizerFile get() = File(modelDir, "tokenizer.json")

    private data class RemoteAsset(
        val remotePath: String,
        val localFile: File,
        val approxBytes: Long,
        val minValidBytes: Long
    )

    private fun requiredAssets(): List<RemoteAsset> = listOf(
        RemoteAsset("tokenizer.json", tokenizerFile, 3_600_000L, 100_000L),
        RemoteAsset("onnx/embed_tokens_int8.onnx", embedTokensFile, 28_500_000L, 10_000_000L),
        RemoteAsset("onnx/vision_encoder_q4.onnx", visionEncoderFile, 67_000_000L, 20_000_000L),
        RemoteAsset("onnx/decoder_model_merged_q4.onnx", decoderFile, 91_000_000L, 30_000_000L)
    )

    private val _state = MutableStateFlow<SmolVlmDownloadState>(
        if (isReady()) SmolVlmDownloadState.Ready else SmolVlmDownloadState.NotDownloaded
    )
    val state: StateFlow<SmolVlmDownloadState> = _state.asStateFlow()

    fun isReady(): Boolean = requiredAssets().all { it.localFile.exists() && it.localFile.length() >= it.minValidBytes }

    suspend fun downloadAll() = withContext(Dispatchers.IO) {
        if (isReady()) {
            _state.value = SmolVlmDownloadState.Ready
            return@withContext
        }
        try {
            modelDir.mkdirs()
            val assets = requiredAssets()
            val estimatedTotal = assets.sumOf { it.approxBytes }
            var completedBytes = 0L

            for (asset in assets) {
                if (asset.localFile.exists() && asset.localFile.length() >= asset.minValidBytes) {
                    completedBytes += asset.localFile.length()
                    continue
                }
                val tmp = File(modelDir, "${asset.localFile.name}.tmp")
                if (tmp.exists()) tmp.delete()

                val conn = openWithRedirects("$baseUrl/${asset.remotePath}")
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code downloading ${asset.localFile.name}")
                    }
                    val fileTotal = conn.contentLengthLong.takeIf { it > 0 } ?: asset.approxBytes
                    val totalBytes = maxOf(estimatedTotal, completedBytes + fileTotal)
                    var fileRead = 0L

                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { output ->
                            val buf = ByteArray(64 * 1024)
                            var lastEmit = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                fileRead += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 200L) {
                                    lastEmit = now
                                    val done = completedBytes + fileRead
                                    val pct = ((done * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                    _state.value = SmolVlmDownloadState.Downloading(
                                        percent = pct,
                                        downloadedMb = (done / (1024 * 1024)).toInt(),
                                        totalMb = (totalBytes / (1024 * 1024)).toInt().coerceAtLeast(1),
                                        currentFile = asset.localFile.name
                                    )
                                }
                            }
                        }
                    }

                    if (tmp.length() < asset.minValidBytes) {
                        tmp.delete()
                        throw IllegalStateException("Incomplete download for ${asset.localFile.name}")
                    }
                    if (asset.localFile.exists()) asset.localFile.delete()
                    if (!tmp.renameTo(asset.localFile)) {
                        tmp.copyTo(asset.localFile, overwrite = true)
                        tmp.delete()
                    }
                    completedBytes += asset.localFile.length()
                } finally {
                    conn.disconnect()
                }
            }

            if (isReady()) {
                _state.value = SmolVlmDownloadState.Ready
            } else {
                _state.value = SmolVlmDownloadState.Error("Downloaded files failed validation.")
            }
        } catch (e: Exception) {
            _state.value = SmolVlmDownloadState.Error(e.message ?: "SmolVLM download failed")
        }
    }

    private fun openWithRedirects(startUrl: String, maxRedirects: Int = 8): HttpURLConnection {
        var current = startUrl
        repeat(maxRedirects) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "KLIE-Android/1.0")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Empty redirect location")
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects for $startUrl")
    }

    fun deleteModel() {
        runCatching { modelDir.deleteRecursively() }
        _state.value = SmolVlmDownloadState.NotDownloaded
    }
}
