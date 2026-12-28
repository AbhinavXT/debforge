package com.abhinavxt.debforge.ui.media

import com.abhinavxt.debforge.domain.FileKind
import org.junit.Assert.assertEquals
import org.junit.Test

class EmptyMessageTest {
    @Test fun noMatchesOnlyForASearch() {
        assertEquals(EmptyMessage.NOTHING, emptyMessage("", FileKind.Audio, null))
        assertEquals(EmptyMessage.NOTHING, emptyMessage("  ", FileKind.File, null))
        assertEquals(EmptyMessage.NO_MATCH, emptyMessage("x", FileKind.Audio, null))
        assertEquals(EmptyMessage.EMPTY_LIST, emptyMessage("", FileKind.Video, "some-playlist"))
    }
}
