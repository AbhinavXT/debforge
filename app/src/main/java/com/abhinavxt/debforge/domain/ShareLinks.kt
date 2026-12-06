package com.abhinavxt.debforge.domain

/** The links the players share. Only public ones: a debrid service's signed or direct download link carries the account's token. */
object ShareLinks {
    /** A youtu.be link at the current second; no time under 5 s (the start is the same). */
    fun youtube(videoId: String, positionMs: Long): String {
        val s = positionMs / 1000
        return "https://youtu.be/$videoId" + if (s >= 5) "?t=$s" else ""
    }

    /**
     * The original link of a file: only a link the user added themselves (the "direct link" service), never what a
     * debrid service minted. Null when there is none to share.
     */
    fun original(provider: ProviderId, sourceRef: String): String? {
        if (provider != ProviderId.DIRECT) return null
        val ref = DirectLinkParser.withoutAudioPrefix(sourceRef).trim()
        val ok = ref.startsWith("http://", true) || ref.startsWith("https://", true)
        return ref.takeIf { ok && ' ' !in it }
    }

    /** A track: its YouTube video, else a podcast episode's public stream address; a local file has none. */
    fun audio(videoId: String?, remoteUrl: String?, positionMs: Long): String? =
        videoId?.let { youtube(it, positionMs) }
            ?: remoteUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
}
