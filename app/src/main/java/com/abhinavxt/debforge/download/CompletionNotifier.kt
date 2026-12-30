package com.abhinavxt.debforge.download

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.Subtitles
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Downloaded" notification with Open/Play and Share. Files that finish while it is
 * still showing join it as a count, so a playlist leaves one notification.
 */
@Singleton
class CompletionNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var count = 0
    private var names = emptyList<String>()
    private var postedAt = 0L

    @Synchronized
    fun notifyCompleted(entity: DownloadEntity) {
        val path = entity.finalFilePath ?: return
        if (!LocalFiles.exists(path)) return
        DownloadNotifications.ensureChannel(context)

        val showing = runCatching { nm.activeNotifications.firstOrNull { it.id == DONE_ID } }.getOrNull()?.notification?.extras
        if (showing != null) {
            // After a process restart only the notification still knows what it lists.
            if (count == 0) {
                count = showing.getInt(EXTRA_COUNT)
                names = showing.getStringArrayList(EXTRA_NAMES).orEmpty()
            }
        } else if (SystemClock.elapsedRealtime() - postedAt > POST_LAG_MS) {
            count = 0
            names = emptyList()
        }
        count++
        names = (listOf(entity.filename) + names).take(MAX_NAMES)

        val builder = NotificationCompat.Builder(context, DownloadNotifications.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_downloaded))
            .setAutoCancel(true)
            .addExtras(Bundle().apply {
                putInt(EXTRA_COUNT, count)
                putStringArrayList(EXTRA_NAMES, ArrayList(names))
            })
        if (count == 1) addFile(builder, entity, path) else addSummary(builder)
        runCatching { nm.notify(DONE_ID, builder.build()) }
        postedAt = SystemClock.elapsedRealtime()
    }

    private fun addFile(builder: NotificationCompat.Builder, entity: DownloadEntity, path: String) {
        builder.setContentText(entity.filename)
        val open = LocalFiles.openIntent(context, path)?.let { activity(REQUEST_OPEN, it) }
        val share = LocalFiles.shareIntent(context, path)?.let { activity(REQUEST_SHARE, it) }
        if (open == null || share == null) {
            builder.setContentIntent(DownloadNotifications.openAppIntent(context))
            return
        }
        val isVideo = LocalFiles.mimeType(LocalFiles.name(path)).startsWith("video/")
        builder.setContentIntent(open)
            .addAction(0, context.getString(if (isVideo) R.string.action_play else R.string.action_open), open)
            .addAction(0, context.getString(R.string.action_share), share)
    }

    private fun addSummary(builder: NotificationCompat.Builder) {
        val files = context.resources.getQuantityString(R.plurals.n_files, count, count)
        val style = NotificationCompat.InboxStyle().setSummaryText(files)
        names.forEach(style::addLine)
        builder.setContentText(files)
            .setStyle(style)
            .setContentIntent(DownloadNotifications.openAppIntent(context))
    }

    private fun activity(requestCode: Int, intent: Intent): PendingIntent = PendingIntent.getActivity(
        context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private companion object {
        const val DONE_ID = 20_000
        const val REQUEST_OPEN = 20_000
        const val REQUEST_SHARE = 20_001
        const val EXTRA_COUNT = "com.abhinavxt.debforge.extra.DONE_COUNT"
        const val EXTRA_NAMES = "com.abhinavxt.debforge.extra.DONE_NAMES"
        const val MAX_NAMES = 5
        /** A notification just posted may not be listed as showing yet. */
        const val POST_LAG_MS = 2_000L
    }
}

/**
 * Content-URI helpers for finished files: FileProvider for plain paths (see
 * file_paths.xml), the document URI for files in a picked folder ([SafPaths]).
 * Some calls touch storage; call them off the main thread where possible.
 */
object LocalFiles {

    fun exists(path: String): Boolean = DownloadFiles.exists(path)

    /** File name of [path], either kind. */
    fun name(path: String): String = SafPaths.parse(path)?.name ?: File(path).name

    /** Folder to show under a finished file: "/storage/…/Movies" or "SD card (…)/Movies/Shows". */
    fun folderLabel(context: Context, path: String): String {
        val saf = SafPaths.parse(path) ?: return File(path).parent.orEmpty()
        return (listOf(StorageAccess.label(context, saf.treeUri)) + saf.dirs).joinToString("/")
    }

    fun uriFor(context: Context, path: String): Uri? =
        if (SafPaths.isSaf(path)) SafStore.find(context, path)
        else runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", File(path)) }.getOrNull()

    /** [uriFor] for many paths, looking each picked folder up once; paths with no uri are left out. Blocking. */
    fun urisFor(context: Context, paths: Collection<String>): Map<String, Uri> {
        val (saf, plain) = paths.distinct().partition { SafPaths.isSaf(it) }
        val out = HashMap<String, Uri>(SafStore.findAll(context, saf))
        for (p in plain) uriFor(context, p)?.let { out[p] = it }
        return out
    }

    /** Subtitle files (.srt/.ass/.ssa/.vtt) in the folder holding [path]: name to content URI. Blocking. */
    fun subtitleSiblings(context: Context, path: String): Map<String, Uri> {
        fun isSub(name: String) = name.substringAfterLast('.', "").lowercase() in Subtitles.MIME_TYPES
        if (SafPaths.isSaf(path)) return SafStore.listSiblings(context, path).filterKeys(::isSub)
        val files = File(path).parentFile?.listFiles() ?: return emptyMap()
        val out = LinkedHashMap<String, Uri>()
        for (f in files) {
            if (!f.isFile || !isSub(f.name)) continue
            uriFor(context, f.path)?.let { out[f.name] = it }
        }
        return out
    }

    /** Every file name in the folder holding [path]. Blocking. */
    fun folderFileNames(context: Context, path: String): Set<String> =
        if (SafPaths.isSaf(path)) SafStore.listSiblings(context, path).keys
        else File(path).parentFile?.list()?.toSet().orEmpty()

    fun mimeType(fileName: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase()) ?: "*/*"

    /** Opens in the matching app (video player for videos). Chooser so users can pick. */
    fun openIntent(context: Context, path: String): Intent? {
        val uri = uriFor(context, path) ?: return null
        val name = name(path)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType(name))
            .putExtra("title", name.substringBeforeLast('.'))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(view, context.getString(R.string.chooser_open_with))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun shareIntent(context: Context, path: String): Intent? {
        val uri = uriFor(context, path) ?: return null
        val send = Intent(Intent.ACTION_SEND)
            .setType(mimeType(name(path)))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, context.getString(R.string.chooser_share))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
