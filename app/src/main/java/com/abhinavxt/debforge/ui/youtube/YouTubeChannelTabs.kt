package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.domain.ChannelTab

/** What a channel tab showed when the user left it: the loaded rows and where the next page starts ([P], null: no more). */
internal class ChannelTabCache<I, P> {
    class Entry<I, P>(val items: List<I>, val next: P?)

    private val entries = HashMap<ChannelTab, Entry<I, P>>()

    fun save(tab: ChannelTab, items: List<I>, next: P?) { entries[tab] = Entry(items, next) }
    fun get(tab: ChannelTab): Entry<I, P>? = entries[tab]
}

/** The tabs a channel has, in the order the chips show them. */
internal fun orderedChannelTabs(tabs: Set<ChannelTab>): List<ChannelTab> = ChannelTab.entries.filter { it in tabs }

/** Videos when the channel has it (or the tab list could not be read), otherwise the first tab it does have. */
internal fun startChannelTab(tabs: List<ChannelTab>): ChannelTab =
    if (tabs.isEmpty() || ChannelTab.VIDEOS in tabs) ChannelTab.VIDEOS else tabs.first()

/** Whether a tap on [tab] does something: another tab, or the current one when it came up empty (a retry). */
internal fun shouldSwitchChannelTab(current: ChannelTab, tab: ChannelTab, tabs: List<ChannelTab>, currentEmpty: Boolean, loading: Boolean): Boolean =
    tab in tabs && !loading && (tab != current || currentEmpty)
