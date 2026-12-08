package com.karbi.llbot.arbiter

import com.karbi.llbot.data.KarbiRepository
import com.karbi.llbot.memory.SessionMemory
import com.karbi.llbot.model.BotReply
import com.karbi.llbot.model.MeaningFrame
import com.karbi.llbot.modules.FallbackModule
import com.karbi.llbot.modules.ReplyModule

/**
 * Scores competing modules, enforces Tier-1 modern Hills Karbi purity,
 * and returns the winning reply alongside its learner trace.
 */
class Arbiter(
    private val repo: KarbiRepository,
    private val modules: List<ReplyModule>,
    private val fallback: FallbackModule = FallbackModule()
) {
    fun decide(frame: MeaningFrame, memory: SessionMemory): BotReply {
        val candidates = modules
            .mapNotNull { it.generate(frame, memory) }
            .filter { passesKarbiVerifier(it.karbiText) }
            .sortedByDescending { it.score }

        val winner = candidates.firstOrNull() ?: fallback.generate(frame, memory)
        return BotReply(
            karbiText = winner.karbiText,
            englishGloss = winner.englishGloss,
            trace = winner.trace,
            isFallback = winner.moduleName == fallback.name
        )
    }

    /** Hard-blocks quarantined Tier-2 historical words from generated output. */
    private fun passesKarbiVerifier(karbiText: String): Boolean {
        val tokens = karbiText.lowercase().replace(Regex("[^a-z0-9\\s'-]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        return tokens.none { repo.isQuarantinedHistorical(it) }
    }
}
