package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkExportTest {
    @Test fun joinsOnePerLine() {
        assertEquals("a\nb\nc", LinkExport.join(listOf("a", "b", "c")))
        assertEquals("a", LinkExport.join(listOf("a")))
        assertEquals("", LinkExport.join(emptyList()))
    }

    @Test fun outcomeNoneAllPartial() {
        assertEquals(LinkExport.Outcome.NONE, LinkExport.outcome(3, 0))
        assertEquals(LinkExport.Outcome.ALL, LinkExport.outcome(3, 3))
        assertEquals(LinkExport.Outcome.PARTIAL, LinkExport.outcome(3, 2))
        assertEquals(LinkExport.Outcome.ALL, LinkExport.outcome(1, 1))
    }

    private fun http(code: Int) = retrofit2.HttpException(
        retrofit2.Response.error<Any>(code, okhttp3.ResponseBody.create(null, ""))
    )

    @Test fun batchStopsOnAuthAndRateLimitOnly() {
        assertTrue(LinkExport.stopsBatch(http(401)))
        assertTrue(LinkExport.stopsBatch(http(403)))
        assertTrue(LinkExport.stopsBatch(http(429)))
        assertFalse(LinkExport.stopsBatch(http(404)))
        assertFalse(LinkExport.stopsBatch(http(500)))
        assertFalse(LinkExport.stopsBatch(java.io.IOException()))
        assertFalse(LinkExport.stopsBatch(null))
    }

    @Test fun shareOfferedOnlyForServiceFiles() {
        assertTrue(LinkExport.canResolve(ProviderId.REAL_DEBRID, "abc"))
        assertTrue(LinkExport.canResolve(ProviderId.TORBOX, "1:2"))
        assertFalse(LinkExport.canResolve(ProviderId.DIRECT, "https://x.test/f"))
        assertFalse(LinkExport.canResolve(ProviderId.LOCAL, "content://x"))
        assertFalse(LinkExport.canResolve(ProviderId.REAL_DEBRID, " "))
    }
}
