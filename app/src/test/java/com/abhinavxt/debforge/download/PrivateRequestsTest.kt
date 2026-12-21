package com.abhinavxt.debforge.download

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateRequestsTest {
    /** What the cookie jar would see: whether the private scope is active while the call runs. */
    private fun scopeSeen(private: Boolean): Boolean {
        var seen = false
        val client = OkHttpClient.Builder()
            .addInterceptor(PrivateRequests.interceptor)
            .addInterceptor(Interceptor { chain ->
                seen = PrivateRequests.isActive()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                    .body(okhttp3.ResponseBody.create(null, "")).build()
            }).build()
        client.newCall(PrivateRequests.tag(Request.Builder().url("https://example.com/a"), private).build()).execute().close()
        return seen
    }

    @Test fun privateCallIsActiveDuringCall() = assertTrue(scopeSeen(true))
    @Test fun normalCallIsNot() = assertFalse(scopeSeen(false))
    @Test fun scopeEndsAfterCall() {
        scopeSeen(true)
        assertFalse(PrivateRequests.isActive())
    }

    @Test fun markAndUnmark() {
        PrivateRequests.mark("direct:x", true)
        assertTrue(PrivateRequests.isPrivate("direct:x"))
        PrivateRequests.mark("direct:x", false)
        assertEquals(false, PrivateRequests.isPrivate("direct:x"))
    }
}
