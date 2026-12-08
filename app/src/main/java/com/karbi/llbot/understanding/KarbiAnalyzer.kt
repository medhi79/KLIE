package com.karbi.llbot.understanding

/**
 * Lightweight Hills Karbi root & affix inspector for learner input and Mistake Diagnosis.
 */
class KarbiAnalyzer {

    data class KarbiAnalysis(
        val tokens: List<String>,
        val hasQuestionMarker: Boolean,
        val aspectMarker: String?
    )

    fun analyze(karbiInput: String): KarbiAnalysis {
        val tokens = karbiInput.trim().lowercase()
            .replace(Regex("[^a-zA-Z0-9\\s'-]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        val hasQ = karbiInput.trim().endsWith("?") || tokens.lastOrNull() == "ma"
        val aspect = when {
            "lo" in tokens -> "-lo (completed)"
            "bom" in tokens -> "-bom (progressive)"
            "ji" in tokens -> "-ji (future)"
            else -> null
        }
        return KarbiAnalysis(tokens = tokens, hasQuestionMarker = hasQ, aspectMarker = aspect)
    }
}
