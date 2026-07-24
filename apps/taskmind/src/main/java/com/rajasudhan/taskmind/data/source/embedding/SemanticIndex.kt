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
        val q = embedder.embed(query) ?: return emptyMap()
        val out = HashMap<Int, Float>()
        for (e in dao.getAllEmbeddings(embedder.id)) {
            val v = Vectors.fromBytes(e.vector)
            if (v.size != q.size) continue // belt-and-braces: never cosine across dimensions
            val sim = Vectors.cosine(q, v)
            if (sim >= floor) out[e.noteId] = sim
        }
        return out
    }
}
