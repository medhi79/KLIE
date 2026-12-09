package com.karbi.llbot.modules

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

sealed class MiniMindDownloadState {
    data object NotDownloaded : MiniMindDownloadState()
    data class Downloading(val percent: Int, val downloadedMb: Int, val totalMb: Int) : MiniMindDownloadState()
    data object Extracting : MiniMindDownloadState()
    data object Ready : MiniMindDownloadState()
    data class Error(val message: String) : MiniMindDownloadState()
}

class MiniMindModelManager(private val context: Context) {

    companion object {
        const val DEFAULT_MINIMIND_URL =
            "https://github.com/medhi79/KLIE/releases/download/assets-20261208_153206/klie_android_assets_20261208_153206.zip"
    }

    val modelDir = File(context.filesDir, "models/minimind_3v")

    private val _state = MutableStateFlow<MiniMindDownloadState>(
        if (isModelReady()) MiniMindDownloadState.Ready else MiniMindDownloadState.NotDownloaded
    )
    val state: StateFlow<MiniMindDownloadState> = _state.asStateFlow()

    fun isModelReady(): Boolean {
        val required = listOf("embed_tokens_int8.onnx", "minimind_lm_int8.onnx", "tokenizer.json")
        return required.all { File(modelDir, it).let { f -> f.exists() && f.length() > 100L } }
    }

    fun hasVisionEncoder(): Boolean =
        modelDir.listFiles()?.any {
            it.name.contains("vision", ignoreCase = true) &&
                it.name.endsWith(".onnx", ignoreCase = true) &&
                it.length() > 100L
        } == true

    suspend fun downloadAndExtract(bundleUrl: String = DEFAULT_MINIMIND_URL) {
        if (_state.value is MiniMindDownloadState.Downloading || _state.value is MiniMindDownloadState.Extracting) return
        withContext(Dispatchers.IO) {
            val tmpZip = File(context.cacheDir, "minimind_3v_int8.zip.tmp")
            try {
                _state.value = MiniMindDownloadState.Downloading(0, 0, 138)
                val url = URL(bundleUrl.trim().ifEmpty { DEFAULT_MINIMIND_URL })
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 20_000
                    readTimeout = 60_000
                }
                if (conn.responseCode !in 200..299) {
                    _state.value = MiniMindDownloadState.Error("HTTP ${conn.responseCode}")
                    return@withContext
                }
                val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: 145_000_000L
                val totalMb = (totalBytes / 1_000_000L).toInt().coerceAtLeast(1)

                var downloaded = 0L
                val buf = ByteArray(65_536)
                BufferedInputStream(conn.inputStream, 65_536).use { input ->
                    FileOutputStream(tmpZip).use { out ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            out.write(buf, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            val dlMb = (downloaded / 1_000_000L).toInt()
                            _state.value = MiniMindDownloadState.Downloading(pct, dlMb, totalMb)
                        }
                    }
                }

                _state.value = MiniMindDownloadState.Extracting
                if (modelDir.exists()) modelDir.deleteRecursively()
                modelDir.mkdirs()

                ZipInputStream(BufferedInputStream(FileInputStream(tmpZip), 65_536)).use { zis ->
                    var entry = zis.nextEntry
                    val canonicalRoot = modelDir.canonicalPath + File.separator
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val baseName = File(entry.name).name
                            if (baseName.endsWith(".onnx", ignoreCase = true) || baseName.equals("tokenizer.json", ignoreCase = true)) {
                                val outFile = File(modelDir, baseName)
                                if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                                    FileOutputStream(outFile).use { fos ->
                                        while (true) {
                                            val read = zis.read(buf)
                                            if (read == -1) break
                                            fos.write(buf, 0, read)
                                        }
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                tmpZip.delete()

                _state.value = if (isModelReady()) {
                    MiniMindDownloadState.Ready
                } else {
                    MiniMindDownloadState.Error("MiniMind-3V ONNX files missing after extraction")
                }
            } catch (e: Exception) {
                tmpZip.delete()
                _state.value = MiniMindDownloadState.Error(e.message ?: "Download failed")
            }
        }
    }

    fun deleteModel() {
        runCatching { if (modelDir.exists()) modelDir.deleteRecursively() }
        _state.value = MiniMindDownloadState.NotDownloaded
    }
}
