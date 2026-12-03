package com.abhinavxt.debforge.download

/** Which folders the app made per title (Movies/<title>, Shows/<show>, Shows/<show>/Season NN), pure string logic. */
object TitleFolders {
    private val SEASON = Regex("Season \\d+")

    /** True if the folder made of the first [depth] of [segments] is one the app created for a single title or season. */
    fun isTitleFolder(segments: List<String>, depth: Int): Boolean {
        if (depth < 2 || depth > segments.size) return false
        val parent = segments[depth - 2]
        if (parent == "Movies" || parent == "Shows") return true
        return depth >= 3 && segments[depth - 3] == "Shows" && SEASON.matches(segments[depth - 1])
    }

    /**
     * Depths to try removing (when empty) for a file inside [dirs], deepest first; stops at the first folder that isn't
     * a title folder. Only folders strictly below the first [rootDepth] segments (the download folder) qualify.
     */
    fun removableDepths(dirs: List<String>, rootDepth: Int = 0): List<Int> =
        dirs.size.downTo(rootDepth + 1).takeWhile { isTitleFolder(dirs, it) }.toList()
}
