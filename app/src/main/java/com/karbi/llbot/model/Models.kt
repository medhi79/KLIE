package com.karbi.llbot.model

enum class PartOfSpeech { NOUN, VERB, ADJ, PRON, ADV, POSTP, UNKNOWN }
enum class Transitivity { TRANSITIVE, INTRANSITIVE, NONE }
enum class Mood { STATEMENT, YES_NO_QUESTION, WH_QUESTION, IMPERATIVE }
enum class Polarity { POSITIVE, NEGATIVE }
enum class Aspect { SIMPLE, COMPLETED_PAST, PRESENT_PERFECT, PAST_CONTINUOUS, PROGRESSIVE, FUTURE }
enum class ModalType { NONE, CAN, MUST }
enum class InputLanguage { ENGLISH, KARBI, MIXED, UNKNOWN }
enum class LanguageMode { AUTO, KARBI_FIRST, ENGLISH_PROMPT }

enum class SideLanguage(val code: String, val shortName: String, val label: String) {
    OFF("", "Off", "Off (Karbi Only)"),
    ASSAMESE("asm_Beng", "Assamese", "Assamese (asm_Beng)"),
    BODO("brx_Deva", "Bodo", "Bodo (brx_Deva)"),
    HINDI("hin_Deva", "Hindi", "Hindi (hin_Deva)"),
    BENGALI("ben_Beng", "Bengali", "Bengali (ben_Beng)"),
    MANIPURI("mni_Mtei", "Manipuri", "Manipuri (mni_Mtei)"),
    NEPALI("npi_Deva", "Nepali", "Nepali (npi_Deva)"),
    SANSKRIT("san_Deva", "Sanskrit", "Sanskrit (san_Deva)"),
    MARATHI("mar_Deva", "Marathi", "Marathi (mar_Deva)"),
    TAMIL("tam_Taml", "Tamil", "Tamil (tam_Taml)")
}
enum class AppTheme(val label: String, val swatchHex: Long) {
    KARBI_HILLS("Karbi Hills", 0xFF2E7D32),
    INDIGO("Indigo Classic", 0xFF3949AB),
    TERRACOTTA("Warm Terracotta", 0xFFC64724),
    OCEAN("Ocean Teal", 0xFF00838F),
    AMBER("Sunset Amber", 0xFFD97706),
    PLUM("Royal Plum", 0xFF7E22CE),
    ROSE("Rose Blossom", 0xFFBE185D),
    SLATE("Slate Minimal", 0xFF475569)
}

data class LexiconEntry(
    val id: String,
    val english: String,
    val karbi: String,
    val assamese: String = "",
    val pos: PartOfSpeech = PartOfSpeech.UNKNOWN,
    val transitivity: Transitivity = Transitivity.NONE,
    val negForm: String = "",
    val semanticTags: List<String> = emptyList(),
    val tier: Int = 1
)

data class VerifiedSentence(
    val id: String,
    val english: String,
    val karbi: String,
    val assamese: String = "",
    val intent: String = "statement",
    val source: String = ""
)

data class KlieTemplate(
    val id: String,
    val enPattern: String,
    val karbiPattern: String,
    val slots: List<String>,
    val source: String = ""
)

data class GrammarRule(
    val id: String,
    val category: String,
    val name: String,
    val pattern: String,
    val note: String
)

data class EnglishGrammarTables(
    val irregPast: Map<String, String>,
    val ingFix: Map<String, String>,
    val whWords: Map<String, String>,
    val timeAdverbs: Map<String, String>,
    val synonyms: Map<String, String>
)

data class MeaningFrame(
    val rawText: String,
    val detectedLanguage: InputLanguage,
    val parserLayer: String = "Layer1-OfflineClassical",
    val mood: Mood = Mood.STATEMENT,
    val polarity: Polarity = Polarity.POSITIVE,
    val aspect: Aspect = Aspect.SIMPLE,
    val modal: ModalType = ModalType.NONE,
    val whWord: String? = null,
    val timeAdverb: String? = null,
    val subjectPronoun: String? = null,
    val subjectPossessive: String? = null,
    val subjectNoun: String? = null,
    val objPossessive: String? = null,
    val objCount: Int? = null,
    val obj: String? = null,
    val recipient: String? = null,
    val location: String? = null,
    val isInsideLocation: Boolean = false,
    val hasStaticLocPrep: Boolean = false,
    val fromLocation: String? = null,
    val forBeneficiary: String? = null,
    val forBeneficiaryPoss: String? = null,
    val instrument: String? = null,
    val mainVerb: String? = null,
    val predicateAdj: String? = null,
    val degreeModifier: String? = null,
    val isPassive: Boolean = false,
    val locPostposition: String? = null,
    val isPolite: Boolean = false,
    val tokens: List<String> = emptyList()
)

data class ModuleTrace(
    val winningModule: String,
    val confidence: Float,
    val rulesApplied: List<String> = emptyList(),
    val rootsUsed: List<String> = emptyList(),
    val missingTier1Words: List<String> = emptyList()
)

data class BotCandidate(
    val moduleName: String,
    val karbiText: String,
    val englishGloss: String,
    val score: Float,
    val trace: ModuleTrace
)

data class BotReply(
    val karbiText: String,
    val englishGloss: String,
    val trace: ModuleTrace,
    val isFallback: Boolean = false
)

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val primaryText: String,
    val secondaryText: String? = null,
    val detectedTag: String? = null,
    val trace: ModuleTrace? = null,
    val sideLangLabel: String? = null,
    val sideTranslation: String? = null,
    val disclaimer: String? = null,
    val imagePath: String? = null
)
