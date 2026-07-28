package com.rajasudhan.taskmind.data.source.embedding

import com.rajasudhan.taskmind.data.source.SettingsManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The embedder the app binds (#316): neural when enabled + present, else lexical, with the tagging
 *  invariant that a vector is never produced in one space and labelled with another's id. */
class RoutingEmbedderTest {

    private val settings = mockk<SettingsManager>(relaxed = true)
    private val hashing = HashingEmbedder()
    private val neural = mockk<MediaPipeEmbedder>(relaxed = true)

    init {
        every { neural.id } returns MediaPipeEmbedder.ID
        every { neural.dimension } returns MediaPipeEmbedder.DIMENSION
        every { neural.searchFloor } returns 0.55f
    }

    private fun router() = RoutingEmbedder(settings, hashing, neural)

    @Test
    fun default_usesTheLexicalEmbedder() = runTest {
        every { settings.useNeuralEmbedder } returns false

        val r = router()
        assertEquals(HashingEmbedder.ID, r.id)
        assertFalse(r.isNeuralActive())
        assertTrue(r.embed("kitchen tap") != null) // lexical always produces a vector
    }

    @Test
    fun enabledButModelAbsent_fallsBackToLexical() {
        every { settings.useNeuralEmbedder } returns true
        every { neural.isModelPresent() } returns false

        val r = router()
        assertEquals(HashingEmbedder.ID, r.id) // no model yet -> stay lexical, don't tag as neural
        assertFalse(r.isNeuralActive())
    }

    @Test
    fun enabledAndModelPresent_usesTheNeuralEmbedder_withItsOwnIdAndFloor() {
        every { settings.useNeuralEmbedder } returns true
        every { neural.isModelPresent() } returns true

        val r = router()
        assertTrue(r.isNeuralActive())
        assertEquals(MediaPipeEmbedder.ID, r.id)
        assertEquals(MediaPipeEmbedder.DIMENSION, r.dimension)
        assertEquals(0.55f, r.searchFloor)
    }

    @Test
    fun refresh_rePicksTheActiveEmbedder_afterTheSettingChanges() {
        every { settings.useNeuralEmbedder } returns false
        every { neural.isModelPresent() } returns true
        val r = router()
        assertFalse(r.isNeuralActive())

        every { settings.useNeuralEmbedder } returns true
        r.refresh()

        assertTrue(r.isNeuralActive()) // the toggle takes effect on refresh, not silently mid-call
    }

    @Test
    fun neuralActiveButNotReady_returnsNull_neverAHashingVectorTaggedAsNeural() = runTest {
        every { settings.useNeuralEmbedder } returns true
        every { neural.isModelPresent() } returns true
        coEvery { neural.embed(any()) } returns null // model file present but not loaded yet

        val r = router()

        // The invariant: while the id reads as neural, embed must NOT fall back to a lexical vector —
        // that vector would be stored tagged "use-v1" and poison the space. Better a null (skip) than a lie.
        assertEquals(MediaPipeEmbedder.ID, r.id)
        assertNull(r.embed("kitchen tap"))
    }
}
