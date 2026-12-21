package com.abhinavxt.debforge.ui.browser

import android.os.Bundle
import com.abhinavxt.debforge.domain.DownloadItem
import kotlinx.coroutines.flow.MutableStateFlow

internal const val BROWSER_HOME = "https://duckduckgo.com/"
internal const val MAX_TABS = 10

/** One browser tab: the page state the browser keeps for it. Only the current tab has a live WebView. */
class BrowserTab(val id: Long, val private: Boolean, url: String) {
    @Volatile var url: String = url
    /** The page's title, to name stream downloads by. */
    @Volatile var title: String? = null
    /** The WebView's page and back history while the tab is not showing; memory only. */
    var webState: Bundle? = null

    /** Videos the page loaded, looked up, largest first. */
    val videos = MutableStateFlow<List<DownloadItem>>(emptyList())
    /** URLs already looked up on this page; guarded by itself (requests arrive on WebView threads). */
    val seen = HashSet<String>()
    /** URLs that belong to a stream on this page: never listed on their own. Guarded by [seen]. */
    val partOfStream = HashSet<String>()
    /** Bumped per page, so a lookup finishing after navigating away is dropped. Guarded by [seen]. */
    var page = 0

    val site = MutableStateFlow("")
    val blocked = MutableStateFlow(0)
    /** Whether anything is blocked on the page showing now: set as each page starts. */
    @Volatile var blockingHere = true

    /** The last link the user tapped, for the redirect guard. */
    class Tap(val href: String, val at: Long, val actionable: Boolean = true)
    @Volatile var lastTap: Tap? = null
}

/** The open tabs and which one shows. Immutable: every change returns a new list. */
class TabList private constructor(val tabs: List<BrowserTab>, val currentId: Long, val nextId: Long) {
    val privateCount: Int get() = tabs.count { it.private }
    val current: BrowserTab get() = tabs.first { it.id == currentId }

    /** A new tab, now current; null at the cap. */
    fun open(private: Boolean, url: String = BROWSER_HOME): TabList? =
        if (tabs.size >= MAX_TABS) null else TabList(tabs + BrowserTab(nextId, private, url), nextId, nextId + 1)

    fun select(id: Long): TabList = if (tabs.any { it.id == id }) TabList(tabs, id, nextId) else this

    /** Closing the current tab selects its neighbour; closing the last one leaves a fresh home tab. */
    fun close(id: Long): TabList {
        val i = tabs.indexOfFirst { it.id == id }
        if (i < 0) return this
        val rest = tabs - tabs[i]
        if (rest.isEmpty()) return TabList(listOf(BrowserTab(nextId, false, BROWSER_HOME)), nextId, nextId + 1)
        return TabList(rest, if (id == currentId) rest[minOf(i, rest.lastIndex)].id else currentId, nextId)
    }

    /** What survives a restart: the normal tabs' URLs (newline-joined) and the showing one's index among them. Private tabs never. */
    fun encode(): Pair<String, Int> {
        val normal = tabs.filter { !it.private }
        // A private current tab is not stored: the nearest normal one before it (else after) shows on restart.
        val at = tabs.indexOfFirst { it.id == currentId }
        val shown = tabs.take(at + 1).lastOrNull { !it.private } ?: normal.firstOrNull()
        return normal.joinToString("\n") { it.url } to normal.indexOf(shown).coerceAtLeast(0)
    }

    companion object {
        /** The private profile is wiped exactly when the last private tab goes. */
        fun lastPrivateClosed(before: TabList, after: TabList) = before.privateCount > 0 && after.privateCount == 0

        /**
         * The saved tabs plus tabs opened before they were read. The new ones are kept at the cap (the oldest saved go);
         * [currentExtraId] stays current when set, else the saved current tab does.
         */
        fun merge(saved: TabList, extras: List<BrowserTab>, currentExtraId: Long?): TabList {
            if (extras.isEmpty()) return saved
            val kept = saved.tabs.takeLast((MAX_TABS - extras.size).coerceAtLeast(0))
            val added = extras.take(MAX_TABS).mapIndexed { i, t -> BrowserTab(saved.nextId + i, t.private, t.url) }
            val newCurrent = currentExtraId?.let { id -> added.getOrNull(extras.indexOfFirst { it.id == id }) }
            val tabs = kept + added
            val current = newCurrent?.id ?: kept.firstOrNull { it.id == saved.currentId }?.id ?: tabs.last().id
            return TabList(tabs, current, saved.nextId + added.size)
        }

        fun single(url: String = BROWSER_HOME) = TabList(listOf(BrowserTab(1, false, url)), 1, 2)

        /** The inverse of [encode]; nothing usable gives one home tab. Extra URLs past the cap are dropped. */
        fun decode(urls: String, current: Int): TabList {
            val list = urls.lines().filter { it.isNotBlank() }.take(MAX_TABS)
            if (list.isEmpty()) return single()
            val tabs = list.mapIndexed { i, u -> BrowserTab(i + 1L, false, u) }
            return TabList(tabs, tabs[current.coerceIn(0, tabs.lastIndex)].id, tabs.size + 1L)
        }
    }
}
