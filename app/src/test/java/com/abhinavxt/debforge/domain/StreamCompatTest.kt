package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamCompatTest {
    @Test fun readsUpToLimitAcrossBuffers() {
        val data = ByteArray(20_000) { it.toByte() }
        assertEquals(20_000, data.inputStream().readUpTo(30_000).size)
        val cut = data.inputStream().readUpTo(10_001)
        assertEquals(10_001, cut.size)
        assertEquals(data[10_000], cut[10_000])
        assertEquals(0, ByteArray(0).inputStream().readUpTo(5).size)
    }
}
