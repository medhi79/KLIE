package com.karbi.llbot.modules

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SmolVlmTokenizer(tokenizerFile: File) {

    private val vocab = HashMap<String, Int>(50_000)
    private val idToToken = HashMap<Int, String>(50_000)
    private val merges = HashMap<Pair<String, String>, Int>(50_000)
    private val specialTokens = LinkedHashMap<String, Int>()
    private val byteEncoder: Map<Int, Char>
    private val byteDecoder: Map<Char, Byte>
    private val bpeCache = HashMap<String, List<String>>()

    private val splitRegex = Regex(
        """'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)|\s+"""
    )

    init {
        val maps = buildByteMaps()
        byteEncoder = maps.first
        byteDecoder = maps.second

        val root = JSONObject(tokenizerFile.readText(Charsets.UTF_8))
        val modelObj = root.getJSONObject("model")
        val vocabObj = modelObj.getJSONObject("vocab")
        val keys = vocabObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val id = vocabObj.getInt(k)
            vocab[k] = id
            idToToken[id] = k
        }

        val mergesArr = modelObj.optJSONArray("merges")
        if (mergesArr != null) {
            for (i in 0 until mergesArr.length()) {
                val item = mergesArr.get(i)
                when (item) {
                    is String -> {
                        val sp = item.indexOf(' ')
                        if (sp > 0) merges[item.substring(0, sp) to item.substring(sp + 1)] = i
                    }
                    is JSONArray -> {
                        if (item.length() >= 2) merges[item.getString(0) to item.getString(1)] = i
                    }
                }
            }
        }

        val addedArr = root.optJSONArray("added_tokens")
        if (addedArr != null) {
            val entries = mutableListOf<Pair<String, Int>>()
            for (i in 0 until addedArr.length()) {
                val o = addedArr.getJSONObject(i)
                val content = o.optString("content", "")
                val id = o.optInt("id", -1)
                if (content.isNotEmpty() && id >= 0) {
                    entries.add(content to id)
                    vocab[content] = id
                    idToToken[id] = content
                }
            }
            entries.sortedByDescending { it.first.length }.forEach { (k, v) -> specialTokens[k] = v }
        }
    }

    fun tokenId(token: String): Long? = specialTokens[token]?.toLong() ?: vocab[token]?.toLong()

    fun eosTokenIds(): Set<Long> = buildSet {
        tokenId("<end_of_utterance>")?.let { add(it) }
        tokenId("<|im_end|>")?.let { add(it) }
        tokenId("<|endoftext|>")?.let { add(it) }
        add(2L)
    }

    fun encode(text: String): LongArray {
        if (text.isEmpty()) return LongArray(0)
        val out = ArrayList<Long>(text.length / 2 + 16)
        var pos = 0
        while (pos < text.length) {
            var matchedSpecial: Map.Entry<String, Int>? = null
            for (entry in specialTokens.entries) {
                if (text.startsWith(entry.key, pos)) {
                    matchedSpecial = entry
                    break
                }
            }
            if (matchedSpecial != null) {
                out.add(matchedSpecial.value.toLong())
                pos += matchedSpecial.key.length
            } else {
                var nextSpec = text.length
                for (tok in specialTokens.keys) {
                    val idx = text.indexOf(tok, pos)
                    if (idx in (pos + 1) until nextSpec) nextSpec = idx
                }
                encodePlainSegment(text.substring(pos, nextSpec), out)
                pos = nextSpec
            }
        }
        return out.toLongArray()
    }

    fun decode(ids: List<Long>): String {
        val bytes = ArrayList<Byte>(ids.size * 4)
        for (id in ids) {
            val tok = idToToken[id.toInt()] ?: continue
            if (tok in specialTokens) continue
            for (ch in tok) {
                val b = byteDecoder[ch]
                if (b != null) bytes.add(b)
                else for (ub in ch.toString().toByteArray(Charsets.UTF_8)) bytes.add(ub)
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    private fun encodePlainSegment(segment: String, out: MutableList<Long>) {
        for (m in splitRegex.findAll(segment)) {
            val piece = m.value
            val encoded = buildString(piece.length) {
                for (b in piece.toByteArray(Charsets.UTF_8)) {
                    append(byteEncoder[b.toInt() and 0xFF] ?: ' ')
                }
            }
            for (bpeTok in bpe(encoded)) {
                vocab[bpeTok]?.let { out.add(it.toLong()) }
            }
        }
    }

    private fun bpe(token: String): List<String> {
        bpeCache[token]?.let { return it }
        if (token.length <= 1) return listOf(token)
        var word = token.map { it.toString() }
        while (word.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestPair: Pair<String, String>? = null
            for (i in 0 until word.size - 1) {
                val pair = word[i] to word[i + 1]
                val rank = merges[pair]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestPair = pair
                }
            }
            val pair = bestPair ?: break
            val next = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == pair.first && word[i + 1] == pair.second) {
                    next.add(pair.first + pair.second)
                    i += 2
                } else {
                    next.add(word[i])
                    i += 1
                }
            }
            word = next
        }
        if (bpeCache.size < 4096) bpeCache[token] = word
        return word
    }

    private fun buildByteMaps(): Pair, Map<Char, Byte>> {
        val bs = ArrayList<Int>(256)
        for (b in 33..126) bs.add(b)
        for (b in 161..172) bs.add(b)
        for (b in 174..255) bs.add(b)
        val cs = ArrayList<Int>(bs)
        var n = 0
        for (b in 0..255) {
            if (b !in bs) {
                bs.add(b)
                cs.add(256 + n)
                n++
            }
        }
        val enc = HashMap<Int, Char>(256)
        val dec = HashMap<Char, Byte>(256)
        for (i in bs.indices) {
            val ch = cs[i].toChar()
            enc[bs[i]] = ch
            dec[ch] = bs[i].toByte()
        }
        return Pair(enc, dec)
    }
}
