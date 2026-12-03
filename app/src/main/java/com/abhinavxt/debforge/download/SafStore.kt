package com.abhinavxt.debforge.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * File operations on [SafPaths] paths through the Storage Access Framework.
 * Blocking; call on Dispatchers.IO.
 *
 * Folders are looked up once and cached (they're walked on every chunk open
 * otherwise); files are always looked up fresh, since they're created,
 * renamed and deleted all the time.
 */
internal object SafStore {

    private val dirCache = ConcurrentHashMap<String, Uri>()

    private fun rootDoc(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun findChild(context: Context, tree: Uri, dir: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
        context.contentResolver.query(
            children,
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return null
    }

    /** The folder holding [p], created (with parents) if [create]; null if missing and not creating. */
    private fun folder(context: Context, p: SafPaths.Parsed, create: Boolean): Uri? {
        val tree = Uri.parse(p.treeUri)
        var current = rootDoc(tree)
        var key = p.treeUri + "#"
        for (segment in p.dirs) {
            key += "$segment/"
            val cached = dirCache[key]
            current = if (cached != null) {
                cached
            } else {
                val found = findChild(context, tree, current, segment)
                    ?: if (create) {
                        DocumentsContract.createDocument(context.contentResolver, current, Document.MIME_TYPE_DIR, segment)
                            ?: throw IOException("Could not create folder \"$segment\"")
                    } else {
                        return null
                    }
                dirCache[key] = found
                found
            }
        }
        return current
    }

    private fun parsed(path: String): SafPaths.Parsed =
        SafPaths.parse(path) ?: throw IOException("Not a folder-picker path: $path")

    /** Document URI of [path], or null if it doesn't exist (or access was revoked). */
    fun find(context: Context, path: String): Uri? = try {
        val p = parsed(path)
        folder(context, p, create = false)?.let { findChild(context, Uri.parse(p.treeUri), it, p.name) }
    } catch (e: SecurityException) {
        null
    } catch (e: FileNotFoundException) {
        dirCache.clear() // a cached folder was removed behind our back
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    /**
     * Document URIs of many [paths] at once, listing each folder a single time ([find] lists the folder once per
     * file, which for a few hundred files in one folder takes many seconds). Missing or unreadable ones are left out.
     */
    fun findAll(context: Context, paths: Collection<String>): Map<String, Uri> {
        val out = HashMap<String, Uri>()
        for ((folderKey, files) in SafPaths.groupByFolder(paths)) {
            try {
                val tree = Uri.parse(folderKey.treeUri)
                val dir = folder(context, folderKey, create = false) ?: continue
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
                val byName = HashMap<String, String>()
                context.contentResolver.query(
                    children,
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        byName.putIfAbsent(name, c.getString(0))
                    }
                }
                for ((path, parsed) in files) {
                    byName[parsed.name]?.let { out[path] = DocumentsContract.buildDocumentUriUsingTree(tree, it) }
                }
            } catch (e: SecurityException) {
                continue
            } catch (e: FileNotFoundException) {
                dirCache.clear() // a cached folder was removed behind our back
            } catch (e: IllegalArgumentException) {
                continue
            }
        }
        return out
    }

    /** Names and document URIs of the files in the folder holding [path] (one listing). Empty if unreadable. */
    fun listSiblings(context: Context, path: String): Map<String, Uri> = try {
        val p = parsed(path)
        val tree = Uri.parse(p.treeUri)
        val dir = folder(context, p, create = false)
        val out = LinkedHashMap<String, Uri>()
        if (dir != null) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
            context.contentResolver.query(
                children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    out.putIfAbsent(name, DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)))
                }
            }
        }
        out
    } catch (e: SecurityException) {
        emptyMap()
    } catch (e: FileNotFoundException) {
        dirCache.clear()
        emptyMap()
    } catch (e: IllegalArgumentException) {
        emptyMap()
    }

    fun exists(context: Context, path: String): Boolean = find(context, path) != null

    /** Finds or creates [path] (and its folders). */
    fun ensureFile(context: Context, path: String): Uri {
        find(context, path)?.let { return it }
        val p = parsed(path)
        // octet-stream so the provider never appends an extension to "x.mkv.part".
        fun attempt(): Uri? = DocumentsContract.createDocument(
            context.contentResolver, folder(context, p, create = true)!!, "application/octet-stream", p.name
        )
        val created = try {
            attempt()
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            // A cached folder was deleted behind our back (providers report that
            // as FileNotFound or IllegalArgument): forget the cache, walk again.
            dirCache.clear()
            try {
                attempt()
            } catch (e2: IllegalArgumentException) {
                throw IOException(e2.message, e2)
            }
        }
        return created ?: throw IOException("Could not create \"${p.name}\" in the chosen folder")
    }

    fun delete(context: Context, path: String) {
        val uri = find(context, path) ?: return
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    /** Deletes the folder at [dirs] below [treeUri] if it has nothing in it; true if it was removed. */
    fun deleteFolderIfEmpty(context: Context, treeUri: String, dirs: List<String>): Boolean = runCatching {
        val tree = Uri.parse(treeUri)
        val parent = folder(context, SafPaths.Parsed(treeUri, dirs.dropLast(1), ""), create = false)
            ?: return@runCatching false
        val dir = findChild(context, tree, parent, dirs.last()) ?: return@runCatching false
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
        val empty = context.contentResolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { it.count == 0 } ?: false
        if (empty) DocumentsContract.deleteDocument(context.contentResolver, dir)
        dirCache.clear() // the removed folder may be cached
        empty
    }.getOrDefault(false)

    /** Renames [path] in place to [newName]; returns the new document URI. */
    fun rename(context: Context, path: String, newName: String): Uri {
        val uri = find(context, path) ?: throw IOException("File vanished before rename: $path")
        return DocumentsContract.renameDocument(context.contentResolver, uri, newName)
            ?: throw IOException("Rename failed: ${SafPaths.parse(path)?.name} -> $newName")
    }

    /** True if the app still holds read+write access to the picked folder [treeUri]. */
    fun hasAccess(context: Context, treeUri: String): Boolean {
        val uri = Uri.parse(treeUri)
        return context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
    }
}
