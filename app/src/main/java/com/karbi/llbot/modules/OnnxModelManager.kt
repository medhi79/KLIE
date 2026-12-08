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

sealed class OnnxDownloadState {
    data object NotDownloaded : OnnxDownloadState()
    data class Downloading(val percent: Int, val downloadedMb: Int, val totalMb: Int) : OnnxDownloadState()
    data object Extracting : OnnxDownloadState()
    data object Ready : OnnxDownloadState()
    data class Error(val message: String) : OnnxDownloadState()
}

class OnnxModelManager(private val context: Context) {

    companion object {
        const val ONNX_BUNDLE_URL =
            "https://huggingface.co/medhi79/indictrans2-en-indic-int8-onnx/resolve/main/indictrans2_en_indic_int8_onnx.zip"
    }

    val modelDir = File(context.filesDir, "indic_onnx")

    private val _state = MutableStateFlow<OnnxDownloadState>(
        if (isModelReady()) OnnxDownloadState.Ready else OnnxDownloadState.NotDownloaded
    )
    val state: StateFlow<OnnxDownloadState> = _state.asStateFlow()

    fun isModelReady(): Boolean {
        val required = listOf(
            "encoder_int8.onnx",
            "decoder_int8.onnx",
            "model.SRC",
            "dict.SRC.json",
            "dict.TGT.json"
        )
        return required.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0L } }
    }

    suspend fun downloadAndExtract() {
        if (_state.value is OnnxDownloadState.Downloading || _state.value is OnnxDownloadState.Extracting) return
        withContext(Dispatchers.IO) {
            val tmpZip = File(context.cacheDir, "indictrans2_int8_onnx.zip.tmp")
            try {
                _state.value = OnnxDownloadState.Downloading(0, 0, 219)
                val url = URL(ONNX_BUNDLE_URL)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 20_000
                    readTimeout = 60_000
                }
                if (conn.responseCode !in 200..299) {
                    _state.value = OnnxDownloadState.Error("HTTP ${conn.responseCode}")
                    return@withContext
                }
                val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: 218_700_000L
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
                            _state.value = OnnxDownloadState.Downloading(pct, dlMb, totalMb)
                        }
                    }
                }

                _state.value = OnnxDownloadState.Extracting
                if (modelDir.exists()) modelDir.deleteRecursively()
                modelDir.mkdirs()

                ZipInputStream(BufferedInputStream(FileInputStream(tmpZip), 65_536)).use { zis ->
                    var entry = zis.nextEntry
                    val canonicalRoot = modelDir.canonicalPath + File.separator
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val outFile = File(modelDir, File(entry.name).name)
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
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                tmpZip.delete()

                _state.value = if (isModelReady()) {
                    OnnxDownloadState.Ready
                } else {
                    OnnxDownloadState.Error("Incomplete model files after extraction")
                }
            } catch (e: Exception) {
                tmpZip.delete()
                _state.value = OnnxDownloadState.Error(e.message ?: "Download failed")
            }
        }
    }

    fun deleteModel() {
        runCatching {
            if (modelDir.exists()) modelDir.deleteRecursively()
        }
        _state.value = OnnxDownloadState.NotDownloaded
    }
}
