package com.rajasudhan.taskmind.data.source.embedding

/**
 * Turns a piece of text into a fixed-length unit vector for meaning-ish similarity (semantic-ish
 * search + near-duplicate detection). An interface so the engine is swappable: the shipped
 * [HashingEmbedder] is a dependency-free, near-instant lexical embedder, and a heavier neural
 * embedder (e.g. EmbeddingGemma) could later drop in behind the same seam.
 */
interface Embedder {
    /**
     * Stable identity of this embedder AND its vector space, stored next to every vector it produces.
     * Cosine between vectors from different embedders is meaningless, so this is what lets a swap
     * re-index rather than silently compare across spaces. Bump it whenever the space changes —
     * a new model, a different dimension, or a change to how text is featurised.
     */
    val id: String

    /** Vector length every [embed] returns. Stable for a given embedder so stored vectors stay comparable. */
    val dimension: Int

    /**
     * The similarity at/above which a note counts as "related enough" to surface without a keyword hit.
     * Calibrated PER vector space — a lexical hashing space and a neural space don't share a scale, so
     * this travels with the embedder instead of being one global constant.
     */
    val searchFloor: Float

    /**
     * Whether to mean-centre this embedder's vectors before comparing (#316). Neural sentence encoders
     * are anisotropic — every embedding points roughly the same way, so raw cosine is uniformly high and
     * a few "hub" vectors top every query. Subtracting the corpus centroid removes that shared direction
     * and makes the residuals discriminate. The lexical hashing space doesn't need it, so this defaults off.
     */
    val meanCenter: Boolean get() = false

    /**
     * Embed [text] into an L2-normalised vector (so cosine similarity is a plain dot product), or
     * null when this embedder can't produce one (e.g. a model-backed embedder with no model yet).
     */
    suspend fun embed(text: String): FloatArray?
}
