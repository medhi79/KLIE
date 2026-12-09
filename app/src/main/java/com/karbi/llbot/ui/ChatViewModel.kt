package com.karbi.llbot.ui

import android.app.Application
import android.content.Context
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
import java.util.Locale
import java.util.UUID

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val savedCorrections: List<UserCorrection> = emptyList(),
    val sleepReport: SleepConsolidationReport = SleepConsolidationReport(),
    val languageMode: LanguageMode = LanguageMode.AUTO,
    val voiceEnabled: Boolean = false,
    val karbiSpeechSpeed: Float = 0.95f,
    val karbiIsMaleVoice: Boolean = false,
    val assameseSpeechSpeed: Float = 0.95f,
    val assameseIsMaleVoice: Boolean = false,
    val isDarkMode: Boolean = false,
    val appTheme: AppTheme = AppTheme.KARBI_HILLS,
    val hybridSmartEnglishEnabled: Boolean = false,
    val indicMultilingualEnabled: Boolean = false,
    val indicPairMode: IndicPairMode = IndicPairMode.AS_TO_EN_KARBI,
    val geminiApiKey: String = "",
    val sideLanguage: SideLanguage = SideLanguage.OFF,
    val indicTransUrl: String = "https://medhi79-klie-indictrans2.hf.space/translate",
    val sideOfflineOnly: Boolean = false,
    val activeScenario: String = "Free Chat"
)


enum class IndicPairMode(val label: String, val srcLang: String, val tgtLang: String) {
    AS_TO_EN_KARBI("Assamese -> English + Karbi", "asm_Beng", "eng_Latn"),
    EN_TO_AS("English -> Assamese", "eng_Latn", "asm_Beng"),
    HI_TO_EN("Hindi -> English", "hin_Deva", "eng_Latn"),
    EN_TO_HI("English -> Hindi", "eng_Latn", "hin_Deva"),
    AS_TO_BRX("Assamese -> Bodo", "asm_Beng", "brx_Deva"),
    BRX_TO_AS("Bodo -> Assamese", "brx_Deva", "asm_Beng")
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("karbi_llbot_prefs", Context.MODE_PRIVATE)
    private val repo = KarbiRepository(application)
    private val correctionStore = UserCorrectionStore(application)
    private val sleepConsolidator = SleepConsolidator(application)
    private val grammarFallback = EnglishKarbiGrammarEngine()

    private val mlKitVision = MlKitVisionHelper(application)
    private val smolVlmManager = SmolVlmModelManager(application)
    val smolVlmState: StateFlow<SmolVlmDownloadState> = smolVlmManager.state
    private val smolVlmEngine = SmolVlmOnnxEngine(application, smolVlmManager)
    private val geminiVision = GeminiVisionHelper(application)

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

    private val frozenEnglishSet: Set<String> by lazy {
        repo.tier1Lexicon.map { it.english.trim().lowercase(Locale.ROOT) }.toSet()
    }

    private val clauseConnectors = listOf(
        " and then " to " anke ", " therefore " to " lasi ",
        " but " to " bonta ", " although " to " sita ",
        " then " to " ansi ", " so " to " lasi "
    )

