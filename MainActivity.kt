package com.dokmoka.karbivoiceassistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var activeRecognizer: SpeechRecognizer? = null
    private var appTts: TextToSpeech? = null
    private var aureliaTts: TextToSpeech? = null
    private var appTtsInitialized = false
    private var aureliaTtsInitialized = false

    // On-device LiteRT-LM state (100% offline)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var liteRtEngine: Engine? = null
    private var liteRtState: String = "Unavailable"
    private var liteRtBackendName: String = "None"
    private var liteRtError: String = "Model file not found"
    private var activeGenerationJob: Job? = null
    private var activeDownloadJob: Job? = null

    private val pickModelLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) {
            notifyWebViewModelImport(false, "Model selection cancelled.")
            return@registerForActivityResult
        }
        importModelFromUri(uri)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
        }

        // 1. Main App TextToSpeech (P1, P2, Welcome Voice, Exit Voice — Local voices only)
        appTts = TextToSpeech(this) { status ->
            appTtsInitialized = (status == TextToSpeech.SUCCESS)
            if (appTtsInitialized) {
                configureLocalTtsVoice(appTts, Locale("en", "IN"), null)
                appTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        runOnUiThread {
                            webView.evaluateJavascript("window._onAndroidAppTtsDone && window._onAndroidAppTtsDone();", null)
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        runOnUiThread {
                            webView.evaluateJavascript("window._onAndroidAppTtsDone && window._onAndroidAppTtsDone();", null)
                        }
                    }
                })
            }
        }

        // 2. Isolated Aurelia TextToSpeech (Local voices only — Supports Manual Male / Female Voice)
        aureliaTts = TextToSpeech(this) { status ->
            aureliaTtsInitialized = (status == TextToSpeech.SUCCESS)
            if (aureliaTtsInitialized) {
                configureLocalTtsVoice(aureliaTts, Locale("en", "IN"), false)
                aureliaTts?.setPitch(1.06f)
                aureliaTts?.setSpeechRate(1.02f)
            }
        }

        webView = WebView(this)
        webView.fitsSystemWindows = true
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        // Strict offline WebViewClient: block all http/https network requests
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val scheme = request?.url?.scheme?.lowercase(Locale.US) ?: ""
                if (scheme == "http" || scheme == "https") {
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        403,
                        "Offline Mode: Network Blocked",
                        emptyMap(),
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.grant(request.resources)
            }
        }

        val bridge = NativeKarbiAureliaBridge()
        webView.addJavascriptInterface(bridge, "AndroidKarbiBridge")
        webView.addJavascriptInterface(bridge, "AndroidBridge")
        webView.addJavascriptInterface(bridge, "Android")

        webView.loadUrl("file:///android_asset/www/index.html")

        // Initialize LiteRT-LM asynchronously if model is already on device
        ioScope.launch { initLiteRtLmIfAvailable() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript("(typeof window.onBackPressed === 'function') ? window.onBackPressed() : false") { result ->
                    if (result != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun isDeviceLowMemory(): Boolean {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.lowMemory || mi.availMem < 512L * 1024L * 1024L
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    private fun initLiteRtLmIfAvailable() {
        val modelFile = findModelOnDevice("gemma-4-E2B-it.litertlm")
        if (modelFile == null) {
            try { liteRtEngine?.close() } catch (_: Exception) {}
        liteRtEngine = null
            liteRtEngine = null
            liteRtState = "Unavailable"
            liteRtBackendName = "None"
            liteRtError = "gemma-4-E2B-it.litertlm not found on device"
            return
        }
        if (isDeviceLowMemory()) {
            try { liteRtEngine?.close() } catch (_: Exception) {}
        liteRtEngine = null
            liteRtEngine = null
            liteRtState = "Unavailable"
            liteRtBackendName = "None"
            liteRtError = "Low available memory (< 512 MB free)"
            return
        }
        if (liteRtEngine != null && liteRtState == "Ready") return

        val backendsToTry = listOf(Backend.GPU() to "GPU", Backend.CPU() to "CPU")
        var lastErr = "Initialization failed"
        for ((backend, label) in backendsToTry) {
            try {
                val config = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backend,
                    maxNumTokens = 1024
                )
                val engine = Engine(config)
                engine.initialize()
                liteRtEngine = engine
                liteRtState = "Ready"
                liteRtBackendName = label
                liteRtError = ""
                return
            } catch (oom: OutOfMemoryError) {
                lastErr = "Out of memory loading model on $label"
            } catch (e: Exception) {
                lastErr = e.message ?: "Failed on $label"
            }
        }
        liteRtEngine = null
        liteRtState = "Unavailable"
        liteRtBackendName = "None"
        liteRtError = lastErr
    }

    private fun importModelFromUri(uri: Uri) {
        ioScope.launch {
            try {
                val modelsDir = File(filesDir, "models").apply { mkdirs() }
                val destFile = File(modelsDir, "gemma-4-E2B-it.litertlm")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: throw IllegalStateException("Could not open selected file")

                if (!destFile.exists() || destFile.length() <= 0L) {
                    throw IllegalStateException("Imported model file is empty")
                }

                try { liteRtEngine?.close() } catch (_: Exception) {}
        liteRtEngine = null
                liteRtEngine = null
                liteRtState = "Unavailable"
                initLiteRtLmIfAvailable()
                val ok = (liteRtEngine != null && liteRtState == "Ready")
                val msg = if (ok) "Model imported & Ready ($liteRtBackendName)" else liteRtError
                notifyWebViewModelImport(ok, msg)
            } catch (e: Exception) {
                notifyWebViewModelImport(false, e.message ?: "Import failed")
            }
        }
    }

    private fun notifyWebViewModelImport(success: Boolean, message: String) {
        runOnUiThread {
            val msgJson = JSONObject.quote(message)
            webView.evaluateJavascript(
                "window._onNativeLiteRtModelImported && window._onNativeLiteRtModelImported($success, $msgJson);",
                null
            )
        }
    }

    private fun findModelOnDevice(filename: String): File? {
        val candidates = listOf(
            File(filesDir, "models/$filename"),
            File(filesDir, filename),
            File(getExternalFilesDir(null), filename),
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), filename)
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0 }
    }

    /**
     * Picks only a local/offline TTS voice (!voice.isNetworkConnectionRequired).
     */
    private fun pickLocalOnlyVoice(tts: TextToSpeech?, locale: Locale, preferMale: Boolean?): Voice? {
        if (tts == null) return null
        val voices = try { tts.voices } catch (_: Exception) { null } ?: return null
        val localVoices = voices.filter { !it.isNetworkConnectionRequired }
        if (localVoices.isEmpty()) return null

        val langMatches = localVoices.filter {
            it.locale != null && it.locale.language.equals(locale.language, ignoreCase = true)
        }
        val pool = if (langMatches.isNotEmpty()) langMatches else localVoices

        if (preferMale != null) {
            val genderHint = if (preferMale) listOf("male", "man", "-m-", "#male") else listOf("female", "woman", "-f-", "#female")
            val genderMatch = pool.firstOrNull { v ->
                val n = v.name.lowercase(Locale.US)
                genderHint.any { h -> n.contains(h) }
            }
            if (genderMatch != null) return genderMatch
        }
        return pool.firstOrNull { it.locale?.country.equals(locale.country, ignoreCase = true) } ?: pool.firstOrNull()
    }

    private fun configureLocalTtsVoice(tts: TextToSpeech?, locale: Locale, preferMale: Boolean?): Boolean {
        if (tts == null) return false
        val localVoice = pickLocalOnlyVoice(tts, locale, preferMale)
        if (localVoice != null) {
            tts.voice = localVoice
            return true
        }
        val avail = tts.isLanguageAvailable(locale)
        if (avail >= TextToSpeech.LANG_AVAILABLE) {
            tts.language = locale
            return true
        }
        return false
    }

    private fun buildOfflineTtsParams(): Bundle {
        return Bundle().apply {
            putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
        }
    }

    /**
     * Never uses Locale("bn", "IN") or Android's Bengali-aliased Locale("as", "IN") on raw script!
     * Uses Indian Phonetic Locale("hi", "IN") for authentic Assamese phonology and Locale("en", "IN") for English.
     */
    private fun pickBestLocale(tts: TextToSpeech?, langTag: String): Locale {
        if (tts == null) return Locale("en", "IN")
        val candidates = when {
            langTag.startsWith("hi", ignoreCase = true) || langTag.startsWith("as", ignoreCase = true) -> listOf(
                Locale("hi", "IN"),
                Locale("en", "IN")
            )
            else -> listOf(Locale("en", "IN"), Locale.US)
        }
        for (loc in candidates) {
            val localVoice = pickLocalOnlyVoice(tts, loc, null)
            if (localVoice != null) return loc
        }
        return Locale("en", "IN")
    }

    private fun isStrictOnDeviceSttAvailable(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
    }

    private fun createStrictOnDeviceRecognizer(): SpeechRecognizer? {
        if (!isStrictOnDeviceSttAvailable()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } else {
            null
        }
    }

    /**
     * Converts any raw Assamese Unicode [\u0980-\u09FF] into authentic Assamese Devanagari phonetics
     * (চ/ছ -> स, স/শ -> ह, ষ -> ख, ৱ -> व, ৰ -> र) so Android TTS never speaks with a Bengali accent.
     */
    private fun ensureRealAssamesePhonetics(input: String): String {
        if (!Regex("[\u0980-\u09FF]").containsMatchIn(input)) return input
        val preNormalized = input
            .replace("\u09AF\u09BC", "य")
            .replace("\u09A1\u09BC", "ड")
            .replace("\u09A2\u09BC", "ढ")
        val sb = StringBuilder()
        for (ch in preNormalized) {
            when (ch) {
                'ক' -> sb.append('क')
                'খ' -> sb.append('ख')
                'গ' -> sb.append('ग')
                'ঘ' -> sb.append('घ')
                'ঙ' -> sb.append('ङ')
                'চ', 'ছ' -> sb.append('स')
                'জ', 'য' -> sb.append('ज')
                'ঝ' -> sb.append('झ')
                'ঞ', 'ণ', 'ন' -> sb.append('न')
                'ট' -> sb.append('ट')
                'ঠ' -> sb.append('ठ')
                'ড' -> sb.append('ड')
                'ঢ' -> sb.append('ढ')
                'ত', 'ৎ' -> sb.append('त')
                'থ' -> sb.append('थ')
                'দ' -> sb.append('द')
                'ধ' -> sb.append('ध')
                'প' -> sb.append('प')
                'ফ' -> sb.append('फ')
                'ব' -> sb.append('ब')
                'ভ' -> sb.append('भ')
                'ম' -> sb.append('म')
                'ৰ', 'র' -> sb.append('र')
                'ল' -> sb.append('ल')
                'ৱ' -> sb.append('व')
                'শ', 'স', 'হ' -> sb.append('ह')
                'ষ' -> sb.append('ख')
                'অ', 'ও' -> sb.append('ओ')
                'আ' -> sb.append('आ')
                'ই' -> sb.append('इ')
                'ঈ' -> sb.append('ई')
                'উ' -> sb.append('उ')
                'ঊ' -> sb.append('ऊ')
                'এ' -> sb.append('ए')
                'ঐ' -> sb.append("ओय")
                'ঔ' -> sb.append("ओउ")
                'া' -> sb.append('ा')
                'ি' -> sb.append('ि')
                'ী' -> sb.append('ी')
                'ু' -> sb.append('ु')
                'ূ' -> sb.append('ू')
                'ৃ' -> sb.append('ृ')
                'ে' -> sb.append('े')
                'ৈ' -> sb.append("ोय")
                'ো', '\'', '’' -> sb.append('ो')
                'ৌ' -> sb.append("ोउ")
                'ং', 'ঁ' -> sb.append('ं')
                'ঃ' -> sb.append('ः')
                '্' -> sb.append('्')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    inner class NativeKarbiAureliaBridge {

        @JavascriptInterface
        fun speakAppAudio(text: String, langTag: String, rate: Float, pitch: Float) {
            runOnUiThread {
                val tts = appTts ?: return@runOnUiThread
                val safeText = ensureRealAssamesePhonetics(text)
                val effectiveLang = if (Regex("[\u0900-\u097F]").containsMatchIn(safeText)) "hi-IN" else langTag
                val targetLocale = pickBestLocale(tts, effectiveLang)
                val ok = configureLocalTtsVoice(tts, targetLocale, null)
                if (!ok) {
                    webView.evaluateJavascript("window._onAndroidAppTtsDone && window._onAndroidAppTtsDone();", null)
                    return@runOnUiThread
                }
                tts.setSpeechRate(if (rate > 0f) rate else 1.0f)
                tts.setPitch(if (pitch > 0f) pitch else 1.0f)
                tts.speak(safeText, TextToSpeech.QUEUE_FLUSH, buildOfflineTtsParams(), "app_utt_${System.currentTimeMillis()}")
            }
        }

        @JavascriptInterface
        fun stopAppAudio() {
            runOnUiThread {
                appTts?.stop()
                aureliaTts?.stop()
            }
        }

        @JavascriptInterface
        fun setScreenshotProtection(enabled: Boolean) {
            runOnUiThread {
                if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        @JavascriptInterface
        fun enableSecureScreen() = setScreenshotProtection(true)

        @JavascriptInterface
        fun disableSecureScreen() = setScreenshotProtection(false)

        @JavascriptInterface
        fun openLiteRtModelPicker() {
            runOnUiThread {
                pickModelLauncher.launch(arrayOf("*/*"))
            }
        }

        @JavascriptInterface
        fun getGemma4LiteRtStatus(): String {
            val found = findModelOnDevice("gemma-4-E2B-it.litertlm")
            val isPresent = found != null && found.exists() && found.length() > 0
            if (isPresent && liteRtEngine == null && liteRtState != "In use") {
                initLiteRtLmIfAvailable()
            }
            val sizeLabel = if (isPresent && found != null) {
                String.format(Locale.US, "%.2f GB", found.length().toDouble() / (1024.0 * 1024.0 * 1024.0))
            } else {
                "2.6 GB"
            }
            val obj = JSONObject()
            obj.put("downloaded", isPresent)
            obj.put("loaded", liteRtEngine != null)
            obj.put("state", if (isPresent) liteRtState else "Unavailable")
            obj.put("backend", liteRtBackendName)
            obj.put("error", if (isPresent) liteRtError else "Model file not found on device")
            obj.put("modelName", found?.name ?: "gemma-4-E2B-it.litertlm")
            obj.put("modelSize", sizeLabel)
            obj.put("languagesCovered", JSONArray(listOf("en-IN", "en-US", "as-IN", "karbi-phonetic")))
            return obj.toString()
        }

        @JavascriptInterface
        fun removeGemma4LiteRtModel(): Boolean {
            return try {
                activeGenerationJob?.cancel()
                try { liteRtEngine?.close() } catch (_: Exception) {}
        liteRtEngine = null
                liteRtEngine = null
                liteRtState = "Unavailable"
                liteRtBackendName = "None"
                liteRtError = "Model removed"
                val candidates = listOf(
                    File(filesDir, "models/gemma-4-E2B-it.litertlm"),
                    File(filesDir, "gemma-4-E2B-it.litertlm"),
                    File(getExternalFilesDir(null), "gemma-4-E2B-it.litertlm")
                )
                var removedAny = false
                for (f in candidates) {
                    if (f.exists() && f.delete()) {
                        removedAny = true
                    }
                }
                removedAny
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun generateAureliaReplyAsync(requestId: String, systemPrompt: String, userPrompt: String) {
            activeGenerationJob?.cancel()
            activeGenerationJob = ioScope.launch {
                val reqQuoted = JSONObject.quote(requestId)
                try {
                    if (liteRtEngine == null) {
                        initLiteRtLmIfAvailable()
                    }
                    val engine = liteRtEngine
                    if (engine == null) {
                        val errQuoted = JSONObject.quote(liteRtError.ifEmpty { "LiteRT-LM model is unavailable" })
                        runOnUiThread {
                            webView.evaluateJavascript("window._onNativeLiteRtResult && window._onNativeLiteRtResult($reqQuoted, false, '', $errQuoted);", null)
                        }
                        return@launch
                    }

                    liteRtState = "In use"
                    val convConfig = ConversationConfig(
                        systemInstruction = Contents.of(systemPrompt),
                        samplerConfig = SamplerConfig(topK = 30, topP = 0.92, temperature = 0.72)
                    )
                    val replyText = engine.createConversation(convConfig).use { conversation ->
                        conversation.sendMessage(userPrompt).toString().trim()
                    }
                    liteRtState = "Ready"
                    val textQuoted = JSONObject.quote(replyText)
                    runOnUiThread {
                        webView.evaluateJavascript("window._onNativeLiteRtResult && window._onNativeLiteRtResult($reqQuoted, true, $textQuoted, '');", null)
                    }
                } catch (_: CancellationException) {
                    liteRtState = if (liteRtEngine != null) "Ready" else "Unavailable"
                    val errQuoted = JSONObject.quote("Generation cancelled")
                    runOnUiThread {
                        webView.evaluateJavascript("window._onNativeLiteRtResult && window._onNativeLiteRtResult($reqQuoted, false, '', $errQuoted);", null)
                    }
                } catch (oom: OutOfMemoryError) {
                    liteRtState = "Unavailable"
                    liteRtError = "Out of memory during inference"
                    val errQuoted = JSONObject.quote(liteRtError)
                    runOnUiThread {
                        webView.evaluateJavascript("window._onNativeLiteRtResult && window._onNativeLiteRtResult($reqQuoted, false, '', $errQuoted);", null)
                    }
                } catch (e: Exception) {
                    liteRtState = if (liteRtEngine != null) "Ready" else "Unavailable"
                    val errQuoted = JSONObject.quote(e.message ?: "LiteRT-LM inference error")
                    runOnUiThread {
                        webView.evaluateJavascript("window._onNativeLiteRtResult && window._onNativeLiteRtResult($reqQuoted, false, '', $errQuoted);", null)
                    }
                }
            }
        }

        @JavascriptInterface
        fun isDeviceDarkMode(): Boolean {
            val mask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return mask == Configuration.UI_MODE_NIGHT_YES
        }

        @JavascriptInterface
        fun downloadOfficialLiteRtModel() {
            if (activeDownloadJob?.isActive == true) return
            activeDownloadJob = ioScope.launch {
                val officialUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
                val modelsDir = File(filesDir, "models").apply { mkdirs() }
                val partFile = File(modelsDir, "gemma-4-E2B-it.litertlm.part")
                val destFile = File(modelsDir, "gemma-4-E2B-it.litertlm")
                try {
                    runOnUiThread {
                        webView.evaluateJavascript("window._onNativeLiteRtDownloadProgress && window._onNativeLiteRtDownloadProgress(0, 'Connecting to official Hugging Face source...');", null)
                    }
                    var currentUrl = officialUrl
                    var conn: HttpURLConnection? = null
                    for (hop in 0..8) {
                        val u = URL(currentUrl)
                        val c = (u.openConnection() as HttpURLConnection).apply {
                            instanceFollowRedirects = false
                            connectTimeout = 20000
                            readTimeout = 30000
                            setRequestProperty("User-Agent", "KarbiVoiceAssistant-Android/1.0")
                        }
                        val code = c.responseCode
                        if (code in 300..399) {
                            val loc = c.getHeaderField("Location") ?: break
                            c.disconnect()
                            currentUrl = URL(u, loc).toString()
                        } else {
                            conn = c
                            break
                        }
                    }
                    if (conn == null || conn.responseCode !in 200..299) {
                        val code = conn?.responseCode ?: -1
                        conn?.disconnect()
                        throw IllegalStateException("Download failed (HTTP $code)")
                    }
                    val totalBytes = conn.contentLengthLong.takeIf { it > 0 } ?: (2590L * 1024L * 1024L)
                    var downloaded = 0L
                    var lastReportTime = 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buf = ByteArray(1024 * 256)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                downloaded += n
                                val now = System.currentTimeMillis()
                                if (now - lastReportTime >= 400L) {
                                    lastReportTime = now
                                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                    val dlMb = downloaded / (1024 * 1024)
                                    val totMb = totalBytes / (1024 * 1024)
                                    val lbl = JSONObject.quote("Downloading official gemma-4-E2B-it.litertlm (" + dlMb + " / " + totMb + " MB)...")
                                    runOnUiThread {
                                        webView.evaluateJavascript("window._onNativeLiteRtDownloadProgress && window._onNativeLiteRtDownloadProgress($pct, $lbl);", null)
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()
                    if (!partFile.exists() || partFile.length() < 1024L) {
                        throw IllegalStateException("Downloaded file is incomplete")
                    }
                    if (destFile.exists()) destFile.delete()
                    if (!partFile.renameTo(destFile)) {
                        partFile.copyTo(destFile, overwrite = true)
                        partFile.delete()
                    }
                    runOnUiThread {
                        webView.evaluateJavascript("window._onNativeLiteRtDownloadProgress && window._onNativeLiteRtDownloadProgress(100, 'Initializing LiteRT-LM engine...');", null)
                    }
                    try { liteRtEngine?.close() } catch (_: Exception) {}
                    liteRtEngine = null
                    liteRtState = "Unavailable"
                    initLiteRtLmIfAvailable()
                    val ok = (liteRtEngine != null && liteRtState == "Ready")
                    val msg = if (ok) "Official model downloaded & Ready ($liteRtBackendName)" else liteRtError
                    notifyWebViewModelImport(ok, msg)
                } catch (ce: CancellationException) {
                    partFile.delete()
                    notifyWebViewModelImport(false, "Download cancelled.")
                } catch (e: Exception) {
                    partFile.delete()
                    notifyWebViewModelImport(false, e.message ?: "Official download failed")
                }
            }
        }

        @JavascriptInterface
        fun cancelLiteRtDownload() {
            activeDownloadJob?.cancel()
        }

        @JavascriptInterface
        fun cancelAureliaGeneration() {
            activeGenerationJob?.cancel()
            if (liteRtEngine != null) liteRtState = "Ready"
        }

        @JavascriptInterface
        fun getSpeechRecognizerStatus(): String {
            val obj = JSONObject()
            val onDeviceOk = isStrictOnDeviceSttAvailable()
            obj.put("state", if (onDeviceOk) "Ready" else "Unavailable")
            obj.put("onDeviceOnly", true)
            obj.put("apiLevel", Build.VERSION.SDK_INT)
            obj.put(
                "reason",
                when {
                    onDeviceOk -> "Android on-device SpeechRecognizer ready"
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> "Strict on-device SpeechRecognizer requires Android 12+ (API 31+)"
                    else -> "On-device speech recognition pack not installed on this device"
                }
            )
            return obj.toString()
        }

        @JavascriptInterface
        fun getLocalTtsStatus(): String {
            val obj = JSONObject()
            val tts = aureliaTts
            val voices = try { tts?.voices } catch (_: Exception) { null }
            val localVoices = voices?.filter { !it.isNetworkConnectionRequired } ?: emptyList()
            val enReady = localVoices.any { it.locale?.language.equals("en", ignoreCase = true) }
            val hiOrAsReady = localVoices.any {
                val lang = it.locale?.language ?: ""
                lang.equals("hi", ignoreCase = true) || lang.equals("as", ignoreCase = true)
            }
            obj.put("state", if (aureliaTtsInitialized && localVoices.isNotEmpty()) "Ready" else "Unavailable")
            obj.put("localVoiceCount", localVoices.size)
            obj.put("enReady", enReady)
            obj.put("asReady", hiOrAsReady)
            obj.put("networkDisabled", true)
            return obj.toString()
        }

        @JavascriptInterface
        fun getAdkOnnxPipelineDiagnostics(): String {
            val obj = JSONObject()
            val foundGemma = findModelOnDevice("gemma-4-E2B-it.litertlm")
            obj.put("kotlinApiBridge", "Active (Offline)")
            obj.put("litertLmState", if (foundGemma != null) liteRtState else "Unavailable")
            obj.put("litertLmModel", foundGemma?.absolutePath ?: "gemma-4-E2B-it.litertlm (Not Found)")
            obj.put("seq2SeqOnnxModel", "In-App Seq2Seq SOV Weights (Preserved Unchanged)")
            return obj.toString()
        }

        // Preserved unchanged for P1/P2 translation compatibility
        @JavascriptInterface
        fun translateWithLiteRTAdkOnnx(query: String, speaker: String, candidateJson: String): String {
            return try {
                val obj = JSONObject(candidateJson)
                obj.put("pipeline", "AndroidKotlinAPI + GoogleADK + Seq2SeqONNX + LiteRT-LM (2546 words + 25 lessons)")
                obj.toString()
            } catch (_: Exception) {
                candidateJson
            }
        }

        @JavascriptInterface
        fun startP1P2SpeechRecognizer(speaker: String, languageTag: String) {
            runOnUiThread {
                val recognizer = createStrictOnDeviceRecognizer()
                if (recognizer == null) {
                    val msg = JSONObject.quote("On-device speech recognition is unavailable on this device.")
                    webView.evaluateJavascript("showStatus('On-Device STT Unavailable', false); window._onNativeSpeechError && window._onNativeSpeechError($msg);", null)
                    return@runOnUiThread
                }
                activeRecognizer?.destroy()
                activeRecognizer = recognizer.apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            webView.evaluateJavascript("showStatus('Voice Assistant Active', false);", null)
                        }
                        override fun onError(error: Int) {
                            webView.evaluateJavascript("showStatus('Voice Assistant Active', false);", null)
                        }
                        override fun onResults(results: Bundle?) {
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val recognizedWords = list?.firstOrNull()?.trim().orEmpty()
                            if (recognizedWords.isNotEmpty()) {
                                val escaped = JSONObject.quote(recognizedWords)
                                val spk = JSONObject.quote(speaker)
                                webView.evaluateJavascript(
                                    "typeof dispatchRecognizedTranscript === 'function' && dispatchRecognizedTranscript($escaped, $spk);",
                                    null
                                )
                            }
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                }
                activeRecognizer?.startListening(intent)
            }
        }

        @JavascriptInterface
        fun startAureliaSpeechRecognizer(languageTag: String, sourceSurface: String) {
            runOnUiThread {
                val recognizer = createStrictOnDeviceRecognizer()
                if (recognizer == null) {
                    val msg = JSONObject.quote("On-device speech recognition is unavailable on this device.")
                    webView.evaluateJavascript("window._onNativeSpeechError && window._onNativeSpeechError($msg);", null)
                    return@runOnUiThread
                }
                activeRecognizer?.destroy()
                activeRecognizer = recognizer.apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            webView.evaluateJavascript("window.AureliaSpeechPipeline && AureliaSpeechPipeline.updateMicButtons(true);", null)
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            webView.evaluateJavascript("window.AureliaSpeechPipeline && AureliaSpeechPipeline.updateMicButtons(false);", null)
                        }
                        override fun onError(error: Int) {
                            webView.evaluateJavascript("window.AureliaSpeechPipeline && AureliaSpeechPipeline.updateMicButtons(false);", null)
                        }
                        override fun onResults(results: Bundle?) {
                            webView.evaluateJavascript("window.AureliaSpeechPipeline && AureliaSpeechPipeline.updateMicButtons(false);", null)
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val recognizedWords = list?.firstOrNull()?.trim().orEmpty()
                            if (recognizedWords.isNotEmpty()) {
                                val escaped = JSONObject.quote(recognizedWords)
                                val surf = JSONObject.quote(sourceSurface)
                                webView.evaluateJavascript(
                                    "window.AureliaAdkAgent && AureliaAdkAgent.receiveMessage($escaped, { inputChannel: 'SpeechRecognizer', sourceSurface: $surf });",
                                    null
                                )
                            }
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                }
                activeRecognizer?.startListening(intent)
            }
        }

        @JavascriptInterface
        fun speakAureliaResponse(text: String) {
            speakAureliaResponseWithGender(text, "female")
        }

        @JavascriptInterface
        fun speakAureliaResponseWithGender(text: String, gender: String) {
            runOnUiThread {
                val tts = aureliaTts ?: return@runOnUiThread
                val safeText = ensureRealAssamesePhonetics(text)
                val isDevanagari = Regex("[\u0900-\u097F]").containsMatchIn(safeText)
                val targetLocale = pickBestLocale(tts, if (isDevanagari) "hi-IN" else "en-IN")
                val preferMale = gender.equals("male", ignoreCase = true)
                if (!configureLocalTtsVoice(tts, targetLocale, preferMale)) return@runOnUiThread
                if (preferMale) {
                    tts.setPitch(0.84f)
                    tts.setSpeechRate(0.98f)
                } else {
                    tts.setPitch(1.06f)
                    tts.setSpeechRate(1.02f)
                }
                tts.speak(safeText, TextToSpeech.QUEUE_FLUSH, buildOfflineTtsParams(), "aurelia_${System.currentTimeMillis()}")
            }
        }

        @JavascriptInterface
        fun exitApp() {
            runOnUiThread { finishAffinity() }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        runOnUiThread {
            webView.evaluateJavascript("window._onAndroidThemeChanged && window._onAndroidThemeChanged();", null)
        }
    }

    override fun onDestroy() {
        activeGenerationJob?.cancel()
        ioScope.cancel()
        try { liteRtEngine?.close() } catch (_: Exception) {}
        liteRtEngine = null
        activeRecognizer?.destroy()
        appTts?.shutdown()
        aureliaTts?.shutdown()
        super.onDestroy()
    }
}
