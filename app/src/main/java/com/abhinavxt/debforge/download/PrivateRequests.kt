package com.abhinavxt.debforge.download

import java.util.concurrent.ConcurrentHashMap

/**
 * Marks requests that belong to a private browser tab, so the download client reads cookies from the private
 * profile instead of the normal browser's. In memory only: after the process dies a resumed download
 * falls back to the normal cookies (the private profile is wiped by then anyway).
 */
object PrivateRequests {
    /** Request tag: this call is for a private tab. */
    class Tag

    private val tag = Tag()
    private val ids = ConcurrentHashMap.newKeySet<String>()

    /** Set while an application interceptor runs a private call; the cookie jar reads it on the same thread. */
    private val active = ThreadLocal<Boolean>()

    fun mark(id: String, private: Boolean) {
        if (private) ids.add(id) else ids.remove(id)
    }

    fun isPrivate(id: String): Boolean = id in ids

    fun tag(builder: okhttp3.Request.Builder, private: Boolean): okhttp3.Request.Builder =
        if (private) builder.tag(Tag::class.java, tag) else builder

    /** True while the call running on this thread is a private tab's. */
    fun isActive(): Boolean = active.get() == true

    val interceptor = okhttp3.Interceptor { chain ->
        if (chain.request().tag(Tag::class.java) == null) return@Interceptor chain.proceed(chain.request())
        active.set(true)
        try {
            chain.proceed(chain.request())
        } finally {
            active.remove()
        }
    }
}
