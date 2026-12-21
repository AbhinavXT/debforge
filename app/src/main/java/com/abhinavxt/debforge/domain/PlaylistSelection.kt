package com.abhinavxt.debforge.domain

/**
 * Selection rules for a playlist list. Selections are sets of [YouTubeSearchResult.url] (the row key).
 * A row is selectable unless it is unavailable; [downloaded] holds the urls of rows already downloaded or queued:
 * they are selectable but not selected by default.
 */
object PlaylistSelection {
    private fun List<PlaylistVideo>.positionOf(url: String) = indexOfFirst { it.result.url == url }

    /** The selectable rows from [anchor] to [target] inclusive, in either order; empty if either is not loaded. */
    fun range(items: List<PlaylistVideo>, anchor: String, target: String): Set<String> {
        val a = items.positionOf(anchor)
        val b = items.positionOf(target)
        if (a < 0 || b < 0) return emptySet()
        return items.subList(minOf(a, b), maxOf(a, b) + 1).filter { !it.unavailable }.map { it.result.url }.toSet()
    }

    /** [selected] plus every selectable row between its first and last selected row; unchanged if fewer than two rows are selected. */
    fun selectBetween(items: List<PlaylistVideo>, selected: Set<String>): Set<String> {
        val picked = items.indices.filter { items[it].result.url in selected }
        if (picked.size < 2) return selected
        return selected + items.subList(picked.first(), picked.last() + 1).filter { !it.unavailable }.map { it.result.url }
    }

    /** Every selectable loaded row that is not selected becomes selected, and the reverse. */
    fun invert(items: List<PlaylistVideo>, selected: Set<String>): Set<String> =
        items.filter { !it.unavailable && it.result.url !in selected }.map { it.result.url }.toSet()

    /**
     * The selection after [added] rows were loaded behind [loaded]: they join it only if every selectable, not
     * downloaded loaded row was selected (the user had "everything" selected). Added rows that are unavailable or downloaded never join.
     */
    fun inheritOnNewPage(loaded: List<PlaylistVideo>, added: List<PlaylistVideo>, selected: Set<String>, downloaded: Set<String> = emptySet()): Set<String> {
        val all = loaded.filter { !it.unavailable && it.result.url !in downloaded }.all { it.result.url in selected }
        if (!all) return selected
        return selected + added.filter { !it.unavailable && it.result.url !in downloaded }.map { it.result.url }
    }

    /** What a freshly loaded playlist has selected: everything selectable that is not already downloaded or queued. */
    fun initialSelection(items: List<PlaylistVideo>, downloaded: Set<String>): Set<String> =
        items.filter { !it.unavailable && it.result.url !in downloaded }.map { it.result.url }.toSet()
}
