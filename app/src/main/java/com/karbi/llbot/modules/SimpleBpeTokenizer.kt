package com.karbi.llbot.modules

import org.json.JSONObject

class SimpleBpeTokenizer(jsonString: String) {
    private val tokenToId = HashMap<String, Long>()
    private val idToToken = HashMap<Long, String>()
    private val specialTokens = HashMap<String, Long>()
    private val bpeRanks = HashMap<Pair<String, String>, Int>()
    val eosId: Long
    val imEndId: Long

    init {
        val root = JSONObject(jsonString)
        val model = root.getJSONObject("model")
        val vocab = model.getJSONObject("vocab")
        for (k in vocab.keys()) {
            val id = vocab.getLong(k)
            tokenToId[k] = id
            idToToken[id] = k
        }
        if (root.has("added_tokens")) {
            val added = root.getJSONArray("added_tokens")
            for (i in 0 until added.length()) {
                val o = added.getJSONObject(i)
                val c = o.getString("content")
                val id = o.getLong("id")
                tokenToId[c] = id
                idToToken[id] = c
                specialTokens[c] = id
            }
        }
        if (model.has("merges")) {
            val merges = model.getJSONArray("merges")
            for (i in 0 until merges.length()) {
                val arrPair = merges.optJSONArray(i)
                if (arrPair != null && arrPair.length() == 2) {
                    bpeRanks[arrPair.getString(0) to arrPair.getString(1)] = i
                } else {
                    val p = merges.optString(i, "").split(" ")
                    if (p.size == 2) bpeRanks[p[0] to p[1]] = i
                }
            }
        }
        eosId = specialTokens["</s>"] ?: specialTokens["<|endoftext|>"] ?: 2L
        imEndId = specialTokens["<|im_end|>"] ?: eosId
    }

    fun encode(text: String): List<Long> {
        val out = mutableListOf<Long>()
        var rem = text
        val specials = specialTokens.keys.sortedByDescending { it.length }
        while (rem.isNotEmpty()) {
            val sp = specials.firstOrNull { rem.startsWith(it) }
            if (sp != null) {
                out.add(specialTokens[sp]!!)
                rem = rem.substring(sp.length)
                continue
            }
            val nextIdx = specials.mapNotNull { rem.indexOf(it).takeIf { i -> i > 0 } }.minOrNull() ?: rem.length
            out.addAll(bpeChunk(rem.substring(0, nextIdx).replace(" ", "Ġ")))
            rem = rem.substring(nextIdx)
        }
        return out
    }

    private fun bpeChunk(chunk: String): List<Long> {
        if (chunk.isEmpty()) return emptyList()
        var word = chunk.map { it.toString() }.toMutableList()
        while (word.size > 1) {
            var bestPair: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val rank = bpeRanks[word[i] to word[i + 1]]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestPair = word[i] to word[i + 1]
                }
            }
            if (bestPair == null) break
            val merged = mutableListOf<String>()
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == bestPair.first && word[i + 1] == bestPair.second) {
                    merged.add(bestPair.first + bestPair.second)
                    i += 2
                } else {
                    merged.add(word[i])
                    i += 1
                }
            }
            word = merged
        }
        return word.map { tokenToId[it] ?: tokenToId["<unk>"] ?: 0L }
    }

    fun decode(ids: List<Long>): String =
        ids.mapNotNull { idToToken[it] }
            .filterNot { specialTokens.containsKey(it) }
            .joinToString("")
            .replace("Ġ", " ")
            .replace("Ċ", "\n")
}
