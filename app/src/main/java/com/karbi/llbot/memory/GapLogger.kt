package com.karbi.llbot.memory

/**
 * Closed-loop KLIE gap logger: records missing Tier-1 words or unhandled patterns
 * so teachers can verify them and expand engine coverage.
 */
class GapLogger {
    data class GapRecord(val input: String, val missingWords: List<String>, val reason: String)

    private val gaps = mutableListOf<GapRecord>()

    fun logGap(input: String, missingWords: List<String>, reason: String) {
        if (gaps.none { it.input.equals(input, ignoreCase = true) }) {
            gaps.add(GapRecord(input, missingWords, reason))
        }
    }

    fun getAllGaps(): List<GapRecord> = gaps.toList()
}
