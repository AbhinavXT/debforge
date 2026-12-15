package com.abhinavxt.debforge.domain

/** Copying and sharing the download links a service mints for the user's own files. */
object LinkExport {
    enum class Outcome { NONE, ALL, PARTIAL }

    /** One link per line, the format downloaders (JDownloader, wget -i, a NAS) take. */
    fun join(urls: List<String>): String = urls.joinToString("\n")

    /** How [resolved] of [total] links went: nothing copied, everything copied, or some of it. */
    fun outcome(total: Int, resolved: Int): Outcome = when {
        resolved <= 0 -> Outcome.NONE
        resolved >= total -> Outcome.ALL
        else -> Outcome.PARTIAL
    }

    /** A failure that every other file would hit too (bad or expired token, rate limit), so a batch stops there. */
    fun stopsBatch(cause: Throwable?): Boolean = (cause as? retrofit2.HttpException)?.code() in setOf(401, 403, 429)

    /** Whether a playing file's link can be asked of its service (not a plain link or a local file, which have their own sharing). */
    fun canResolve(provider: ProviderId, sourceRef: String): Boolean =
        provider != ProviderId.DIRECT && provider != ProviderId.LOCAL && sourceRef.isNotBlank()
}
