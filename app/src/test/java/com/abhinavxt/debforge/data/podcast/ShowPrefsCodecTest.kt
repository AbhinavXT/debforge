package com.abhinavxt.debforge.data.podcast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowPrefsCodecTest {
    @Test fun roundTrip() {
        val m = mapOf("https://a.example/feed" to ShowPrefs(1.5f, 30, 15), "https://b.example/f" to ShowPrefs(null, 0, 45))
        assertEquals(m, ShowPrefsCodec.decode(ShowPrefsCodec.encode(m)))
    }

    @Test fun defaultsAreNotStored() {
        assertEquals("", ShowPrefsCodec.encode(mapOf("https://a/f" to ShowPrefs())))
        assertTrue(ShowPrefsCodec.decode("https://a/f\t\t0\t0").isEmpty())
    }

    @Test fun badInputIsDropped() {
        assertTrue(ShowPrefsCodec.decode(null).isEmpty())
        assertTrue(ShowPrefsCodec.decode("garbage\n\t1\t2\t3").isEmpty())
        val m = ShowPrefsCodec.decode("https://a/f\t99\t5000\t-4")
        assertEquals(ShowPrefs(null, MAX_SHOW_SKIP_SEC, 0), m["https://a/f"])
    }
}
