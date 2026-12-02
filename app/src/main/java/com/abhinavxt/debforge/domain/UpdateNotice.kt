package com.abhinavxt.debforge.domain

object UpdateNotice {
    /** True only for a release newer than both the installed app and the last one announced. */
    fun shouldNotify(remote: String, installed: String, lastNotified: String?): Boolean =
        AppVersion.isNewer(remote, installed) && (lastNotified.isNullOrEmpty() || AppVersion.isNewer(remote, lastNotified))
}