    private val _uiState = MutableStateFlow(
        ChatUiState(
            messages = loadSavedHistory(),
            savedCorrections = correctionStore.loadAll(),
            sleepReport = sleepConsolidator.getReport(),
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
        secondaryText = "Loaded ${repo.tier1Lexicon.size} Tier-1 words, ${repo.verifiedSentences.size} verified sentences & ${repo.klieTemplates.size} templates. Type, speak, or tap Camera for Text OCR or Object Scan."
    )

    private fun lookupLexiconWord(englishWord: String): String? {
        val clean = englishWord.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return null
        return repo.findTier1ByEnglish(clean)?.karbi ?: sleepConsolidator.lookupWord(clean)
    }

    private suspend fun resolveKarbiTranslation(trimmed: String, lang: InputLanguage): Pair<BotReply, String?> {
        // Stage 0: Exact local user fix (Wake Memory)
        correctionStore.findOverride(trimmed)?.let { fix ->
            return BotReply(
                karbiText = fix.correctedKarbi,
                englishGloss = fix.sourceText,
                trace = ModuleTrace("User Verified Fix", 1.0f, listOf("Stage 0 Local Override (user_corrections.json)"), emptyList())
            ) to null
        }

        // Stage 1A: SLEEP Consolidated Slot Template (Generalised from User Fixes)
        if (lang != InputLanguage.KARBI) {
            sleepConsolidator.matchTemplate(trimmed) { lookupLexiconWord(it) }?.let { (karbiOut, tpl) ->
                return BotReply(
                    karbiText = karbiOut,
                    englishGloss = trimmed,
                    trace = ModuleTrace(
                        "SLEEP Consolidated Memory",
                        0.92f,
                        listOf("Induced Pattern (${tpl.enPattern})", "Frozen Tier-1 Base Intact"),
                        emptyList()
                    )
                ) to null
            }
        }

        // Stage 1B: Deterministic Frozen Core (Verified Sentences, KLIE Templates, Grammar Composer)
        var reply = translateOffline(trimmed, lang)
        var disclaimer: String? = null

        // Stage 2A: Optional Gemini Hybrid English Parse
        val st = _uiState.value
        if (st.hybridSmartEnglishEnabled && st.geminiApiKey.isNotBlank() &&
            lang != InputLanguage.KARBI && (reply.isFallback || reply.trace.missingTier1Words.isNotEmpty())
        ) {
            hybridParser.parseToMeaningFrame(trimmed, st.geminiApiKey)?.let { frame ->
                val smartReply = arbiter.decide(frame, memory)
                if (!smartReply.isFallback) reply = smartReply
            }
        }

        // Stage 2B: Last-Option Pipeline (English-Grammar-First -> Karbi SOV Grammar)
        if (lang != InputLanguage.KARBI && (reply.isFallback || reply.trace.missingTier1Words.isNotEmpty())) {
            grammarFallback.translate(trimmed) { lookupLexiconWord(it) }?.let { fb ->
                reply = fb.reply
            }
        }
        return reply to disclaimer
    }

    fun sendMessage(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return

        val activePair = effectiveIndicPair()
        if (activePair != null) {
            val userMsg = ChatMessage(UUID.randomUUID().toString(), true, trimmed, detectedTag = activePair.srcLang)
            _uiState.update { val u = it.messages + userMsg; saveHistory(u); it.copy(messages = u) }
            viewModelScope.launch {
                val (baseReply, disclaimer) = resolveKarbiTranslation(trimmed, InputLanguage.ENGLISH)
                val indicLine = translateOffline("[IndicTrans2 ${activePair.srcLang} -> ${activePair.tgtLang}] $trimmed", InputLanguage.ENGLISH).karbiText.trim()
                val (primaryOut, secondaryOut, tagOut) = when (activePair) {
                    IndicPairMode.EN_TO_AS -> Triple(
                        baseReply.karbiText,
                        buildString {
                            append(baseReply.englishGloss)
                            if (indicLine.isNotBlank()) append("\n${activePair.tgtLang}: $indicLine")
                        },
                        "EN -> Karbi + ${activePair.tgtLang}"
                    )
                    IndicPairMode.AS_TO_BRX -> Triple(
                        if (indicLine.isNotBlank()) indicLine else baseReply.karbiText,
                        "${activePair.srcLang} -> ${activePair.tgtLang}",
                        "${activePair.srcLang} -> ${activePair.tgtLang}"
                    )
                    IndicPairMode.AS_TO_EN_KARBI -> {
                        val enOut = translateOffline("[IndicTrans2 ${activePair.srcLang} -> eng_Latn] $trimmed", InputLanguage.ENGLISH).karbiText.trim()
                        Triple(
                            baseReply.karbiText,
                            buildString {
                                if (enOut.isNotBlank()) append("English: $enOut\n")
                                append("Karbi (mjw_Latn): ${baseReply.karbiText}")
                            },
                            "${activePair.srcLang} -> EN + Karbi"
                        )
                    }
            else -> {
                val pairOut = translateOffline("[IndicTrans2 ${activePair.srcLang} -> ${activePair.tgtLang}] $trimmed", InputLanguage.ENGLISH).karbiText.trim()
                Triple(
                    if (pairOut.isNotBlank()) pairOut else baseReply.karbiText,
                    baseReply.karbiText,
                    "${activePair.srcLang} -> ${activePair.tgtLang}"
                )
            }
                }
                val botMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    primaryText = primaryOut,
                    secondaryText = secondaryOut,
                    detectedTag = tagOut,
                    trace = baseReply.trace,
                    disclaimer = disclaimer
                )
                _uiState.update { val u = it.messages + botMsg; saveHistory(u); it.copy(messages = u) }
            }
            return
        }
        val lang = detector.detect(trimmed)
        val userMsg = ChatMessage(UUID.randomUUID().toString(), true, trimmed, detectedTag = lang.name)
        _uiState.update { val u = it.messages + userMsg; saveHistory(u); it.copy(messages = u) }

        viewModelScope.launch {
            val (reply, disclaimer) = resolveKarbiTranslation(trimmed, lang)
            if (reply.isFallback || reply.trace.missingTier1Words.isNotEmpty()) {
                gapLogger.logGap(trimmed, reply.trace.missingTier1Words, reply.trace.rulesApplied.joinToString(", "))
            }
            memory.recordTurn(trimmed, reply.karbiText)

            val (primary, secondary) = when (_uiState.value.languageMode) {
                LanguageMode.ENGLISH_PROMPT -> reply.englishGloss to reply.karbiText
                else -> reply.karbiText to reply.englishGloss
            }

            val botMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                primaryText = primary,
                secondaryText = secondary,
                detectedTag = "${lang.name} -> Karbi",
                trace = reply.trace,
                disclaimer = disclaimer
            )
            _uiState.update {
                val u = it.messages + botMsg
                saveHistory(u)
                it.copy(messages = u)
            }
            if (_uiState.value.voiceEnabled) {
                speakMessage(botMsg)
            }
        }
    }

    private fun persistChatImage(uri: Uri): String? {
        return runCatching {
            val dir = File(getApplication<Application>().filesDir, "chat_images").apply { mkdirs() }
            val out = File(dir, "klie_img_${System.currentTimeMillis()}.jpg")
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { inp ->
                out.outputStream().use { outp -> inp.copyTo(outp) }
            }
            if (out.exists() && out.length() > 0L) out.absolutePath else null
        }.getOrNull()
    }


    private fun appendChatMessage(msg: ChatMessage) {
        _uiState.update { state ->
            val updated = state.messages + msg
            saveHistory(updated)
            state.copy(messages = updated)
        }
    }



    private fun effectiveIndicPair(): IndicPairMode? {
        val st = _uiState.value
        return if (st.indicMultilingualEnabled) st.indicPairMode else null
    }

    fun setIndicMultilingualEnabled(enabled: Boolean) {
        _uiState.update { it.copy(indicMultilingualEnabled = enabled) }
    }

    fun setIndicPairMode(mode: IndicPairMode) {
        _uiState.update { it.copy(indicPairMode = mode, indicMultilingualEnabled = true) }
    }

    fun scanImage(imageUri: Uri, isObjectMode: Boolean = false, customPrompt: String? = null) {
        viewModelScope.launch {
            val savedPath = persistChatImage(imageUri)
            val displayUri = savedPath?.let { android.net.Uri.fromFile(File(it)) } ?: imageUri
            val label = if (isObjectMode) {
                if (!customPrompt.isNullOrBlank()) "Scan Object • ${customPrompt.trim()}" else "Scan Object"
            } else {
                "Scan Text (OCR)"
            }
            appendChatMessage(
                ChatMessage(
                    id = "msg_${System.currentTimeMillis()}_u",
                    isUser = true,
                    primaryText = label,
                    imagePath = savedPath
                )
            )
            val result = if (isObjectMode) {
                smolVlmEngine.analyzeImage(displayUri, customPrompt)
            } else {
                VisionScanResult.Failure("Text OCR scanner not configured here.")
            }
            when (result) {
                is com.karbi.llbot.modules.VisionScanResult.Success -> {
                    val vlmText = result.detectedEnglish.trim()
                    val karbiResult = translateOffline(vlmText, InputLanguage.ENGLISH)
                    appendChatMessage(
                        ChatMessage(
                            id = "msg_${System.currentTimeMillis()}_b",
                            isUser = false,
                            primaryText = karbiResult.karbiText,
                            secondaryText = "$vlmText (${result.detail})",
                            detectedTag = "SmolVLM-256M",
                            trace = karbiResult.trace,
                        )
                    )
                    if (_uiState.value.voiceEnabled) {
                        speakText(karbiResult.karbiText)
                    }
                }
                is com.karbi.llbot.modules.VisionScanResult.Failure -> {
                    appendChatMessage(
                        ChatMessage(
                            id = "msg_${System.currentTimeMillis()}_err",
                            isUser = false,
                            primaryText = "Unable to scan image.",
                            secondaryText = result.reason
                        )
                    )
                }
            }
        }
    }

    fun saveUserFix(messageId: String?, sourceText: String, correctedKarbi: String, originalKarbi: String) {
        val updatedFixes = correctionStore.saveCorrection(sourceText, correctedKarbi, originalKarbi)
        val report = sleepConsolidator.consolidate(updatedFixes, frozenEnglishSet)
        _uiState.update { state ->
            val updatedMsgs = if (messageId != null) {
                state.messages.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(
                            primaryText = correctedKarbi.trim(),
                            secondaryText = sourceText.trim(),
                            trace = ModuleTrace("User Verified Fix", 1.0f, listOf("Stage 0 Local Override (user_corrections.json)"), emptyList())
                        )
                    } else msg
                }
            } else state.messages
            saveHistory(updatedMsgs)
            state.copy(messages = updatedMsgs, savedCorrections = updatedFixes, sleepReport = report)
        }
    }

    fun deleteUserFix(sourceText: String) {
        val updatedFixes = correctionStore.deleteCorrection(sourceText)
        val report = sleepConsolidator.consolidate(updatedFixes, frozenEnglishSet)
        _uiState.update { it.copy(savedCorrections = updatedFixes, sleepReport = report) }
    }

    fun runSleepConsolidation(): SleepConsolidationReport {
        val report = sleepConsolidator.consolidate(correctionStore.loadAll(), frozenEnglishSet)
        _uiState.update { it.copy(sleepReport = report) }
        return report
    }

    fun exportCorrectionsFile(note: String = ""): File = correctionStore.exportJsonFile(note)

    fun exportCorrectionsToUri(uri: Uri): Boolean = runCatching {
        val json = correctionStore.toJsonString("Direct device backup from KLIE")
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
        } != null
    }.getOrDefault(false)

    fun importCorrectionsFromUri(uri: Uri): Int = runCatching {
        val raw = getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return 0
        val count = correctionStore.importFromJsonString(raw)
        if (count > 0) {
            val all = correctionStore.loadAll()
            val report = sleepConsolidator.consolidate(all, frozenEnglishSet)
            _uiState.update { it.copy(savedCorrections = all, sleepReport = report) }
        }
        count
    }.getOrDefault(0)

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
                text.startsWith("Unable to") || text.startsWith("Scan ")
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
                        (r1.trace.rootsUsed + r2.trace.rootsUsed).distinct(),
                        (r1.trace.missingTier1Words + r2.trace.missingTier1Words).distinct()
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

    fun downloadSmolVlmModel() { viewModelScope.launch { smolVlmManager.downloadAll() } }
    fun deleteSmolVlmModel() { smolVlmEngine.close(); smolVlmManager.deleteModel() }
    fun downloadParadeeVoice() { viewModelScope.launch { voiceManager.downloadParadee(); voice.reloadParadee() } }
    fun deleteParadeeVoice() { voice.unloadParadee(); voiceManager.deleteParadee() }
    fun downloadIndicTinyAsVoice() { viewModelScope.launch { voiceManager.downloadIndicTinyAs(); voice.reloadIndicTinyAs() } }
    fun deleteIndicTinyAsVoice() { voice.unloadIndicTinyAs(); voiceManager.deleteIndicTinyAs() }
    fun downloadOnnxModel() { viewModelScope.launch { onnxManager.downloadAndExtract(); indicSidecar.resetOnnxEngine() } }
    fun deleteOnnxModel() { indicSidecar.resetOnnxEngine(); onnxManager.deleteModel() }

    private fun loadSavedHistory(): List<ChatMessage> {
        val raw = prefs.getString("chat_history", null) ?: return listOf(welcomeMessage())
        return runCatching {
            val arr = JSONArray(raw)
            if (arr.length() == 0) return listOf(welcomeMessage())
            buildList<ChatMessage> {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val t = o.optJSONObject("trace")
                    val traceObj: ModuleTrace? = if (t != null) {
                        fun toList(k: String): List<String> {
                            val a = t.optJSONArray(k) ?: return emptyList()
                            return List(a.length()) { idx -> a.optString(idx, "") }.filter { it.isNotEmpty() }
                        }
                        ModuleTrace(
                            winningModule = t.optString("winningModule", ""),
                            confidence = t.optDouble("confidence", 0.0).toFloat(),
                            rulesApplied = toList("rulesApplied"),
                            rootsUsed = toList("rootsUsed"),
                            missingTier1Words = toList("missingTier1Words")
                        )
                    } else null
                    val secRaw = if (o.isNull("secondaryText")) null else o.optString("secondaryText", "")
                    val tagRaw = if (o.isNull("detectedTag")) null else o.optString("detectedTag", "")
                    val discRaw = if (o.isNull("disclaimer")) null else o.optString("disclaimer", "")
                    add(
                        ChatMessage(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            isUser = o.optBoolean("isUser", false),
                            primaryText = o.optString("primaryText", ""),
                            secondaryText = if (secRaw.isNullOrEmpty()) null else secRaw,
                            detectedTag = if (tagRaw.isNullOrEmpty()) null else tagRaw,
                            trace = traceObj,
                            disclaimer = if (discRaw.isNullOrEmpty()) null else discRaw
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
                put("id", m.id); put("isUser", m.isUser)
                put("primaryText", m.primaryText)
                put("secondaryText", m.secondaryText ?: JSONObject.NULL)
                put("detectedTag", m.detectedTag ?: JSONObject.NULL)
                put("disclaimer", m.disclaimer ?: JSONObject.NULL)
                m.trace?.let { t ->
                    put("trace", JSONObject().apply {
                        put("winningModule", t.winningModule)
                        put("confidence", t.confidence.toDouble())
                        put("rulesApplied", JSONArray(t.rulesApplied))
                        put("rootsUsed", JSONArray(t.rootsUsed))
                        put("missingTier1Words", JSONArray(t.missingTier1Words))
                    })
                }
            })
        }
        prefs.edit().putString("chat_history", arr.toString()).apply()
    }

    override fun onCleared() {
        super.onCleared()
        smolVlmEngine.close()
        mlKitVision.close()
        englishTts.shutdown()
        voice.shutdown()
    }
}
