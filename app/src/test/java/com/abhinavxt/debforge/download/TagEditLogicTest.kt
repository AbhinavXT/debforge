package com.abhinavxt.debforge.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TagEditLogicTest {
    @Test fun blankTitleRejected() {
        assertNull(TagEditLogic.normalize("  ", null, null, null))
        assertNull(TagEditLogic.normalize("", "a", "b", "c"))
    }

    @Test fun nullTitleKeepsAndBulkFieldsPass() {
        val t = TagEditLogic.normalize(null, " A ", null, "AA")!!
        assertNull(t.title); assertNull(t.album)
        assertEquals("A", t.artist); assertEquals("AA", t.albumArtist)
    }

    @Test fun clearedAlbumIsEmptyNotNull() = assertEquals("", TagEditLogic.normalize("T", null, "  ", null)!!.album)

    @Test fun editedRowIsLeftAloneByMetadataPass() = assertFalse(LocalMetadataLogic.needsCheck("Edited", TagEditLogic.normalize("Edited", null, "", null)!!.album))
}
