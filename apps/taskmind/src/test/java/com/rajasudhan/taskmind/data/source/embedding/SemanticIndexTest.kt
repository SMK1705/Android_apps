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

    // ---- mean-centering fixes anisotropy (#316) ----

    /**
     * A deliberately ANISOTROPIC embedder, mimicking what the on-device USE calibration showed: every
     * vector shares a large common "hub" component, so raw cosine is uniformly high and can't tell notes
     * apart. Each text gets that hub plus a tiny distinctive residual. [meanCenter] is togglable so a test
     * can compare with/without centering.
     */
    private class AnisotropicEmbedder(override val meanCenter: Boolean) : Embedder {
        override val id = "aniso-v1"
        override val dimension = 4
        override val searchFloor = 0.0f
        private val hub = floatArrayOf(4f, 4f, 4f, 4f)
        private val residual = mapOf(
            "A" to floatArrayOf(1f, 0f, 0f, 0f),
            "B" to floatArrayOf(0f, 1f, 0f, 0f),
            "C" to floatArrayOf(0f, 0f, 1f, 0f),
        )
        override suspend fun embed(text: String): FloatArray {
            val r = residual[text] ?: floatArrayOf(0f, 0f, 0f, 1f)
            return Vectors.normalize(FloatArray(4) { hub[it] + r[it] })
        }
    }

    @Test
    fun withoutCentering_anisotropyMakesUnrelatedNotesScoreNearlyAsHighAsTheMatch() = runTest {
        val index = SemanticIndex(AnisotropicEmbedder(meanCenter = false), dao)
        index.index(1, "A", null); index.index(2, "B", null); index.index(3, "C", null)

        val scores = index.scores("A", floor = -1f) // include negatives so every note is inspectable
        // The hub dominates: the true match (1) barely beats the unrelated notes — cosine is useless here.
        assertTrue(scores.getValue(2) > 0.95f)
        assertTrue(scores.getValue(1) - scores.getValue(2) < 0.05f)
    }

    @Test
    fun withCentering_theTrueMatchSeparatesCleanlyFromUnrelatedNotes() = runTest {
        val index = SemanticIndex(AnisotropicEmbedder(meanCenter = true), dao)
        index.index(1, "A", null); index.index(2, "B", null); index.index(3, "C", null)

        val scores = index.scores("A", floor = -1f) // include negatives so every note is inspectable
        // Centring removes the shared hub: the match (1) stays high, the unrelated ones (2,3) collapse.
        assertTrue("true match should score high", scores.getValue(1) > 0.8f)
        assertTrue("unrelated notes should fall well below the match", scores.getValue(1) - scores.getValue(2) > 0.7f)
        assertTrue(scores.getValue(2) < 0.1f)
    }
}
