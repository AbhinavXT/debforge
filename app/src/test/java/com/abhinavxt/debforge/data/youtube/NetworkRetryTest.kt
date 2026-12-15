package com.abhinavxt.debforge.data.youtube

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException

class NetworkRetryTest {
    private fun <T> run(failures: List<Exception>, result: T, calls: IntArray): T = runBlocking {
        fetchWithNetworkRetry(retryDelayMs = 0) {
            val i = calls[0]++
            if (i < failures.size) throw failures[i]
            result
        }
    }

    @Test fun ioFailureOnceThenSucceeds() {
        val calls = IntArray(1)
        assertEquals("ok", run(listOf(IOException("reset")), "ok", calls))
        assertEquals(2, calls[0])
    }

    @Test fun ioFailureTwiceIsNetwork() {
        val calls = IntArray(1)
        try {
            run(listOf(IOException("a"), IOException("b")), "ok", calls)
            fail("expected failure")
        } catch (e: Exception) {
            assertTrue(mapYouTubeFailure(e) is YouTubeException.Network)
        }
        assertEquals(2, calls[0])
    }

    @Test fun blockedIsNotRetried() {
        val calls = IntArray(1)
        try { run(listOf(SignInConfirmNotBotException("bot")), "ok", calls); fail() } catch (e: SignInConfirmNotBotException) {}
        assertEquals(1, calls[0])
    }

    @Test fun unavailableIsNotRetried() {
        val calls = IntArray(1)
        try { run(listOf(ContentNotAvailableException("gone")), "ok", calls); fail() } catch (e: ContentNotAvailableException) {}
        assertEquals(1, calls[0])
    }
}
