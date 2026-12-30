package com.abhinavxt.debforge.download

import com.abhinavxt.debforge.data.local.DownloadDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Hands out destination paths. Hold [lock] from asking for a path until the row that claims it is written. */
@Singleton
class DownloadPaths @Inject constructor(private val downloadDao: DownloadDao) {
    /**
     * Serializes path resolution + insert. Without it, two quick enqueues of
     * same-named files (common with TorBox: many torrents contain "Sample.mkv"
     * or identically named episodes) could both pick the same free path.
     */
    val lock = Mutex()

    /** A free path for [name] in the folder that holds [finalPath]. */
    suspend fun sibling(finalPath: String, name: String): String {
        val saf = SafPaths.parse(finalPath)
        return if (saf != null) unique(saf.treeUri, saf.dirs.joinToString("/"), name)
        else unique(File(finalPath).parent.orEmpty(), "", name)
    }

    /**
     * If "dir/name" is taken, insert " (1)", " (2)", ... before the extension.
     * "Taken" means: a file (or its .part) exists on disk, OR another tracked
     * download already targets that path. The DB check matters because queued
     * items don't create their .part until they start — previously two queued
     * files with the same name got the same path and the second one to finish
     * silently replaced the first (verifyAndPromote deletes an existing final).
     *
     * [root] is a plain folder path or a folder picked with the system picker
     * (tree URI); [sub] is the optional library subfolder ("" for none).
     */
    suspend fun unique(root: String, sub: String, name: String): String {
        fun pathFor(fileName: String): String = downloadPathIn(root, sub, fileName)

        suspend fun taken(path: String): Boolean =
            withContext(Dispatchers.IO) {
                DownloadFiles.exists(path) || DownloadFiles.exists(DownloadFiles.partPathFor(path))
            } || downloadDao.isFinalPathClaimed(path)

        val base = pathFor(name)
        if (!taken(base)) return base
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = pathFor("$stem ($i)$ext")
            if (!taken(candidate)) return candidate
            i++
        }
    }
}
