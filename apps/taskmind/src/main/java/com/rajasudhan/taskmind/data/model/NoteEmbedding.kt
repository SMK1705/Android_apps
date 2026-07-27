package com.rajasudhan.taskmind.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * A note's semantic vector, kept in its own table so the (potentially large) BLOB isn't loaded on
 * every notes query — only when searching or de-duplicating. Cascades on note delete so a removed
 * note never leaves an orphan vector behind. One row per note.
 */
@Entity(
    tableName = "note_embeddings",
    foreignKeys = [
        ForeignKey(
            entity = Note::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
)
data class NoteEmbedding(
    @PrimaryKey val noteId: Int,
    val vector: ByteArray, // little-endian packed floats (see Vectors.toBytes)
    /**
     * Which [com.rajasudhan.taskmind.data.source.embedding.Embedder] produced this vector. Cosine across
     * two different embedders' spaces is meaningless noise, so every vector carries its origin: the index
     * only compares like with like, and a swapped-in embedder re-indexes instead of silently scoring
     * garbage. Existing rows migrate to the hashing embedder's id, which is what in fact produced them.
     */
    @ColumnInfo(defaultValue = com.rajasudhan.taskmind.data.source.embedding.HashingEmbedder.ID)
    val embedderId: String = com.rajasudhan.taskmind.data.source.embedding.HashingEmbedder.ID,
) {
    // Room stores this as a BLOB; equals/hashCode are content-based so the ByteArray compares by value.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NoteEmbedding) return false
        return noteId == other.noteId && vector.contentEquals(other.vector) && embedderId == other.embedderId
    }

    override fun hashCode(): Int = 31 * (31 * noteId + vector.contentHashCode()) + embedderId.hashCode()
}
