package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BareTitleTest {

    private fun query(name: String) = BareTitle.query(ReleaseNameParser.parse(name))

    @Test
    fun `plain titles are searched`() {
        assertEquals("Sintel", query("Sintel.mp4"))
        assertEquals("Tears of Steel", query("Tears of Steel.webm"))
        assertEquals("Cosmos Laundromat", query("Cosmos.Laundromat.mp4"))
        assertEquals("Big Buck Bunny", query("big_buck_bunny.mkv"))
    }

    @Test
    fun `personal and generic names are not`() {
        listOf(
            "VID_20231012_123456.mp4", "IMG_1234.MOV", "PXL_20240101_101010.mp4",
            "Screen Recording 2024-01-02.mp4", "Screen_Recording_20240102.mp4",
            "lecture 1.mp4", "a.mp4", "20240102.mp4", "intro.mp4"
        ).forEach { assertNull(it, query(it)) }
    }

    @Test
    fun `only videos the parser left unrecognised are searched`() {
        assertNull(query("Sintel.zip"))
        assertNull(query("poster.jpg"))
        assertNull(query("Sintel.2010.1080p.mkv"))
    }

    @Test
    fun `titles compare without case, punctuation, accents or a leading the`() {
        assertTrue(BareTitle.sameTitle("Amelie", "Amélie"))
        assertTrue(BareTitle.sameTitle("Matrix", "The Matrix"))
        assertTrue(BareTitle.sameTitle("Oceans Eleven", "Ocean's Eleven"))
        assertTrue(BareTitle.sameTitle("spider man", "Spider-Man"))
        assertFalse(BareTitle.sameTitle("Sintel", "Sintel: The Game"))
    }

    @Test
    fun `a video and another file of the same name have different keys`() {
        assertFalse(ReleaseNameParser.parse("Sintel.mp4").groupKey == ReleaseNameParser.parse("Sintel.zip").groupKey)
    }
}
