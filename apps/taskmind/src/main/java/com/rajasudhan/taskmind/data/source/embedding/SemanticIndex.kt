package com.rajasudhan.taskmind.data.source.embedding

import com.rajasudhan.taskmind.data.local.TaskMindDao
import com.rajasudhan.taskmind.data.model.NoteEmbedding
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's semantic layer: embeds notes (via [Embedder]), stores their vectors, and answers the two
 * questions that need meaning rather than keywords — "is this new capture a near-duplicate of
 * something I already saved?" (dedup) and "which notes are relevant to this query?" (search).
 */
@Singleton
class SemanticIndex @Inject constructor(
    private val embedder: Embedder,
    private val dao: TaskMindDao,
) {
    /** The text that represents a note/item for embedding: its title plus one-line summary. */
    fun textFor(title: String, summary: String?): String =
        listOf(title.trim(), summary?.trim().orEmpty()).filter { it.isNotBlank() }.joinToString(". ")

    /**
     * The active embedder's similarity floor. Lives on the embedder because it's calibrated per vector
     * space — callers ask the index rather than hard-coding a constant that only suits one embedder.
     */
    val searchFloor: Float get() = embedder.searchFloor

    /** Embed a note's [title]+[summary] and store the vector under [noteId]. No-op if it can't embed. */
    suspend fun index(noteId: Int, title: String, summary: String?) {
        val vec = embedder.embed(textFor(title, summary)) ?: return
        dao.upsertEmbedding(NoteEmbedding(noteId, Vectors.toBytes(vec), embedder.id))
    }

    /**
     * Embed any note that lacks a vector *from the active embedder* — a cheap catch-up for notes saved
     * before indexing existed, and the re-index that makes swapping an embedder safe (#316): a vector
     * from a previous embedder doesn't count as present, so it gets replaced rather than compared
     * against the new space. Existing callers already run this on Ask/Notes launch, so a swap heals
     * itself without a migration step.
     */
    suspend fun backfill() {
        val have = dao.embeddedNoteIds(embedder.id).toHashSet()
        for (note in dao.getNotesList()) {
            if (note.id !in have) index(note.id, note.title, note.summary)
        }
    }

    /**
     * Relevance scores of stored notes against [query]: note-id → cosine, for notes scoring above
     * [floor]. Only vectors from the ACTIVE embedder are considered — a stale vector from another
     * embedder is skipped rather than scored, so a half-finished re-index degrades recall instead of
     * inventing nonsense similarities. Empty when [query] can't be embedded or nothing is indexed.
     */
    suspend fun scores(query: String, floor: Float = searchFloor): Map<Int, Float> {
        val q0 = embedder.embed(query) ?: return emptyMap()
        val stored = dao.getAllEmbeddings(embedder.id).mapNotNull { e ->
            val v = Vectors.fromBytes(e.vector)
            if (v.size == q0.size) e.noteId to v else null // never cosine across dimensions
        }
        if (stored.isEmpty()) return emptyMap()

        // Anisotropic spaces (neural): remove the corpus centroid so the shared "hub" direction, which
        // otherwise makes every note ~equally similar to any query, cancels out and the residuals
        // discriminate. Centre both the query and each note by the SAME mean, then re-normalise so cosine
        // is still a plain dot product. Lexical space is isotropic, so it's compared as-is.
        val (q, vecs) = if (embedder.meanCenter) {
            val mean = centroid(stored.map { it.second })
            Vectors.normalize(subtract(q0, mean)) to stored.map { it.first to Vectors.normalize(subtract(it.second, mean)) }
        } else {
            q0 to stored
        }

        val out = HashMap<Int, Float>()
        for ((id, v) in vecs) {
            val sim = Vectors.cosine(q, v)
            if (sim >= floor) out[id] = sim
        }
        return out
    }

    /** Element-wise mean of a non-empty list of equal-length vectors — the corpus centroid. */
    private fun centroid(vectors: List<FloatArray>): FloatArray {
        val mean = FloatArray(vectors[0].size)
        for (v in vectors) for (i in v.indices) mean[i] += v[i]
        val n = vectors.size.toFloat()
        for (i in mean.indices) mean[i] /= n
        return mean
    }

    private fun subtract(a: FloatArray, b: FloatArray): FloatArray =
        FloatArray(a.size) { a[it] - b[it] }
}
