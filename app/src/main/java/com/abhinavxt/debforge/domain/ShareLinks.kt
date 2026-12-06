package com.abhinavxt.debforge.domain

/** The links the players share. Only public ones: a debrid service's signed or direct download link carries the account's token. */
object ShareLinks {
    /** A youtu.be link at the current second; no time under 5 s (the start is the same). */
    fun youtube(videoId: String, positionMs: Long): String {
        val s = positionMs / 1000
        return "https://youtu.be/$videoId" + if (s >= 5) "?t=$s" else ""
    }

    private val CREDENTIAL = Regex("(token|key|sig|signature|secret|auth|password|passwd|session|apikey|expires)", RegexOption.IGNORE_CASE)

    /** An http(s) address with nothing private in it: no query, fragment or user:pass@, and no credential-looking part. */
    fun isPublicUrl(url: String): Boolean {
        val u = url.trim()
        if (!(u.startsWith("http://", true) || u.startsWith("https://", true)) || u.any { it.isWhitespace() }) return false
        if ('?' in u || '#' in u) return false
        val rest = u.substringAfter("://")
        if ('@' in rest.substringBefore('/')) return false
        return !CREDENTIAL.containsMatchIn(rest.substringAfter('/', ""))
    }

    /**
     * The original link of a file: a downloaded YouTube video's page, or an address the user added themselves (the
     * "direct link" service, a podcast episode), never what a debrid service minted. Null when there is none to share.
     */
    fun original(provider: ProviderId, sourceRef: String, positionMs: Long = 0): String? {
        if (provider != ProviderId.DIRECT) return null
        val ref = DirectLinkParser.withoutAudioPrefix(sourceRef).trim()
        YouTubeLinks.parseSourceRef(ref)?.let { return youtube(it.videoId, positionMs) }
        return ref.takeIf { isPublicUrl(it) }
    }

    /** A track: its YouTube video, else a podcast episode's public stream address; a local file has none. */
    fun audio(videoId: String?, remoteUrl: String?, positionMs: Long): String? =
        videoId?.let { youtube(it, positionMs) } ?: remoteUrl?.takeIf { isPublicUrl(it) }
}
