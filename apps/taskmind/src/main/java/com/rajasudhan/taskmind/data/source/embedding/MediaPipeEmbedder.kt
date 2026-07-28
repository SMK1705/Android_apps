package com.rajasudhan.taskmind.data.source.embedding

import android.content.Context
import com.google.mediapipe.tasks.components.containers.Embedding
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A neural text embedder (#316) — the Universal Sentence Encoder running on-device via MediaPipe. Unlike
 * [HashingEmbedder]'s lexical hashing, this captures *meaning*: it relates "plumber" to "kitchen tap"
 * with zero shared words. It needs a ~6 MB model the user downloads on purpose (see Settings), so it is
 * an opt-in upgrade behind the [Embedder] seam, NOT the default — no model, no download, no change.
 *
 * [embed] returns null until [isModelPresent] and a one-time [ensureLoaded] succeed; every caller of the
 * seam already treats a null embedding as "skip", so an absent or broken model degrades to no-op rather
 * than crashing. The model file is loaded through MediaPipe's own native runtime; nothing here leaves the
 * device (the one-off download is egress-logged by ModelDownloader).
 */
@Singleton
class MediaPipeEmbedder @Inject constructor(
    @ApplicationContext private val context: Context,
) : Embedder {

    override val id = ID
    override val dimension = DIMENSION

    // USE is strongly anisotropic (see #316 device calibration: every note scored 0.6–0.95 to ANY query),
    // so its vectors are mean-centred before comparison; that's what makes cosine actually discriminate.
    override val meanCenter = true

    // Floor for the CENTRED space. Raw USE cosine was uniformly ~0.8 (useless); after mean-centring the
    // distribution spreads to roughly [-0.4, +0.9] with mean ~0. On-device calibration (#316): genuine
    // zero-overlap semantic matches land ~0.53–0.77, near-zero is noise — so 0.50 keeps the real matches
    // and drops the bulk. (A couple of residual "hub" notes still sit ~0.5–0.7; acceptable for an opt-in
    // fallback — full "all-but-the-top" PC removal would tighten it further if ever wanted.)
    override val searchFloor = 0.50f

    private val loadMutex = Mutex()
    @Volatile private var embedder: TextEmbedder? = null
    @Volatile private var failed = false // a model that failed to load once shouldn't be retried every embed

    fun modelFile(): File = File(context.filesDir, MODEL_FILE)

    fun isModelPresent(): Boolean = modelFile().let { it.exists() && it.length() > 0 }

    /** Drop the loaded model so the next embed re-checks the file — call after a download or removal. */
    fun reset() {
        embedder?.close()
        embedder = null
        failed = false
    }

    override suspend fun embed(text: String): FloatArray? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val engine = ensureLoaded() ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val result = engine.embed(clean)
                val embedding: Embedding = result.embeddingResult().embeddings().firstOrNull() ?: return@runCatching null
                // The model is asked to L2-normalise, so cosine is a plain dot product — but normalise
                // again defensively so a stored vector is always unit length regardless of model quirks.
                Vectors.normalize(embedding.floatEmbedding())
            }.getOrNull()
        }
    }

    private suspend fun ensureLoaded(): TextEmbedder? {
        embedder?.let { return it }
        if (failed || !isModelPresent()) return null
        return loadMutex.withLock {
            embedder?.let { return it }
            if (failed) return null
            runCatching {
                val bytes = modelFile().readBytes()
                // MediaPipe wants a DIRECT buffer for a model loaded from a file (vs a bundled asset path).
                val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
                val options = TextEmbedder.TextEmbedderOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buf).build())
                    .setL2Normalize(true)
                    .setQuantize(false)
                    .build()
                TextEmbedder.createFromOptions(context, options)
            }.onFailure { failed = true }.getOrNull().also { embedder = it }
        }
    }

    companion object {
        /** Vector-space identity stored with every neural vector (see [Embedder.id]). */
        const val ID = "use-v1"
        const val DIMENSION = 100 // Universal Sentence Encoder output width
        const val MODEL_FILE = "text_embedder.tflite"
        const val MODEL_URL =
            "https://storage.googleapis.com/mediapipe-models/text_embedder/universal_sentence_encoder/float32/latest/universal_sentence_encoder.tflite"
        const val MODEL_SIZE_MB = 6
    }
}
