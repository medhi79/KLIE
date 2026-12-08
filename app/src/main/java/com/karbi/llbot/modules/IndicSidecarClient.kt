package com.karbi.llbot.modules

import android.content.Context
import com.karbi.llbot.data.KarbiRepository
import com.karbi.llbot.model.SideLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

class IndicSidecarClient(
    private val context: Context,
    private val repo: KarbiRepository,
    private val onnxManager: OnnxModelManager
) {

    private val cacheFile = File(context.filesDir, "indic_learned_cache.json")
    private val learnedCache = ConcurrentHashMap<String, String>()
    private val onnxEngine = OnnxIndicEngine(onnxManager.modelDir)

    private val cacheVersionFile = File(context.filesDir, "indic_cache_v2.marker")

    init {
        runCatching {
            if (!cacheVersionFile.exists()) {
                if (cacheFile.exists()) cacheFile.delete()
                cacheVersionFile.writeText("v2")
            }
        }
        runCatching {
            if (cacheFile.exists()) {
                val obj = JSONObject(cacheFile.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) learnedCache[k] = v
                }
            }
        }
    }

    fun resetOnnxEngine() {
        onnxEngine.reset()
    }

    private val offlineAssamese: Map<String, String> by lazy {
        val map = LinkedHashMap<String, String>()
        runCatching {
            val raw = context.assets.open("offline_assamese.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "").trim()
                if (k.isNotBlank() && v.isNotBlank()) map[k.lowercase()] = v
            }
        }
        for (s in repo.verifiedSentences) {
            val en = s.english.trim().lowercase().trimEnd('.', '!', '?').trim()
            val asm = s.assamese.trim()
            if (en.isNotEmpty() && asm.isNotEmpty() && !map.containsKey(en)) map[en] = asm
        }
        for (e in repo.tier1Lexicon) {
            val en = e.english.trim().lowercase()
            val asm = e.assamese.trim()
            if (en.isNotEmpty() && asm.isNotEmpty() && !map.containsKey(en)) map[en] = asm
        }
        map
    }

    private val offlinePacks: Map<String, Map<String, String>> by lazy {
        val outer = LinkedHashMap<String, Map<String, String>>()
        runCatching {
            val raw = context.assets.open("indic_offline_packs.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(raw)
            val langs = root.keys()
            while (langs.hasNext()) {
                val code = langs.next()
                val inner = LinkedHashMap<String, String>()
                val obj = root.getJSONObject(code)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    inner[k.lowercase()] = obj.optString(k, "").trim()
                }
                outer[code] = inner
            }
        }
        outer
    }

    private fun saveToCache(langCode: String, normEn: String, translation: String) {
        learnedCache["$langCode|$normEn"] = translation
        runCatching {
            val obj = JSONObject()
            for ((k, v) in learnedCache) obj.put(k, v)
            cacheFile.writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    fun cachedCount(): Int = learnedCache.size

    suspend fun translate(
        englishText: String,
        lang: SideLanguage,
        apiUrl: String,
        offlineOnly: Boolean = false
    ): String? {
        if (lang == SideLanguage.OFF) return null
        val norm = englishText.trim().lowercase().trimEnd('.', '!', '?').trim()

        // 1. Offline Assamese dictionary (2,212+ entries)
        if (lang == SideLanguage.ASSAMESE) {
            offlineAssamese[norm]?.let { return it }
        }

        // 2. Offline starter packs (Hindi, Bengali, Bodo, etc.)
        offlinePacks[lang.code]?.get(norm)?.let { return it }

        // 3. Previously cached translations (saved offline automatically)
        learnedCache["${lang.code}|$norm"]?.let { return it }

        // 4. On-device offline INT8 ONNX IndicTrans2 (if downloaded post-install)
        if (onnxManager.isModelReady()) {
            val onnxOut = withContext(Dispatchers.Default) {
                onnxEngine.translate(englishText, lang.code)
            }
            if (!onnxOut.isNullOrBlank()) {
                saveToCache(lang.code, norm, onnxOut)
                return onnxOut
            }
        }

        if (offlineOnly) {
            return "Offline mode: download ONNX (219 MB) or not in local ${lang.shortName} cache yet"
        }

        // 5. Live Online IndicTrans2 Colab server (auto-caches result for future offline use)
        val cleanUrl = apiUrl.trim()
        if (cleanUrl.isBlank()) {
            return "Offline: download ONNX (219 MB) or add Colab URL for live ${lang.shortName}"
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                val payload = JSONObject().apply {
                    put("text", englishText)
                    put("tgt_lang", lang.code)
                }.toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val out = JSONObject(body).optString("translation", "").takeIf { it.isNotBlank() }
                    if (out != null) saveToCache(lang.code, norm, out)
                    out
                } else {
                    "Colab server error (${conn.responseCode})"
                }
            }.getOrElse { "Offline / Colab unreachable (not in local cache)" }
        }
    }
}
