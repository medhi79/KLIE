package com.karbi.llbot.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed class VoiceDownloadState {
    data object NotDownloaded : VoiceDownloadState()
    data class Downloading(val percent: Int, val downloadedMb: Int, val totalMb: Int) : VoiceDownloadState()
    data object Extracting : VoiceDownloadState()
    data object Ready : VoiceDownloadState()
    data class Error(val message: String) : VoiceDownloadState()
}

class VoiceModelManager(private val context: Context) {

    companion object {
        const val PARADEE_ONNX_URL =
            "https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.3/resolve/main/onnx/paradee_int8.onnx"
        const val PARADEE_CONFIG_URL =
            "https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.3/resolve/main/config.json"
        const val PARADEE_CONFIG_ALT_URL =
            "https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.3/resolve/main/onnx/config.json"

        const val INDIC_TINY_AS_BASE =
            "https://huggingface.co/sulabhkatiyar/indic-tiny-tts-assamese/resolve/main"
    }

    val paradeeDir = File(context.filesDir, "paradee")
    val indicTinyAsDir = File(context.filesDir, "indic_tiny_as")

    private val _paradeeState = MutableStateFlow<VoiceDownloadState>(
        if (isParadeeReady()) VoiceDownloadState.Ready else VoiceDownloadState.NotDownloaded
    )
    val paradeeState: StateFlow<VoiceDownloadState> = _paradeeState.asStateFlow()

    private val _indicTinyAsState = MutableStateFlow<VoiceDownloadState>(
        if (isIndicTinyAsReady()) VoiceDownloadState.Ready else VoiceDownloadState.NotDownloaded
    )
    val indicTinyAsState: StateFlow<VoiceDownloadState> = _indicTinyAsState.asStateFlow()

    fun isParadeeReady(): Boolean {
        val onnx = File(paradeeDir, "paradee_int8.onnx")
        val cfg = File(paradeeDir, "config.json")
        return onnx.exists() && onnx.length() > 100_000L && cfg.exists() && cfg.length() > 100L
    }

    fun isIndicTinyAsReady(): Boolean {
        val required = listOf("config.json", "text_encoder.onnx", "flow_decoder.onnx", "vocoder.onnx")
        return required.all { File(indicTinyAsDir, it).let { f -> f.exists() && f.length() > 1_000L } }
    }

    suspend fun downloadParadee() {
        if (_paradeeState.value is VoiceDownloadState.Downloading) return
        withContext(Dispatchers.IO) {
            try {
                paradeeDir.mkdirs()
                val cfgOut = File(paradeeDir, "config.json")
                val onnxOut = File(paradeeDir, "paradee_int8.onnx")

                _paradeeState.value = VoiceDownloadState.Downloading(0, 0, 9)
                if (!downloadFile(PARADEE_CONFIG_URL, cfgOut, null)) {
                    if (!downloadFile(PARADEE_CONFIG_ALT_URL, cfgOut, null)) {
                        _paradeeState.value = VoiceDownloadState.Error("Failed to fetch Paradee config.json")
                        return@withContext
                    }
                }
                val ok = downloadFile(PARADEE_ONNX_URL, onnxOut) { bytesRead, _ ->
                    val tot = 8_500_000L
                    val pct = ((bytesRead * 100L) / tot).toInt().coerceIn(0, 100)
                    _paradeeState.value = VoiceDownloadState.Downloading(pct, (bytesRead / 1_000_000L).toInt(), 9)
                }
                _paradeeState.value = if (ok && isParadeeReady()) {
                    VoiceDownloadState.Ready
                } else {
                    VoiceDownloadState.Error("Paradee download incomplete")
                }
            } catch (e: Exception) {
                _paradeeState.value = VoiceDownloadState.Error(e.message ?: "Download failed")
            }
        }
    }

    suspend fun downloadIndicTinyAs() {
        if (_indicTinyAsState.value is VoiceDownloadState.Downloading) return
        withContext(Dispatchers.IO) {
            try {
                indicTinyAsDir.mkdirs()
                val totalExpectedBytes = 91_015_127L
                val totalMb = 91
                var accumulatedBytes = 0L

                val files = listOf(
                    "config.json" to "config.json",
                    "onnx/text_encoder.onnx" to "text_encoder.onnx",
                    "onnx/flow_decoder.onnx" to "flow_decoder.onnx",
                    "onnx/vocoder.onnx" to "vocoder.onnx"
                )

                _indicTinyAsState.value = VoiceDownloadState.Downloading(0, 0, totalMb)
                for ((remoteRel, localName) in files) {
                    val dest = File(indicTinyAsDir, localName)
                    var fileBytes = 0L
                    val ok = downloadFile("$INDIC_TINY_AS_BASE/$remoteRel", dest) { curBytes, _ ->
                        fileBytes = curBytes
                        val combined = accumulatedBytes + curBytes
                        val pct = ((combined * 100L) / totalExpectedBytes).toInt().coerceIn(0, 100)
                        _indicTinyAsState.value = VoiceDownloadState.Downloading(
                            pct,
                            (combined / 1_000_000L).toInt(),
                            totalMb
                        )
                    }
                    if (!ok) {
                        _indicTinyAsState.value = VoiceDownloadState.Error("Failed downloading $localName")
                        return@withContext
                    }
                    accumulatedBytes += fileBytes.coerceAtLeast(dest.length())
                }

                _indicTinyAsState.value = if (isIndicTinyAsReady()) {
                    VoiceDownloadState.Ready
                } else {
                    VoiceDownloadState.Error("Incomplete Indic Tiny TTS files")
                }
            } catch (e: Exception) {
                _indicTinyAsState.value = VoiceDownloadState.Error(e.message ?: "Download failed")
            }
        }
    }

    fun deleteParadee() {
        runCatching { if (paradeeDir.exists()) paradeeDir.deleteRecursively() }
        _paradeeState.value = VoiceDownloadState.NotDownloaded
    }

    fun deleteIndicTinyAs() {
        runCatching { if (indicTinyAsDir.exists()) indicTinyAsDir.deleteRecursively() }
        _indicTinyAsState.value = VoiceDownloadState.NotDownloaded
    }

    private fun downloadFile(
        urlStr: String,
        dest: File,
        onProgress: ((Long, Long) -> Unit)?
    ): Boolean {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
        }
        if (conn.responseCode !in 200..299) return false
        val total = conn.contentLengthLong.takeIf { it > 0L } ?: 1L
        val buf = ByteArray(65_536)
        var downloaded = 0L
        BufferedInputStream(conn.inputStream, 65_536).use { input ->
            FileOutputStream(dest).use { out ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    out.write(buf, 0, read)
                    downloaded += read
                    onProgress?.invoke(downloaded, total)
                }
            }
        }
        return true
    }
}
