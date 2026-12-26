package com.abhinavxt.debforge.data.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExactMatchTest {

    private fun hit(
        id: Long, title: String, original: String? = null, popularity: Double = 1.0,
        votes: Int = 500, poster: String? = "/p.jpg"
    ) = TmdbMovieResult(id, title, null, poster, null, null, original, popularity, votes)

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

    @Test
    fun `obscure or posterless films are rejected`() {
        assertNull(match(hit(1, "Sintel", votes = 99), hit(2, "Sintel", poster = null)))
    }

    @Test
    fun `one-word titles need more votes than longer ones`() {
        assertNull(MetadataRepository.exactMatch("Sunset", listOf(hit(1, "Sunset", votes = 60))))
        assertEquals(2L, MetadataRepository.exactMatch("Cosmos Laundromat", listOf(hit(2, "Cosmos Laundromat", votes = 60)))?.id)
    }
}
