package com.karbi.llbot.understanding

import com.karbi.llbot.data.KarbiRepository
import com.karbi.llbot.model.InputLanguage

class InputLanguageDetector(private val repo: KarbiRepository) {

    private val commonEnglishMarkers = setOf(
        "i", "you", "he", "she", "we", "they", "am", "is", "are", "was", "were",
        "do", "did", "does", "not", "to", "the", "a", "at", "in", "my", "your", "hello"
    )

    fun detect(text: String): InputLanguage {
        val tokens = text.lowercase()
            .replace(Regex("[^a-zA-Z0-9\\s'-]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        if (tokens.isEmpty()) return InputLanguage.UNKNOWN

        var karbiHits = 0
        var englishHits = 0

        for (token in tokens) {
            if (repo.findTier1ByKarbi(token) != null || token in setOf("ne", "nang", "alang", "ma", "lo", "bom", "ji")) {
                karbiHits++
            }
            if (token in commonEnglishMarkers || repo.findTier1ByEnglish(token) != null) {
                englishHits++
            }
        }

        return when {
            karbiHits > 0 && englishHits == 0 -> InputLanguage.KARBI
            englishHits > 0 && karbiHits == 0 -> InputLanguage.ENGLISH
            karbiHits > 0 && englishHits > 0 -> InputLanguage.MIXED
            else -> InputLanguage.ENGLISH
        }
    }
}
