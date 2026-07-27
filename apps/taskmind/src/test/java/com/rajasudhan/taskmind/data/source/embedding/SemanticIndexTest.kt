package com.rajasudhan.taskmind.data.source.embedding

import com.rajasudhan.taskmind.testutil.FakeTaskMindDao
import com.rajasudhan.taskmind.testutil.aNote
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The semantic layer over the fake DAO with the real hashing embedder. */
class SemanticIndexTest {

    private val dao = FakeTaskMindDao()
    private val index = SemanticIndex(HashingEmbedder(), dao)

    @Test
    fun scores_ranksRelatedNotesAboveUnrelatedOnes() = runTest {
        index.index(1, "Fix the kitchen tap", "leaking under the sink")
        index.index(2, "Buy birthday gift for mom", "")

        val scores = index.scores("kitchen tap repair")
        assertTrue("related note should clear the floor", scores.containsKey(1))
        assertFalse("unrelated note should be below the floor", scores.containsKey(2))
    }

    @Test
    fun backfill_embedsNotesThatLackAVector() = runTest {
        dao.insertNote(aNote(id = 0, title = "Renew passport", summary = "before August"))
        dao.insertNote(aNote(id = 0, title = "Call the plumber", summary = ""))

        index.backfill()

        assertTrue(dao.getAllEmbeddings().size == 2)
        // A second backfill is a no-op (both already embedded).
        index.backfill()
        assertTrue(dao.getAllEmbeddings().size == 2)
    }

    // ---- swapping the embedder must never mix vector spaces (#316) ----

    /** A stand-in "neural" embedder: a different id, a different dimension, its own floor. */
    private class OtherEmbedder(override val id: String = "other-v1") : Embedder {
        override val dimension = 8
        override val searchFloor = 0.6f
        override suspend fun embed(text: String): FloatArray =
            Vectors.normalize(FloatArray(dimension) { i -> ((text.hashCode() shr i) and 1).toFloat() + 0.1f })
    }

    @Test
    fun index_tagsEachVectorWithTheEmbedderThatProducedIt() = runTest {
        index.index(1, "Fix the kitchen tap", "")

        assertEquals(HashingEmbedder.ID, dao.getAllEmbeddings().single().embedderId)
    }

    @Test
    fun scores_ignoresVectorsFromADifferentEmbedder_ratherThanComparingAcrossSpaces() = runTest {
        // A vector left behind by another embedder must never be cosine'd against this one's query.
        index.index(1, "Fix the kitchen tap", "leaking under the sink")
        val stale = dao.getAllEmbeddings().single()
        dao.upsertEmbedding(stale.copy(noteId = 2, embedderId = "other-v1"))

        val scores = index.scores("kitchen tap repair")

        assertTrue(scores.containsKey(1))
        assertFalse("a foreign-space vector must be skipped, not scored", scores.containsKey(2))
    }

    @Test
    fun backfill_afterAnEmbedderSwap_reIndexesInsteadOfLeavingStaleVectors() = runTest {
        dao.insertNote(aNote(id = 0, title = "Renew passport", summary = "before August"))
        index.backfill()
        assertEquals(HashingEmbedder.ID, dao.getAllEmbeddings().single().embedderId)

        // Swap the embedder (what a neural drop-in does) and run the same backfill the app already
        // runs on launch — the old vector is replaced, not left to be compared against the new space.
        val swapped = SemanticIndex(OtherEmbedder(), dao)
        swapped.backfill()

        val stored = dao.getAllEmbeddings().single()
        assertEquals("other-v1", stored.embedderId)
        assertEquals(8, Vectors.fromBytes(stored.vector).size) // re-embedded in the NEW dimension
    }

    @Test
    fun searchFloor_comesFromTheActiveEmbedder_soEachSpaceKeepsItsOwnCalibration() {
        assertEquals(0.35f, SemanticIndex(HashingEmbedder(), dao).searchFloor)
        assertEquals(0.6f, SemanticIndex(OtherEmbedder(), dao).searchFloor)
    }
}
