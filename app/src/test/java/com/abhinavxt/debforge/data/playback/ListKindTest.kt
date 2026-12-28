package com.abhinavxt.debforge.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListKindTest {
    private val v1 = "aaaaaaaaaaa"
    private val meta = YouTubeMeta("Title", null, null)
    private val base = AudioListsState().create("a", "Mix").create("v", "Mix", ListKind.VIDEO)

    private fun AudioListsState.list(id: String) = playlists.first { it.id == id }

    @Test fun namesAreUniquePerKind() {
        assertEquals("Mix", base.list("a").name)
        assertEquals("Mix", base.list("v").name)
        assertEquals("mix (2)", base.create("v2", "mix", ListKind.VIDEO).list("v2").name)
        val renamed = base.create("v2", "Other", ListKind.VIDEO).rename("v2", "Mix")
        assertEquals("Mix (2)", renamed.list("v2").name)
        assertEquals(ListKind.VIDEO, renamed.list("v2").kind)
    }

    @Test fun jsonRoundTripKeepsKind() {
        val s = base.add("v", listOf("d1"))
        assertEquals(s, decodeAudioLists(encodeFavourites(s), encodePlaylists(s), encodeYouTubeMeta(s)))
    }

    @Test fun jsonWithoutKindIsAudioAndAudioListsStayUnmarked() {
        val old = """[{"i":"p","n":"P","t":["x"]},{"i":"q","n":"Q","t":[],"k":"zzz"}]"""
        assertEquals(listOf(ListKind.AUDIO, ListKind.AUDIO), decodeAudioLists(null, old).playlists.map { it.kind })
        assertFalse(encodePlaylists(AudioListsState().create("p", "P")).contains("\"k\""))
    }

    @Test fun videoListsStoreYouTubeItemsAsVideo() {
        val (s, r) = base.addYouTube("v", v1, YouTubeMode.AUDIO, meta)
        assertEquals(YouTubeAddResult.ADDED, r)
        assertEquals(listOf("yt:v:$v1"), s.list("v").trackIds)
        assertEquals(YouTubeAddResult.ALREADY_IN_LIST, s.addYouTube("v", v1, YouTubeMode.VIDEO, meta).second)
        assertEquals(listOf("yt:v:$v1", "d1"), s.add("v", listOf("yt:a:$v1", "d1")).list("v").trackIds)
        assertEquals(listOf("yt:a:$v1"), base.add("a", listOf("yt:a:$v1")).list("a").trackIds)
    }

    @Test fun createWithMakesAVideoList() {
        val items = listOf(
            PlaylistEntry.YouTube(v1, YouTubeMode.AUDIO) to meta,
            PlaylistEntry.YouTube(v1, YouTubeMode.VIDEO) to meta,
            PlaylistEntry.Download("d1") to meta,
        )
        val (s, r) = base.createWith("n", "Mix", items, ListKind.VIDEO)!!
        assertEquals(Playlist("n", "Mix (2)", listOf("yt:v:$v1", "d1"), ListKind.VIDEO), s.list("n"))
        assertEquals(2, r.saved)
        assertEquals(ListKind.VIDEO, s.typedPlaylists().first { it.id == "n" }.kind)
    }

    @Test fun moveByPickSeesTheCurrentTokens() {
        val s = base.add("v", listOf("x", "y", "z"))
        fun toEnd(token: String, target: String): (List<String>) -> Pair<Int, Int>? = { t ->
            (t.indexOf(token) to t.indexOf(target)).takeIf { it.first >= 0 && it.second >= 0 }
        }
        assertEquals(listOf("y", "z", "x"), s.move("v", toEnd("x", "z")).list("v").trackIds)
        // An entry removed before the move shifts the others; they are still found by token.
        assertEquals(listOf("z", "y"), s.remove("v", "x").move("v", toEnd("z", "y")).list("v").trackIds)
        assertEquals(s.remove("v", "x"), s.remove("v", "x").move("v", toEnd("x", "z")))
        assertEquals(s, s.move("nope", toEnd("x", "z")))
    }

    @Test fun moveReorders() {
        val s = base.add("v", listOf("1", "2", "3"))
        assertEquals(listOf("2", "3", "1"), s.move("v", 0, 2).list("v").trackIds)
        assertEquals(listOf("3", "1", "2"), s.move("v", 2, 0).list("v").trackIds)
        assertEquals(s, s.move("v", 1, 1))
        assertEquals(s, s.move("v", -1, 0))
        assertEquals(s, s.move("v", 0, 3))
        assertEquals(s, s.move("nope", 0, 1))
    }
}
