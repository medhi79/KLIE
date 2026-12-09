package com.karbi.llbot.modules

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class NeuralGenerationResult(
    val english: String,
    val karbi: String,
    val rawText: String,
    val tokensPerSec: Float
)

sealed class VisionScanOutcome {
    data class Success(val result: NeuralGenerationResult) : VisionScanOutcome()
    data class Failure(val reason: String) : VisionScanOutcome()
}

class MiniMindOnnxEngine(private val context: Context) {
    private val lock = ReentrantLock()
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var embedSession: OrtSession? = null
    private var lmSession: OrtSession? = null
    private var visionSession: OrtSession? = null
    private var tokenizer: SimpleBpeTokenizer? = null
    private var lastInitError: String? = null

    suspend fun ensureInitialized(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (embedSession != null && lmSession != null && tokenizer != null) return@withContext true
            lastInitError = null
            try {
                val modelDir = File(context.filesDir, "models/minimind_3v")
                val emb = File(modelDir, "embed_tokens_int8.onnx")
                val lm = File(modelDir, "minimind_lm_int8.onnx")
                val tok = File(modelDir, "tokenizer.json")
                val vis = modelDir.listFiles()?.firstOrNull {
                    it.name.contains("vision", true) && it.name.endsWith(".onnx", true) && it.length() > 100L
                }
                if (!emb.exists() || !lm.exists() || !tok.exists()) {
                    lastInitError = "Missing core files in models/minimind_3v"
                    return@withContext false
                }
                val opts = OrtSession.SessionOptions().apply {
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    setIntraOpNumThreads(2)
                }
                embedSession = env.createSession(emb.absolutePath, opts)
                lmSession = env.createSession(lm.absolutePath, opts)
                tokenizer = SimpleBpeTokenizer(tok.readText(Charsets.UTF_8))
                if (vis != null) {
                    runCatching { visionSession = env.createSession(vis.absolutePath, opts) }
                        .onFailure { lastInitError = "Vision ONNX error (${vis.name}): ${it.message}" }
                } else {
                    lastInitError = "vision_encoder_int8.onnx not found in extracted archive"
                }
                embedSession != null && lmSession != null && tokenizer != null
            } catch (e: Exception) {
                lastInitError = "${e.javaClass.simpleName}: ${e.message}"
                closeInternal()
                false
            }
        }
    }

    suspend fun translateText(inputText: String, englishToKarbi: Boolean, maxNewTokens: Int = 64): NeuralGenerationResult? =
        withContext(Dispatchers.Default) {
            if (!ensureInitialized()) return@withContext null
            lock.withLock {
                val tok = tokenizer ?: return@withContext null
                val prompt = if (englishToKarbi) {
                    "<|im_start|>user\nTranslate to Hills Karbi: $inputText<|im_end|>\n<|im_start|>assistant\n"
                } else {
                    "<|im_start|>user\nWhat does '$inputText' mean in English?<|im_end|>\n<|im_start|>assistant\n"
                }
                runCatching { runLoop(tok.encode(prompt), null, 0, maxNewTokens, inputText) }.getOrNull()
            }
        }

    suspend fun describeAndTranslateImage(bitmap: Bitmap, maxNewTokens: Int = 64): VisionScanOutcome =
        withContext(Dispatchers.Default) {
            if (!ensureInitialized()) return@withContext VisionScanOutcome.Failure(lastInitError ?: "MiniMind-3V failed to load.")
            lock.withLock {
                val tok = tokenizer ?: return@withContext VisionScanOutcome.Failure("Tokenizer not loaded.")
                val visSess = visionSession ?: return@withContext VisionScanOutcome.Failure(
                    lastInitError ?: "vision_encoder_int8.onnx is missing or unreadable."
                )
                return@withContext try {
                    val visInName = visSess.inputNames.firstOrNull() ?: "pixel_values"
                    val shape = (visSess.inputInfo[visInName]?.info as? TensorInfo)?.shape ?: longArrayOf(1, 3, 256, 256)
                    val isNhwc = shape.size == 4 && shape[3] == 3L && shape[1] != 3L
                    val h = (if (isNhwc) shape.getOrNull(1) else shape.getOrNull(2))?.toInt()?.takeIf { it > 16 } ?: 256
                    val w = (if (isNhwc) shape.getOrNull(2) else shape.getOrNull(3))?.toInt()?.takeIf { it > 16 } ?: 256

                    val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
                    val plane = h * w
                    val ints = IntArray(plane).also { scaled.getPixels(it, 0, w, 0, 0, w, h) }
                    val pixels = FloatArray(3 * plane)
                    for (i in 0 until plane) {
                        val c = ints[i]
                        val r = (((c shr 16) and 0xFF) / 255f - 0.5f) / 0.5f
                        val g = (((c shr 8) and 0xFF) / 255f - 0.5f) / 0.5f
                        val b = ((c and 0xFF) / 255f - 0.5f) / 0.5f
                        if (isNhwc) {
                            pixels[i * 3] = r; pixels[i * 3 + 1] = g; pixels[i * 3 + 2] = b
                        } else {
                            pixels[i] = r; pixels[plane + i] = g; pixels[2 * plane + i] = b
                        }
                    }
                    val inShape = if (isNhwc) longArrayOf(1L, h.toLong(), w.toLong(), 3L) else longArrayOf(1L, 3L, h.toLong(), w.toLong())
                    var imgFlat = FloatArray(0)
                    var imgDim = 0
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(pixels), inShape).use { vt ->
                        visSess.run(mapOf(visInName to vt)).use { res ->
                            val outT = res[0] as OnnxTensor
                            val fb = outT.floatBuffer ?: error("Vision output not float32 (${outT.info.type})")
                            fb.rewind()
                            imgFlat = FloatArray(fb.remaining()).also { fb.get(it) }
                            imgDim = outT.info.shape.last().toInt().coerceAtLeast(1)
                        }
                    }
                    val prompt = "<|im_start|>user\nIdentify this object and translate to Hills Karbi.<|im_end|>\n<|im_start|>assistant\n"
                    val gen = runLoop(tok.encode(prompt), imgFlat, imgDim, maxNewTokens, "Visual Scan")
                    if (gen.karbi.isBlank()) VisionScanOutcome.Failure("Vision model returned empty output.")
                    else VisionScanOutcome.Success(gen)
                } catch (e: Throwable) {
                    VisionScanOutcome.Failure("Vision error (${e.javaClass.simpleName}): ${e.message}")
                }
            }
        }

    private fun runLoop(initialIds: List<Long>, imageFlat: FloatArray?, imageDim: Int, maxNewTokens: Int, fallback: String): NeuralGenerationResult {
        val tok = tokenizer!!; val embSess = embedSession!!; val lmSess = lmSession!!
        val embIn = embSess.inputNames.firstOrNull() ?: "input_ids"
        val lmInputs = lmSess.inputNames
        val lmEmbIn = lmInputs.firstOrNull { it.contains("embed", true) } ?: lmInputs.firstOrNull() ?: "inputs_embeds"
        val startNs = System.nanoTime()
        val ids = initialIds.toMutableList()
        val genIds = mutableListOf<Long>()

        for (step in 0 until maxNewTokens) {
            val arr = ids.toLongArray()
            var textFlat = FloatArray(0); var textDim = 0
            OnnxTensor.createTensor(env, LongBuffer.wrap(arr), longArrayOf(1L, arr.size.toLong())).use { t ->
                embSess.run(mapOf(embIn to t)).use { r ->
                    val outT = r[0] as OnnxTensor
                    val fb = outT.floatBuffer ?: error("Embed output not float32")
                    fb.rewind()
                    textFlat = FloatArray(fb.remaining()).also { fb.get(it) }
                    textDim = outT.info.shape.last().toInt().coerceAtLeast(1)
                }
            }
            val useImg = imageFlat != null && imageFlat.isNotEmpty()
            if (useImg && imageDim != textDim) error("Vision dim ($imageDim) != LM dim ($textDim)")
            val total = (if (useImg) imageFlat!!.size else 0) + textFlat.size
            val seq = total / textDim
            val buf = FloatBuffer.allocate(total).apply { if (useImg) put(imageFlat!!); put(textFlat); rewind() }

            val created = ArrayList<OnnxTensor>(3)
            val feed = HashMap<String, OnnxTensor>(3)
            val nextId = try {
                OnnxTensor.createTensor(env, buf, longArrayOf(1L, seq.toLong(), textDim.toLong())).also { created.add(it); feed[lmEmbIn] = it }
                if ("attention_mask" in lmInputs) {
                    OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(seq) { 1L }), longArrayOf(1L, seq.toLong())).also { created.add(it); feed["attention_mask"] = it }
                }
                if ("position_ids" in lmInputs) {
                    OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(seq) { it.toLong() }), longArrayOf(1L, seq.toLong())).also { created.add(it); feed["position_ids"] = it }
                }
                lmSess.run(feed).use { r ->
                    val lt = r[0] as OnnxTensor
                    val vocab = lt.info.shape.last().toInt()
                    val fb = lt.floatBuffer ?: error("Logits not float32")
                    fb.rewind()
                    fb.position((fb.remaining() - vocab).coerceAtLeast(0))
                    var best = 0; var bestVal = Float.NEGATIVE_INFINITY
                    for (v in 0 until vocab) { val s = fb.get(); if (s > bestVal) { bestVal = s; best = v } }
                    best.toLong()
                }
            } finally { created.forEach { runCatching { it.close() } } }

            if (nextId == tok.eosId || nextId == tok.imEndId) break
            ids.add(nextId); genIds.add(nextId)
        }
        val sec = maxOf(0.01f, (System.nanoTime() - startNs) / 1_000_000_000f)
        val raw = tok.decode(genIds).trim()
        var en = fallback; var mjw = raw
        for (line in raw.lines()) {
            val t = line.trim()
            if (t.startsWith("EN:", true)) en = t.substringAfter(":").trim()
            else if (t.startsWith("MJW:", true) || t.startsWith("Karbi:", true)) mjw = t.substringAfter(":").trim()
        }
        return NeuralGenerationResult(en, mjw, raw, genIds.size / sec)
    }

    private fun closeInternal() {
        runCatching { embedSession?.close() }; runCatching { lmSession?.close() }; runCatching { visionSession?.close() }
        embedSession = null; lmSession = null; visionSession = null; tokenizer = null
    }

    fun reset() = lock.withLock { closeInternal() }
    fun close() = reset()
}
