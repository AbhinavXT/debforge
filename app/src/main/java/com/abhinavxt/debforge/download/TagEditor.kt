package com.abhinavxt.debforge.download

import android.content.Context
import android.net.Uri
import com.abhinavxt.debforge.data.local.DownloadDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Edits the tags of downloaded songs: the stored row (and its artwork file) is what every screen reads. */
@Singleton
class TagEditor @Inject constructor(private val dao: DownloadDao, @ApplicationContext private val context: Context) {
    /** Applies the edit to [ids]; null fields are kept. False when rejected (blank title). */
    suspend fun updateTags(ids: List<String>, title: String? = null, artist: String? = null, album: String? = null, albumArtist: String? = null): Boolean {
        val t = TagEditLogic.normalize(title, artist, album, albumArtist) ?: return false
        if (ids.isEmpty()) return true
        withContext(Dispatchers.IO) { ids.chunked(500).forEach { dao.updateTags(it, t.title, t.artist, t.album, t.albumArtist) } }
        return true
    }

    suspend fun setArtwork(id: String, uri: Uri): Boolean = setArtwork(context, id, uri)
}
