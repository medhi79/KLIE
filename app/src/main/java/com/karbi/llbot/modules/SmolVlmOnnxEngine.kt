package com.karbi.llbot.modules

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

class SmolVlmOnnxEngine(
    private val context: Context,
    private val modelManager: SmolVlmModelManager
) {
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val mutex = Mutex()

    private var visionSession: OrtSession? = null
    private var embedSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var tokenizer: SmolVlmTokenizer? = null

    private fun sessionOptions(): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(4)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
    }

    private fun ensureLoaded() {
        if (!modelManager.isReady()) {
            throw IllegalStateException("SmolVLM-256M model is not downloaded yet.")
        }
        if (tokenizer == null) {
            tokenizer = SmolVlmTokenizer(modelManager.tokenizerFile)
        }
        val opts = sessionOptions()
        if (visionSession == null) {
            visionSession = env.createSession(modelManager.visionEncoderFile.absolutePath, opts)
        }
        if (embedSession == null) {
            embedSession = env.createSession(modelManager.embedTokensFile.absolutePath, opts)
        }
        if (decoderSession == null) {
            decoderSession = env.createSession(modelManager.decoderFile.absolutePath, opts)
        }
    }

    suspend fun identifyObject(uri: Uri): VisionScanResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                ensureLoaded()
                val vSess = visionSession!!
                val eSess = embedSession!!
                val dSess = decoderSession!!
                val tok = tokenizer!!

                val chw = preprocessImage(uri, 512)
                    ?: return@withContext VisionScanResult.Failure("Could not decode captured photo.")

                // 1. Encode 512x512 image into visual embeddings
                val (visualFlat, hiddenSize) = runVisionEncoder(vSess, chw, 512)
                val numVisualTokens = (visualFlat.size / hiddenSize).coerceAtLeast(1)

                // 2. Build SmolVLM single-image prompt with exact visual token count
                val imageTokens = "<image>".repeat(numVisualTokens)
                val prompt = "<|im_start|>User:<fake_token_around_image><global-img>$imageTokens<fake_token_around_image>Name the single main object in 1 to 3 simple English words.<end_of_utterance>\nAssistant:"
                val inputIds = tok.encode(prompt)
                val imageTokenId = tok.tokenId("<image>") ?: 49190L

                // 3. Embed text tokens and inject visual features at <image> slots
                val mergedEmbeds = buildMergedEmbeddings(eSess, inputIds, imageTokenId, visualFlat, hiddenSize)

                // 4. Autoregressive greedy decoding (max 10 English tokens)
                val generatedIds = decodeObjectPhrase(eSess, dSess, tok, mergedEmbeds, inputIds.size, hiddenSize, maxNewTokens = 10)
                val rawText = tok.decode(generatedIds)
                val cleaned = cleanObjectPhrase(rawText)

                if (cleaned.isBlank()) {
                    VisionScanResult.Failure("SmolVLM could not identify a clear object. Try centering the object in better light.")
                } else {
                    VisionScanResult.Success(
                        detectedEnglish = cleaned,
                        scanType = "SmolVLM-256M",
                        detail = "Offline Vision Model → Offline Karbi"
                    )
                }
            }.getOrElse { e ->
                VisionScanResult.Failure("SmolVLM error: ${e.message ?: e::class.java.simpleName}")
            }
        }
    }

    private fun runVisionEncoder(vSess: OrtSession, chw: FloatArray, size: Int): Pair<FloatArray, Int> {
        val pvInfo = vSess.inputInfo["pixel_values"]?.info as? TensorInfo
        val pvRank = pvInfo?.shape?.size ?: 5
        val pvShape = if (pvRank == 4) {
            longArrayOf(1L, 3L, size.toLong(), size.toLong())
        } else {
            longArrayOf(1L, 1L, 3L, size.toLong(), size.toLong())
        }

        val inputs = LinkedHashMap<String, OnnxTensor>()
        try {
            inputs["pixel_values"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), pvShape)

            val maskNode = vSess.inputInfo["pixel_attention_mask"]
            if (maskNode != null) {
                val mInfo = maskNode.info as? TensorInfo
                val mRank = mInfo?.shape?.size ?: 4
                val mShape = if (mRank == 3) {
                    longArrayOf(1L, size.toLong(), size.toLong())
                } else {
                    longArrayOf(1L, 1L, size.toLong(), size.toLong())
                }
                val count = size * size
                if (mInfo?.type == OnnxJavaType.BOOL) {
                    val bb = ByteBuffer.allocateDirect(count)
                    for (i in 0 until count) bb.put(1.toByte())
                    bb.rewind()
                    inputs["pixel_attention_mask"] = OnnxTensor.createTensor(env, bb, mShape, OnnxJavaType.BOOL)
                } else {
                    val ones = LongArray(count) { 1L }
                    inputs["pixel_attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(ones), mShape)
                }
            }

            vSess.run(inputs).use { res ->
                val outName = vSess.outputNames.first()
                val outTensor = res.get(outName).get() as OnnxTensor
                val outShape = outTensor.info.shape
                val hidden = outShape.lastOrNull()?.toInt()?.takeIf { it > 0 } ?: 576
                val fb = outTensor.floatBuffer
                val flat = FloatArray(fb.remaining())
                fb.get(flat)
                return flat to hidden
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    private fun buildMergedEmbeddings(
        eSess: OrtSession,
        inputIds: LongArray,
        imageTokenId: Long,
        visualFlat: FloatArray,
        hiddenSize: Int
    ): FloatArray {
        val seqLen = inputIds.size
        val idInputName = eSess.inputNames.first()
        val idTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), longArrayOf(1L, seqLen.toLong()))
        val embeds: FloatArray
        try {
            eSess.run(mapOf(idInputName to idTensor)).use { res ->
                val outTensor = res.get(eSess.outputNames.first()).get() as OnnxTensor
                val fb = outTensor.floatBuffer
                embeds = FloatArray(fb.remaining())
                fb.get(embeds)
            }
        } finally {
            idTensor.close()
        }

        val maxVisTokens = visualFlat.size / hiddenSize
        var visIdx = 0
        for (pos in 0 until seqLen) {
            if (inputIds[pos] == imageTokenId && visIdx < maxVisTokens) {
                System.arraycopy(visualFlat, visIdx * hiddenSize, embeds, pos * hiddenSize, hiddenSize)
                visIdx++
            }
        }
        return embeds
    }

    private fun embedSingleToken(eSess: OrtSession, tokenId: Long, hiddenSize: Int): FloatArray {
        val idInputName = eSess.inputNames.first()
        val idTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(tokenId)), longArrayOf(1L, 1L))
        try {
            eSess.run(mapOf(idInputName to idTensor)).use { res ->
                val outTensor = res.get(eSess.outputNames.first()).get() as OnnxTensor
                val fb = outTensor.floatBuffer
                val arr = FloatArray(minOf(fb.remaining(), hiddenSize))
                fb.get(arr)
                return arr
            }
        } finally {
            idTensor.close()
        }
    }

    private fun decodeObjectPhrase(
        eSess: OrtSession,
        dSess: OrtSession,
        tok: SmolVlmTokenizer,
        promptEmbeds: FloatArray,
        promptLen: Int,
        hiddenSize: Int,
        maxNewTokens: Int
    ): List<Long> {
        val eosIds = tok.eosTokenIds()
        val generated = mutableListOf<Long>()

        val pastInputNames = dSess.inputNames.filter { it.startsWith("past_key_values.") }.sorted()
        val hasPositionIds = "position_ids" in dSess.inputNames
        val hasAttentionMask = "attention_mask" in dSess.inputNames

        val samplePastInfo = pastInputNames.firstOrNull()?.let { dSess.inputInfo[it]?.info as? TensorInfo }
        val numKvHeads = samplePastInfo?.shape?.getOrNull(1)?.takeIf { it > 0 } ?: 3L
        val headDim = samplePastInfo?.shape?.getOrNull(3)?.takeIf { it > 0 } ?: 64L

        val initialKvTensors = mutableListOf<OnnxTensor>()
        var prevResult: OrtSession.Result? = null
        var curEmbeds = promptEmbeds
        var curSeqLen = promptLen
        var totalSeqLen = promptLen

        try {
            for (step in 0 until maxNewTokens) {
                val stepInputs = LinkedHashMap<String, OnnxTensor>()
                val ownedThisStep = mutableListOf<OnnxTensor>()

                val embTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(curEmbeds),
                    longArrayOf(1L, curSeqLen.toLong(), hiddenSize.toLong())
                )
                stepInputs["inputs_embeds"] = embTensor
                ownedThisStep.add(embTensor)

                if (hasAttentionMask) {
                    val mask = LongArray(totalSeqLen) { 1L }
                    val maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(mask), longArrayOf(1L, totalSeqLen.toLong()))
                    stepInputs["attention_mask"] = maskTensor
                    ownedThisStep.add(maskTensor)
                }

                if (hasPositionIds) {
                    val pastLen = totalSeqLen - curSeqLen
                    val pos = LongArray(curSeqLen) { i -> (pastLen + i).toLong() }
                    val posTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(pos), longArrayOf(1L, curSeqLen.toLong()))
                    stepInputs["position_ids"] = posTensor
                    ownedThisStep.add(posTensor)
                }

                if (step == 0) {
                    for (pName in pastInputNames) {
                        val emptyKv = OnnxTensor.createTensor(
                            env,
                            FloatBuffer.allocate(0),
                            longArrayOf(1L, numKvHeads, 0L, headDim)
                        )
                        stepInputs[pName] = emptyKv
                        initialKvTensors.add(emptyKv)
                    }
                } else {
                    val lastRes = prevResult!!
                    for (pName in pastInputNames) {
                        val presentName = pName.replaceFirst("past_key_values.", "present.")
                        val kvTensor = lastRes.get(presentName).get() as OnnxTensor
                        stepInputs[pName] = kvTensor
                    }
                }

                val newResult = dSess.run(stepInputs)
                ownedThisStep.forEach { runCatching { it.close() } }
                if (step == 0) {
                    initialKvTensors.forEach { runCatching { it.close() } }
                    initialKvTensors.clear()
                }
                prevResult?.close()
                prevResult = newResult

                val logitsTensor = newResult.get("logits").get() as OnnxTensor
                val lShape = logitsTensor.info.shape
                val vocabSize = lShape.last().toInt()
                val fb = logitsTensor.floatBuffer
                val offset = (curSeqLen - 1) * vocabSize
                fb.position(offset)

                var bestId = 0
                var bestScore = Float.NEGATIVE_INFINITY
                for (v in 0 until vocabSize) {
                    val score = fb.get()
                    if (score > bestScore) {
                        bestScore = score
                        bestId = v
                    }
                }

                val nextToken = bestId.toLong()
                if (nextToken in eosIds) break
                generated.add(nextToken)

                val decodedSoFar = tok.decode(generated)
                if (decodedSoFar.contains('\n') || decodedSoFar.contains('.')) break

                curEmbeds = embedSingleToken(eSess, nextToken, hiddenSize)
                curSeqLen = 1
                totalSeqLen += 1
            }
        } finally {
            initialKvTensors.forEach { runCatching { it.close() } }
            runCatching { prevResult?.close() }
        }
        return generated
    }

    private fun preprocessImage(uri: Uri, targetSize: Int): FloatArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > targetSize * 2 || bounds.outHeight / sample > targetSize * 2) {
            sample *= 2
        }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: return null

        val rot = readExifRotation(uri)
        val oriented = if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { raw.recycle() }
        } else raw

        val scaled = Bitmap.createScaledBitmap(oriented, targetSize, targetSize, true)
        if (scaled !== oriented) oriented.recycle()

        return try {
            val pixels = IntArray(targetSize * targetSize)
            scaled.getPixels(pixels, 0, targetSize, 0, 0, targetSize, targetSize)
            val planeSize = targetSize * targetSize
            val chw = FloatArray(3 * planeSize)
            for (i in 0 until planeSize) {
                val px = pixels[i]
                val r = ((px shr 16) and 0xFF) / 255.0f
                val g = ((px shr 8) and 0xFF) / 255.0f
                val b = (px and 0xFF) / 255.0f
                chw[i] = (r - 0.5f) / 0.5f
                chw[planeSize + i] = (g - 0.5f) / 0.5f
                chw[2 * planeSize + i] = (b - 0.5f) / 0.5f
            }
            chw
        } finally {
            scaled.recycle()
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { s ->
                when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    private fun cleanObjectPhrase(raw: String): String = raw
        .replace(Regex("^(this is |it is |the main object is |there is |a |an |the )", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[^a-zA-Z0-9\\s-]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .split(" ")
        .filter { it.isNotBlank() }
        .take(3)
        .joinToString(" ")

    fun close() {
        runCatching { visionSession?.close() }
        runCatching { embedSession?.close() }
        runCatching { decoderSession?.close() }
        visionSession = null
        embedSession = null
        decoderSession = null
        tokenizer = null
    }
}
