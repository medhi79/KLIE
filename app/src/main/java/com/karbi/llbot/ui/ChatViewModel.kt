package com.karbi.llbot.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.karbi.llbot.arbiter.Arbiter
import com.karbi.llbot.data.KarbiRepository
import com.karbi.llbot.data.UserCorrection
import com.karbi.llbot.data.UserCorrectionStore
import com.karbi.llbot.memory.GapLogger
import com.karbi.llbot.memory.SessionMemory
import com.karbi.llbot.model.*
import com.karbi.llbot.modules.*
import com.karbi.llbot.understanding.EnglishAnalyzer
import com.karbi.llbot.understanding.HybridLlmFrameParser
import com.karbi.llbot.understanding.InputLanguageDetector
import com.karbi.llbot.voice.NativeEnglishTts
import com.karbi.llbot.voice.VoiceBridge
import com.karbi.llbot.voice.VoiceDownloadState
import com.karbi.llbot.voice.VoiceModelManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val savedCorrections: List<UserCorrection> = emptyList(),
    val languageMode: LanguageMode = LanguageMode.AUTO,
    val voiceEnabled: Boolean = false,
    val karbiSpeechSpeed: Float = 0.95f,
    val karbiIsMaleVoice: Boolean = false,
    val assameseSpeechSpeed: Float = 0.95f,
    val assameseIsMaleVoice: Boolean = false,
    val isDarkMode: Boolean = false,
    val appTheme: AppTheme = AppTheme.KARBI_HILLS,
    val hybridSmartEnglishEnabled: Boolean = false,
    val geminiApiKey: String = "",
    val sideLanguage: SideLanguage = SideLanguage.OFF,
    val indicTransUrl: String = "https://medhi79-klie-indictrans2.hf.space/translate",
    val sideOfflineOnly: Boolean = false,
    val activeScenario: String = "Free Chat"
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("karbi_llbot_prefs", Context.MODE_PRIVATE)
    private val repo = KarbiRepository(application)
    private val correctionStore = UserCorrectionStore(application)
    private val detector = InputLanguageDetector(repo)
    private val offlineParser = EnglishAnalyzer(repo)
    private val hybridParser = HybridLlmFrameParser()
    private val memory = SessionMemory()
    private val gapLogger = GapLogger()
    private val arbiter = Arbiter(
        repo = repo,
        modules = listOf(
            VerifiedDialogueModule(repo),
            KlieTemplateModule(repo),
            GrammarComposerModule(repo),
            ScenarioTutorModule()
        )
    )
    private val voice = VoiceBridge(application)
    private val englishTts = NativeEnglishTts(application)
    private val voiceManager = VoiceModelManager(application)
    val paradeeState: StateFlow<VoiceDownloadState> = voiceManager.paradeeState
    val indicTinyAsState: StateFlow<VoiceDownloadState> = voiceManager.indicTinyAsState
    private val onnxManager = OnnxModelManager(application)
    val onnxState: StateFlow<OnnxDownloadState> = onnxManager.state
    private val indicSidecar = IndicSidecarClient(application, repo, onnxManager)
    private val miniMindManager = MiniMindModelManager(application)
    val miniMindState: StateFlow<MiniMindDownloadState> = miniMindManager.state
    private val miniMindEngine = MiniMindOnnxEngine(application)

    private val clauseConnectors = listOf(
        " and then " to " anke ", " therefore " to " lasi ",
        " but " to " bonta ", " although " to " sita ",
        " then " to " ansi ", " so " to " lasi "
    )

    private val _uiState = MutableStateFlow(
        ChatUiState(
            messages = loadSavedHistory(),
            savedCorrections = correctionStore.loadAll(),
            languageMode = LanguageMode.AUTO,
            isDarkMode = prefs.getBoolean("dark_mode", false),
            appTheme = runCatching {
                AppTheme.valueOf(prefs.getString("app_theme", AppTheme.KARBI_HILLS.name) ?: AppTheme.KARBI_HILLS.name)
            }.getOrDefault(AppTheme.KARBI_HILLS),
            hybridSmartEnglishEnabled = prefs.getBoolean("hybrid_enabled", false),
            geminiApiKey = prefs.getString("gemini_key", "") ?: "",
            sideLanguage = runCatching {
                SideLanguage.valueOf(prefs.getString("side_language", SideLanguage.OFF.name) ?: SideLanguage.OFF.name)
            }.getOrDefault(SideLanguage.OFF),
            indicTransUrl = prefs.getString("indictrans_url", "https://medhi79-klie-indictrans2.hf.space/translate")
                ?: "https://medhi79-klie-indictrans2.hf.space/translate",
            sideOfflineOnly = prefs.getBoolean("side_offline_only", false),
            karbiSpeechSpeed = prefs.getFloat("karbi_speech_speed", 0.95f),
            karbiIsMaleVoice = prefs.getBoolean("karbi_is_male_voice", false),
            assameseSpeechSpeed = prefs.getFloat("assamese_speech_speed", 0.95f),
            assameseIsMaleVoice = prefs.getBoolean("assamese_is_male_voice", false)
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        voice.karbiSpeechSpeed = _uiState.value.karbiSpeechSpeed
        voice.karbiIsMaleVoice = _uiState.value.karbiIsMaleVoice
        voice.assameseSpeechSpeed = _uiState.value.assameseSpeechSpeed
        voice.assameseIsMaleVoice = _uiState.value.assameseIsMaleVoice
    }

    private fun welcomeMessage(): ChatMessage = ChatMessage(
        id = "welcome",
        isUser = false,
        primaryText = "Kárdom! Neli KLIE.",
        secondaryText = "Loaded ${repo.tier1Lexicon.size} Tier-1 words, ${repo.verifiedSentences.size} verified sentences & ${repo.klieTemplates.size} KLIE templates. Type, speak, or tap Camera to translate."
    )

    private fun loadSavedHistory(): List<ChatMessage> {
        val raw = prefs.getString("chat_history", null) ?: return listOf(welcomeMessage())
        return runCatching {
            val arr = JSONArray(raw)
            if (arr.length() == 0) return listOf(welcomeMessage())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val trace = o.optJSONObject("trace")?.let { t ->
                        fun toList(k: String): List<String> =
                            t.optJSONArray(k)?.let { a -> List(a.length()) { idx -> a.getString(idx) } } ?: emptyList()
                        ModuleTrace(
                            winningModule = t.optString("winningModule", ""),
                            confidence = t.optDouble("confidence", 0.0).toFloat(),
                            rulesApplied = toList("rulesApplied"),
                            rootsUsed = toList("rootsUsed"),
                            missingTier1Words = toList("missingTier1Words")
                        )
                    }
                    add(
                        ChatMessage(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            isUser = o.optBoolean("isUser", false),
                            primaryText = o.optString("primaryText", ""),
                            secondaryText = if (o.isNull("secondaryText")) null else o.optString("secondaryText"),
                            detectedTag = if (o.isNull("detectedTag")) null else o.optString("detectedTag"),
                            trace = trace,
                            sideLangLabel = if (o.isNull("sideLangLabel")) null else o.optString("sideLangLabel"),
                            sideTranslation = if (o.isNull("sideTranslation")) null else o.optString("sideTranslation")
                        )
                    )
                }
            }
        }.getOrElse { listOf(welcomeMessage()) }
    }

    private fun saveHistory(messages: List<ChatMessage>) {
        val arr = JSONArray()
        for (m in messages.takeLast(120)) {
            arr.put(JSONObject().apply {
                put("id", m.id); put("isUser", m.isUser); put("primaryText", m.primaryText)
                put("secondaryText", m.secondaryText); put("detectedTag", m.detectedTag)
                put("sideLangLabel", m.sideLangLabel); put("sideTranslation", m.sideTranslation)
                m.trace?.let { t ->
                    put("trace", JSONObject().apply {
                        put("winningModule", t.winningModule); put("confidence", t.confidence.toDouble())
                        put("rulesApplied", JSONArray(t.rulesApplied)); put("rootsUsed", JSONArray(t.rootsUsed))
                        put("missingTier1Words", JSONArray(t.missingTier1Words))
                    })
                }
            })
        }
        prefs.edit().putString("chat_history", arr.toString()).apply()
    }

    fun sendMessage(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        val lang = detector.detect(trimmed)
        val userMsg = ChatMessage(UUID.randomUUID().toString(), true, trimmed, detectedTag = lang.name)
        _uiState.update { val u = it.messages + userMsg; saveHistory(u); it.copy(messages = u) }

        viewModelScope.launch {
            val savedFix = correctionStore.findOverride(trimmed)
            var reply = if (savedFix != null) {
                BotReply(
                    karbiText = savedFix.correctedKarbi,
                    englishGloss = savedFix.sourceText,
                    trace = ModuleTrace("User Verified Fix", 1.0f, listOf("Saved Local Override (user_corrections.json)"), emptyList())
                )
            } else {
                translateOffline(trimmed, lang)
            }

            val st = _uiState.value
            if (savedFix == null && st.hybridSmartEnglishEnabled && st.geminiApiKey.isNotBlank() &&
                lang != InputLanguage.KARBI && (reply.isFallback || reply.trace.missingTier1Words.isNotEmpty())
            ) {
                hybridParser.parseToMeaningFrame(trimmed, st.geminiApiKey)?.let { frame ->
                    val smartReply = arbiter.decide(frame, memory)
                    if (!smartReply.isFallback) reply = smartReply
                }
            }

            if (savedFix == null && (reply.isFallback || reply.trace.missingTier1Words.isNotEmpty()) && miniMindManager.isModelReady()) {
                val neural = miniMindEngine.translateText(trimmed, englishToKarbi = (lang != InputLanguage.KARBI))
                if (neural != null && neural.karbi.isNotBlank() && !neural.karbi.startsWith("[")) {
                    val tps = String.format(java.util.Locale.US, "%.1f", neural.tokensPerSec)
                    reply = BotReply(
                        karbiText = if (lang != InputLanguage.KARBI) neural.karbi else neural.english,
                        englishGloss = if (lang != InputLanguage.KARBI) trimmed else neural.karbi,
                        trace = ModuleTrace("MiniMind-3V INT8 ($tps tok/s)", 0.82f, listOf("MiniMind-3V Offline Neural Fallback"), emptyList())
                    )
                }
            }

            if (reply.isFallback || reply.trace.missingTier1Words.isNotEmpty()) {
                gapLogger.logGap(trimmed, reply.trace.missingTier1Words, reply.trace.rulesApplied.joinToString(", "))
            }
            memory.recordTurn(trimmed, reply.karbiText)

            val (primary, secondary) = when (_uiState.value.languageMode) {
                LanguageMode.ENGLISH_PROMPT -> reply.englishGloss to reply.karbiText
                else -> reply.karbiText to reply.englishGloss
            }
            val activeSide = _uiState.value.sideLanguage
            val sideOut = if (activeSide != SideLanguage.OFF && lang != InputLanguage.KARBI) {
                indicSidecar.translate(trimmed, activeSide, _uiState.value.indicTransUrl, _uiState.value.sideOfflineOnly)
            } else null

            val botMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                primaryText = primary,
                secondaryText = secondary,
                trace = reply.trace,
                sideLangLabel = if (sideOut != null) activeSide.label else null,
                sideTranslation = sideOut
            )
            _uiState.update { val u = it.messages + botMsg; saveHistory(u); it.copy(messages = u) }
            if (_uiState.value.voiceEnabled) speakMessage(botMsg)
        }
    }

    fun saveUserFix(messageId: String?, sourceText: String, correctedKarbi: String, originalKarbi: String) {
        val updatedFixes = correctionStore.saveCorrection(sourceText, correctedKarbi, originalKarbi)
        _uiState.update { state ->
            val updatedMsgs = if (messageId != null) {
                state.messages.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(
                            primaryText = correctedKarbi.trim(),
                            secondaryText = sourceText.trim(),
                            trace = ModuleTrace("User Verified Fix", 1.0f, listOf("Saved Local Override (user_corrections.json)"), emptyList())
                        )
                    } else msg
                }
            } else state.messages
            saveHistory(updatedMsgs)
            state.copy(messages = updatedMsgs, savedCorrections = updatedFixes)
        }
    }

    fun deleteUserFix(sourceText: String) {
        _uiState.update { it.copy(savedCorrections = correctionStore.deleteCorrection(sourceText)) }
    }

    fun exportCorrectionsFile(note: String = ""): File = correctionStore.exportJsonFile(note)

    fun speakEnglishNative(text: String) { if (text.isNotBlank()) englishTts.speak(text) }
    fun speakKarbi(text: String) { if (text.isNotBlank()) voice.speakEnglish(text) }
    fun speakText(text: String) = speakKarbi(text)
    fun speakIndicText(text: String, langLabel: String?) { if (text.isNotBlank()) voice.speakIndic(text, langLabel) }

    fun speakMessage(msg: ChatMessage) {
        val text = msg.primaryText
        if (text.isBlank()) return
        val isEnglish = if (msg.isUser) {
            msg.detectedTag != InputLanguage.KARBI.name
        } else {
            _uiState.value.languageMode == LanguageMode.ENGLISH_PROMPT ||
                text.startsWith("Unable to") || text.startsWith("MiniMind-3V") || text.startsWith("Visual Scan")
        }
        if (isEnglish) speakEnglishNative(text) else speakKarbi(text)
    }

    fun clearHistory() {
        val fresh = listOf(welcomeMessage())
        saveHistory(fresh)
        _uiState.update { it.copy(messages = fresh) }
    }

    fun setAppTheme(theme: AppTheme) {
        prefs.edit().putString("app_theme", theme.name).apply()
        _uiState.update { it.copy(appTheme = theme) }
    }

    fun toggleDarkMode() {
        val next = !_uiState.value.isDarkMode
        prefs.edit().putBoolean("dark_mode", next).apply()
        _uiState.update { it.copy(isDarkMode = next) }
    }

    private fun translateOffline(text: String, lang: InputLanguage): BotReply {
        val lower = text.lowercase()
        for ((enConn, kaConn) in clauseConnectors) {
            val idx = lower.indexOf(enConn)
            if (idx > 0) {
                val r1 = arbiter.decide(offlineParser.analyze(text.substring(0, idx).trim(), lang), memory)
                val r2 = arbiter.decide(offlineParser.analyze(text.substring(idx + enConn.length).trim(), lang), memory)
                return BotReply(
                    karbiText = "${r1.karbiText.trimEnd('.')} ${kaConn.trim()} ${r2.karbiText}",
                    englishGloss = text,
                    trace = ModuleTrace(
                        "KLIE Multi-Clause",
                        minOf(r1.trace.confidence, r2.trace.confidence),
                        (r1.trace.rulesApplied + "Connector (${kaConn.trim()})" + r2.trace.rulesApplied).distinct(),
                        (r1.trace.rootsUsed + r2.trace.rootsUsed).distinct()
                    )
                )
            }
        }
        return arbiter.decide(offlineParser.analyze(text, lang), memory)
    }

    fun setSideLanguage(language: SideLanguage, indicUrl: String, offlineOnly: Boolean = _uiState.value.sideOfflineOnly) {
        val cleanUrl = indicUrl.trim()
        prefs.edit().putString("side_language", language.name).putString("indictrans_url", cleanUrl).putBoolean("side_offline_only", offlineOnly).apply()
        _uiState.update { it.copy(sideLanguage = language, indicTransUrl = cleanUrl, sideOfflineOnly = offlineOnly) }
    }

    fun setHybridSmartEnglish(enabled: Boolean, apiKey: String) {
        val cleanKey = apiKey.trim()
        prefs.edit().putBoolean("hybrid_enabled", enabled).putString("gemini_key", cleanKey).apply()
        _uiState.update { it.copy(hybridSmartEnglishEnabled = enabled, geminiApiKey = cleanKey) }
    }

    fun setKarbiSpeechSpeed(speed: Float) {
        val c = speed.coerceIn(0.5f, 2.0f); voice.karbiSpeechSpeed = c
        prefs.edit().putFloat("karbi_speech_speed", c).apply(); _uiState.update { it.copy(karbiSpeechSpeed = c) }
    }

    fun setKarbiVoiceGender(isMale: Boolean) {
        voice.karbiIsMaleVoice = isMale
        prefs.edit().putBoolean("karbi_is_male_voice", isMale).apply(); _uiState.update { it.copy(karbiIsMaleVoice = isMale) }
    }

    fun setAssameseSpeechSpeed(speed: Float) {
        val c = speed.coerceIn(0.5f, 2.0f); voice.assameseSpeechSpeed = c
        prefs.edit().putFloat("assamese_speech_speed", c).apply(); _uiState.update { it.copy(assameseSpeechSpeed = c) }
    }

    fun setAssameseVoiceGender(isMale: Boolean) {
        voice.assameseIsMaleVoice = isMale
        prefs.edit().putBoolean("assamese_is_male_voice", isMale).apply(); _uiState.update { it.copy(assameseIsMaleVoice = isMale) }
    }

    fun toggleVoice() = _uiState.update { it.copy(voiceEnabled = !it.voiceEnabled) }

    fun downloadParadeeVoice() { viewModelScope.launch { voiceManager.downloadParadee(); voice.reloadParadee() } }
    fun deleteParadeeVoice() { voice.unloadParadee(); voiceManager.deleteParadee() }
    fun downloadIndicTinyAsVoice() { viewModelScope.launch { voiceManager.downloadIndicTinyAs(); voice.reloadIndicTinyAs() } }
    fun deleteIndicTinyAsVoice() { voice.unloadIndicTinyAs(); voiceManager.deleteIndicTinyAs() }
    fun downloadOnnxModel() { viewModelScope.launch { onnxManager.downloadAndExtract(); indicSidecar.resetOnnxEngine() } }
    fun deleteOnnxModel() { indicSidecar.resetOnnxEngine(); onnxManager.deleteModel() }
    fun downloadMiniMindModel() { viewModelScope.launch { miniMindManager.downloadAndExtract(); miniMindEngine.reset() } }
    fun deleteMiniMindModel() { miniMindEngine.reset(); miniMindManager.deleteModel() }

    fun scanImage(imageUri: Uri) {
        val label = imageUri.lastPathSegment ?: "photo"
        val userMsg = ChatMessage(UUID.randomUUID().toString(), true, "Visual Scan ($label)", detectedTag = "IMAGE")
        _uiState.update { val u = it.messages + userMsg; saveHistory(u); it.copy(messages = u) }

        viewModelScope.launch {
            if (!miniMindManager.isModelReady()) {
                val msg = ChatMessage(
                    UUID.randomUUID().toString(), false,
                    "MiniMind-3V Vision model not downloaded yet.",
                    "Open Menu (≡) → Languages, Models & Voices → Download MiniMind-3V INT8."
                )
                _uiState.update { val u = it.messages + msg; saveHistory(u); it.copy(messages = u) }
                return@launch
            }
            val bmp = decodeSampledBitmap(imageUri, 512)
            val outcome = if (bmp != null) miniMindEngine.describeAndTranslateImage(bmp)
                else VisionScanOutcome.Failure("Could not decode image file from camera/gallery.")
            val botMsg = when (outcome) {
                is VisionScanOutcome.Success -> {
                    val res = outcome.result
                    val tps = String.format(java.util.Locale.US, "%.1f", res.tokensPerSec)
                    ChatMessage(
                        UUID.randomUUID().toString(), false, res.karbi,
                        "Detected: ${res.english} • MiniMind-3V ($tps tok/s)",
                        trace = ModuleTrace("MiniMind-3V Vision INT8", 0.85f, listOf("Offline Vision Encoder + Karbi LM"), emptyList())
                    )
                }
                is VisionScanOutcome.Failure -> ChatMessage(UUID.randomUUID().toString(), false, "Unable to decode visual scan.", outcome.reason)
            }
            _uiState.update { val u = it.messages + botMsg; saveHistory(u); it.copy(messages = u) }
            if (_uiState.value.voiceEnabled && outcome is VisionScanOutcome.Success) speakKarbi(outcome.result.karbi)
        }
    }

    private fun decodeSampledBitmap(uri: Uri, reqSize: Int): Bitmap? = runCatching {
        val resolver = getApplication<Application>().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > reqSize * 2 || bounds.outHeight / sample > reqSize * 2) sample *= 2
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()

    override fun onCleared() {
        super.onCleared()
        miniMindEngine.close()
        englishTts.shutdown()
        voice.shutdown()
    }
}
