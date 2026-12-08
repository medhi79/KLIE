package com.medhi79.klie.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

data class NeuralGenerationResult(val english: String, val karbi: String, val rawText: String, val tokensPerSec: Float)

class MiniMindOnnxEngine(private val context: Context) {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var embedSession: OrtSession? = null
    private var lmSession: OrtSession? = null
    private var visionSession: OrtSession? = null
    private var tokenizer: SimpleBpeTokenizer? = null

    suspend fun initialize(): Boolean = withContext(Dispatchers.IO) {
        try {
            val modelDir = File(context.filesDir, "models/minimind_3v").apply { mkdirs() }
            val prefix = "models/minimind_3v"
            for (name in listOf("embed_tokens_int8.onnx", "minimind_lm_int8.onnx", "tokenizer.json", "vision_encoder_int8.onnx")) {
                val dest = File(modelDir, name)
                if (!dest.exists() || dest.length() == 0L) {
                    runCatching { context.assets.open("$prefix/$name").use { inp -> dest.outputStream().use { inp.copyTo(it) } } }
                }
            }
            val opts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(4)
            }
            val emb = File(modelDir, "embed_tokens_int8.onnx")
            val lm = File(modelDir, "minimind_lm_int8.onnx")
            val tok = File(modelDir, "tokenizer.json")
            val vis = File(modelDir, "vision_encoder_int8.onnx")
            if (emb.exists() && lm.exists() && tok.exists()) {
                embedSession = env.createSession(emb.absolutePath, opts)
                lmSession = env.createSession(lm.absolutePath, opts)
                tokenizer = SimpleBpeTokenizer(tok.readText(Charsets.UTF_8))
            }
            if (vis.exists() && vis.length() > 0L) visionSession = env.createSession(vis.absolutePath, opts)
            embedSession != null && lmSession != null && tokenizer != null
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun translateText(inputText: String, englishToKarbi: Boolean, maxNewTokens: Int = 64): NeuralGenerationResult = withContext(Dispatchers.Default) {
        val tok = tokenizer ?: return@withContext NeuralGenerationResult(inputText, "[Model loading...]", "", 0f)
        val prompt = if (englishToKarbi) "<|im_start|>user\nTranslate to Hills Karbi: $inputText<|im_end|>\n<|im_start|>assistant\n"
        else "<|im_start|>user\nWhat does '$inputText' mean in English?<|im_end|>\n<|im_start|>assistant\n"
        runLoop(tok.encode(prompt), null, maxNewTokens, inputText)
    }

    suspend fun describeAndTranslateImage(bitmap: Bitmap, maxNewTokens: Int = 64): NeuralGenerationResult = withContext(Dispatchers.Default) {
        val tok = tokenizer ?: return@withContext NeuralGenerationResult("Image Scan", "[Model loading...]", "", 0f)
        val visSess = visionSession ?: return@withContext NeuralGenerationResult("Image Scan", "[Vision model missing]", "", 0f)
        val scaled = Bitmap.createScaledBitmap(bitmap, 256, 256, true)
        val pixels = FloatArray(3 * 256 * 256)
        val ints = IntArray(256 * 256)
        scaled.getPixels(ints, 0, 256, 0, 0, 256, 256)
        val plane = 256 * 256
        for (i in 0 until plane) {
            val c = ints[i]
            pixels[i] = (((c shr 16) and 0xFF) / 255f - 0.5f) / 0.5f
            pixels[plane + i] = (((c shr 8) and 0xFF) / 255f - 0.5f) / 0.5f
            pixels[2 * plane + i] = ((c and 0xFF) / 255f - 0.5f) / 0.5f
        }
        val imgEmbeds = OnnxTensor.createTensor(env, FloatBuffer.wrap(pixels), longArrayOf(1, 3, 256, 256)).use { vt ->
            visSess.run(mapOf("pixel_values" to vt)).use { res ->
                @Suppress("UNCHECKED_CAST")
                (res[0].value as Array<Array<FloatArray>>)[0]
            }
        }
        val prompt = "<|im_start|>user\nIdentify this object and translate to Hills Karbi.<|im_end|>\n<|im_start|>assistant\n"
        runLoop(tok.encode(prompt), imgEmbeds, maxNewTokens, "Visual Scan")
    }

    private fun runLoop(initialIds: List<Long>, imageEmbeds: Array<FloatArray>?, maxNewTokens: Int, fallback: String): NeuralGenerationResult {
        val tok = tokenizer!!
        val embSess = embedSession!!
        val lmSess = lmSession!!
        val startNs = System.nanoTime()
        val ids = initialIds.toMutableList()
        val genIds = mutableListOf<Long>()

        for (step in 0 until maxNewTokens) {
            val arr = ids.toLongArray()
            val textEmbeds = OnnxTensor.createTensor(env, LongBuffer.wrap(arr), longArrayOf(1, arr.size.toLong())).use { t ->
                embSess.run(mapOf("input_ids" to t)).use { r ->
                    @Suppress("UNCHECKED_CAST")
                    (r[0].value as Array<Array<FloatArray>>)[0]
                }
            }
            val combined = if (imageEmbeds != null) Array(imageEmbeds.size + textEmbeds.size) { i ->
                if (i < imageEmbeds.size) imageEmbeds[i] else textEmbeds[i - imageEmbeds.size]
            } else textEmbeds

            val seq = combined.size
            val dim = combined[0].size
            val buf = FloatBuffer.allocate(seq * dim).apply { for (row in combined) put(row); rewind() }
            val nextId = OnnxTensor.createTensor(env, buf, longArrayOf(1, seq.toLong(), dim.toLong())).use { e ->
                lmSess.run(mapOf("inputs_embeds" to e)).use { r ->
                    @Suppress("UNCHECKED_CAST")
                    val last = (r[0].value as Array<Array<FloatArray>>)[0][seq - 1]
                    var best = 0
                    var bestVal = Float.NEGATIVE_INFINITY
                    for (v in last.indices) if (last[v] > bestVal) { bestVal = last[v]; best = v }
                    best.toLong()
                }
            }
            if (nextId == tok.eosId || nextId == tok.imEndId) break
            ids.add(nextId)
            genIds.add(nextId)
        }

        val sec = maxOf(0.01f, (System.nanoTime() - startNs) / 1_000_000_000f)
        val raw = tok.decode(genIds).trim()
        var en = fallback
        var mjw = raw
        for (line in raw.lines()) {
            val t = line.trim()
            if (t.startsWith("EN:", true)) en = t.substringAfter(":").trim()
            else if (t.startsWith("MJW:", true)) mjw = t.substringAfter(":").trim()
        }
        return NeuralGenerationResult(en, mjw, raw, genIds.size / sec)
    }

    fun close() { embedSession?.close(); lmSession?.close(); visionSession?.close() }
}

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
        for (k in vocab.keys()) { val id = vocab.getLong(k); tokenToId[k] = id; idToToken[id] = k }
        if (root.has("added_tokens")) {
            val added = root.getJSONArray("added_tokens")
            for (i in 0 until added.length()) {
                val o = added.getJSONObject(i)
                val c = o.getString("content"); val id = o.getLong("id")
                tokenToId[c] = id; idToToken[id] = c; specialTokens[c] = id
            }
        }
        if (model.has("merges")) {
            val merges = model.getJSONArray("merges")
            for (i in 0 until merges.length()) {
                val p = merges.getString(i).split(" ")
                if (p.size == 2) bpeRanks[p[0] to p[1]] = i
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
            if (sp != null) { out.add(specialTokens[sp]!!); rem = rem.substring(sp.length); continue }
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
                if (rank != null && rank < bestRank) { bestRank = rank; bestPair = word[i] to word[i + 1] }
            }
            if (bestPair == null) break
            val merged = mutableListOf<String>()
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == bestPair.first && word[i + 1] == bestPair.second) {
                    merged.add(bestPair.first + bestPair.second); i += 2
                } else { merged.add(word[i]); i += 1 }
            }
            word = merged
        }
        return word.map { tokenToId[it] ?: tokenToId["<unk>"] ?: 0L }
    }

    fun decode(ids: List<Long>): String =
        ids.mapNotNull { idToToken[it] }.filterNot { specialTokens.containsKey(it) }
            .joinToString("").replace("Ġ", " ").replace("Ċ", "\n")
}
