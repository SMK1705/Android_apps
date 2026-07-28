package com.rajasudhan.taskmind.data.source.embedding

import com.rajasudhan.taskmind.data.source.SettingsManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The [Embedder] the app actually binds (#316). It delegates to the opt-in neural [MediaPipeEmbedder]
 * when the user has enabled it AND its model is present, and otherwise to the always-available lexical
 * [HashingEmbedder]. The choice is deliberately made ONCE per resolution and cached: [id], [dimension],
 * [searchFloor] and [embed] must all reflect the *same* delegate, or a vector could be written in one
 * space and tagged with another's id. [refresh] re-resolves after the user toggles the setting or the
 * model finishes downloading.
 *
 * Because [SemanticIndex.backfill] treats a vector from a different embedder as absent, flipping the
 * setting simply re-indexes on the next Ask/Notes launch — no migration, no data loss, and search keeps
 * working throughout (a half-done re-index just narrows recall until it finishes).
 */
@Singleton
class RoutingEmbedder @Inject constructor(
    private val settingsManager: SettingsManager,
    private val hashing: HashingEmbedder,
    private val neural: MediaPipeEmbedder,
) : Embedder {

    @Volatile private var active: Embedder = resolve()

    private fun resolve(): Embedder =
        if (settingsManager.useNeuralEmbedder && neural.isModelPresent()) neural else hashing

    /** Re-pick the active embedder — call when the toggle changes or the model download completes. */
    fun refresh() {
        active = resolve()
    }

    /** True when the neural embedder is the one actually in effect (for an honest engine label). */
    fun isNeuralActive(): Boolean = active === neural

    override val id: String get() = active.id
    override val dimension: Int get() = active.dimension
    override val searchFloor: Float get() = active.searchFloor
    override val meanCenter: Boolean get() = active.meanCenter

    /**
     * Embed with the active delegate ONLY — deliberately no cross-space fallback. A hashing vector tagged
     * with the neural id (because [id] reads the active delegate) would poison the very invariant this
     * class exists to keep, so when the neural model isn't ready yet [embed] returns null: the note is
     * simply left unindexed and [SemanticIndex.backfill] catches it once the model loads. Search never
     * breaks meanwhile — with no neural vectors yet, semantic scores are empty and ranking falls back to
     * the lexical substring match that runs regardless of the embedder.
     */
    override suspend fun embed(text: String): FloatArray? = active.embed(text)
}
