package com.abhinavxt.debforge.data.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExactMatchTest {

    private fun hit(id: Long, title: String, original: String? = null, popularity: Double = 1.0) =
        TmdbMovieResult(id, title, null, null, null, null, original, popularity)

    private fun match(vararg hits: TmdbMovieResult) = MetadataRepository.exactMatch("Sintel", hits.toList())?.id

    @Test
    fun `near misses are rejected`() {
        assertNull(match(hit(1, "Sintel: The Making Of"), hit(2, "Sinte")))
        assertNull(match())
    }

    @Test
    fun `most popular exact match wins over a more popular near miss`() {
        assertEquals(3L, match(hit(1, "Sintel 2", popularity = 99.0), hit(2, "Sintel"), hit(3, "SINTEL", popularity = 5.0)))
    }

    @Test
    fun `original title counts`() {
        assertEquals(4L, match(hit(4, "Translated", original = "Sintel")))
    }
}
