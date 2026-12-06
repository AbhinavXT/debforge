package com.abhinavxt.debforge.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.abhinavxt.debforge.domain.readUpTo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The folder a user shares between their devices (a SAF tree). Holds the choice,
 * writes this device's backup into it and reads the other devices' files.
 * The file written here never contains sign-ins: a scheduled job cannot ask for
 * a password, and the folder is usually synced through a third party.
 */
@Singleton
class SyncFolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backup: BackupManager
) {
    private val prefs = context.getSharedPreferences("backup_sync", Context.MODE_PRIVATE)

    val folder: Uri? get() = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
    val lastBackupAt: Long get() = prefs.getLong(KEY_LAST, 0L)
    val lastError: String? get() = prefs.getString(KEY_ERROR, null)

    /** This device's file name; the id is made once so two phones of one model don't collide. */
    val ownFileName: String
        get() {
            val id = prefs.getString(KEY_DEVICE, null) ?: run {
                val fresh = FolderSync.sanitizeDevice(Build.MODEL.orEmpty()) + "-" + UUID.randomUUID().toString().take(4)
                prefs.edit().putString(KEY_DEVICE, fresh).apply()
                fresh
            }
            return FolderSync.fileName(id)
        }

    /** Remembers [uri] (the caller has just been granted it) and keeps access across restarts. */
    fun setFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        folder?.takeIf { it != uri }?.let { release(it) }
        prefs.edit().putString(KEY_FOLDER, uri.toString()).remove(KEY_ERROR).apply()
    }

    fun clear() {
        folder?.let { release(it) }
        prefs.edit().remove(KEY_FOLDER).remove(KEY_ERROR).apply()
    }

    private fun release(uri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    private class Child(val id: String, val name: String)

    private fun children(tree: Uri): List<Child> {
        val parent = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = mutableListOf<Child>()
        context.contentResolver.query(
            parent,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out += Child(c.getString(0), name)
            }
        } ?: throw IOException("can't read the folder")
        return out
    }

    /** Writes (replaces) this device's file. Records the outcome for the settings screen. */
    suspend fun backUp() = withContext(Dispatchers.IO) {
        try {
            val tree = folder ?: throw IOException("no folder chosen")
            val json = backup.export(null)
            val name = ownFileName
            val existing = children(tree).firstOrNull { it.name == name }
            val doc = if (existing != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, existing.id)
            } else {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                DocumentsContract.createDocument(context.contentResolver, parent, "application/json", name)
                    ?: throw IOException("can't create the file")
            }
            context.contentResolver.openOutputStream(doc, "wt")?.use { it.write(json.toByteArray()) }
                ?: throw IOException("can't write there")
            prefs.edit().putLong(KEY_LAST, System.currentTimeMillis()).remove(KEY_ERROR).apply()
        } catch (e: Exception) {
            prefs.edit().putString(KEY_ERROR, e.message ?: e.javaClass.simpleName).apply()
            throw e
        }
    }

    /** Merges every other device's file in the folder. Unreadable files count as skipped. */
    suspend fun mergeOthers(): BackupManager.FolderMerge {
        val texts = withContext(Dispatchers.IO) {
            val tree = folder ?: throw IOException("no folder chosen")
            val all = children(tree)
            FolderSync.otherDeviceFiles(all.map { it.name }, ownFileName).mapNotNull { n -> all.firstOrNull { it.name == n } }
                .map { child ->
                    runCatching {
                        context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, child.id))?.use { input ->
                            val bytes = input.readUpTo(MAX_BYTES + 1)
                            if (bytes.size > MAX_BYTES) null else String(bytes)
                        }
                    }.getOrNull()
                }
        }
        return backup.mergeFromFolder(texts)
    }

    private companion object {
        const val KEY_FOLDER = "folder"
        const val KEY_DEVICE = "device"
        const val KEY_LAST = "last_backup"
        const val KEY_ERROR = "last_error"
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
