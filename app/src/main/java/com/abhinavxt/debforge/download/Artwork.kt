package com.abhinavxt.debforge.download

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Where a download's thumbnail lives; the path is derived from the id, so no column is needed. */
fun artworkFile(context: Context, id: String): File {
    val sha1 = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(context.filesDir, "artwork/$sha1.jpg")
}

/**
 * [file] (a cover under filesDir/artwork) as a content:// uri Android Auto can read; it cannot open file:// uris.
 * Falls back to the file uri if the provider refuses. Cars may read it only through the grant made here.
 */
fun artworkContentUri(context: Context, file: File, version: Long = file.lastModified()): Uri {
    // The ?v= query makes the uri change with the cover; FileProvider resolves the file from the path alone.
    val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", file) }.getOrNull()
        ?.buildUpon()?.appendQueryParameter("v", version.toString())?.build() ?: return file.toUri().buildUpon().appendQueryParameter("v", version.toString()).build()
    // Granted once per uri and process; a missing Android Auto makes the grant throw, which is fine.
    if (granted.add(uri.toString())) runCatching { context.grantUriPermission(ANDROID_AUTO_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    return uri
}

private val granted: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"

/**
 * Disk checks for artwork, done off the main thread. The UI reads [cachedFile] / [cachedKey] synchronously
 * (memory only) for its first frame and fills them with [existing] / [key] from a background dispatcher.
 */
object ArtworkProbe {
    /** Bumped when a cover is replaced, so lists that read it re-check the file. */
    var version by mutableIntStateOf(0)
        private set

    fun changed() { version++ }

    /** An existing artwork file and its image-cache key (set explicitly so Coil never stats the file on Main). */
    class Art(val file: File, val key: String)

    private val files = java.util.concurrent.ConcurrentHashMap<String, Art>()
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun cachedFile(id: String): Art? = files[id]

    /** The artwork file for [id] if it exists; touches the disk, so it runs on IO. */
    suspend fun existing(context: Context, id: String): Art? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        artworkFile(context, id).takeIf { it.exists() }?.let { Art(it, "art:${it.path}:${it.lastModified()}") }?.also { files[id] = it }
    }

    fun cachedKey(file: File): String? = keys[file.path]

    /** Image-cache key for [file] (changes when the file does), or null if it is missing; runs on IO. */
    suspend fun key(file: File): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        file.takeIf { it.exists() }?.let { "art:${it.path}:${it.lastModified()}" }?.also { keys[file.path] = it }
    }
}

/** Scales [bitmap] down to [LocalMetadataLogic.ART_SIZE], saves it as the artwork of [id] (tmp file, then rename) and recycles it. Blocking. */
fun saveArtwork(context: Context, id: String, bitmap: Bitmap) {
    val file = artworkFile(context, id).also { it.parentFile?.mkdirs() }
    val tmp = File(file.path + ".tmp")
    try {
        val max = LocalMetadataLogic.ART_SIZE
        val scale = minOf(1f, max.toFloat() / maxOf(bitmap.width, bitmap.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
        try {
            tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        } finally {
            if (out !== bitmap) out.recycle()
        }
        if (!tmp.renameTo(file)) tmp.delete()
    } finally {
        bitmap.recycle()
        tmp.delete()
    }
}

/** Replaces the artwork of [id] with the picture at [uri]; false when it can't be read as an image. Runs on IO. */
suspend fun setArtwork(context: Context, id: String, uri: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= LocalMetadataLogic.ART_SIZE) sample *= 2
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching false
        saveArtwork(context, id, bitmap)
        ArtworkProbe.changed()
        true
    }.getOrDefault(false)
}

/** Pure rules of a tag edit (unit-tested). null = keep the stored value. */
object TagEditLogic {
    class Tags(val title: String?, val artist: String?, val album: String?, val albumArtist: String?)

    /**
     * Trims the fields. A blank title is rejected (null result): blank means "unread" and would trigger a re-read.
     * A cleared album is stored as "" (NULL would trigger a backfill); a cleared artist as "" too.
     */
    fun normalize(title: String?, artist: String?, album: String?, albumArtist: String?): Tags? {
        if (title != null && title.isBlank()) return null
        return Tags(title?.trim(), artist?.trim(), album?.trim(), albumArtist?.trim())
    }
}
