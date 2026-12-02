package com.abhinavxt.debforge.ui.active

import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Test

class BulkSelectionTest {
    private fun row(id: String, state: DownloadState) = ActiveRow(
        DownloadEntity(
            id = id, provider = ProviderId.REAL_DEBRID, filename = "$id.mkv", sourceRef = "", downloadUrl = "", host = "",
            filesize = 1, chunksAllowed = 1, state = state
        ),
        live = null
    )

    private val rows = listOf(
        row("d", DownloadState.DOWNLOADING), row("q", DownloadState.QUEUED),
        row("p", DownloadState.PAUSED), row("f", DownloadState.FAILED)
    )

    @Test fun stopTakesOnlyRunningAndQueuedSelected() =
        assertEquals(listOf("q", "d"), idsToStop(rows, setOf("d", "q", "p", "f", "gone")))

    @Test fun stopSkipsUnselected() = assertEquals(listOf("q"), idsToStop(rows, setOf("q", "p")))

    @Test fun deleteHandlesRunningLast() = assertEquals(listOf("q", "p", "f", "d"), idsToDelete(rows, setOf("d", "q", "p", "f")))

    @Test fun deleteSkipsFinishedAndGone() =
        assertEquals(listOf("q"), idsToDelete(rows + row("c", DownloadState.COMPLETED), setOf("q", "c", "gone")))

    @Test fun selectionDropsVanishedRows() = assertEquals(setOf("d"), liveSelection(rows, setOf("d", "gone")))

    @Test fun emptySelectionStaysEmpty() = assertEquals(emptySet<String>(), liveSelection(rows, emptySet()))
}
