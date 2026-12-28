package com.abhinavxt.debforge.data.playback

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import com.abhinavxt.debforge.data.backup.AudioListsBackup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.audioListsStore by preferencesDataStore(name = "debforge_audio_lists")

data class Playlist(val id: String, val name: String, val trackIds: List<String>, val kind: ListKind = ListKind.AUDIO)

data class AudioListsState(
    val favourites: Set<String> = emptySet(),
    val playlists: List<Playlist> = emptyList(),
    /** YouTube item metadata by video id; only ids some playlist references are kept. */
    val ytMeta: Map<String, YouTubeMeta> = emptyMap()
) {
    /** Playlists as typed entries; malformed tokens are dropped. */
    fun typedPlaylists(): List<TypedPlaylist> =
        playlists.map { p -> TypedPlaylist(p.id, p.name, p.trackIds.mapNotNull { PlaylistEntry.parse(it) }, p.kind) }
}

const val MAX_YOUTUBE_ITEMS = 2000

/** Favourites stay download-only: YouTube tokens are ignored. */
internal fun AudioListsState.toggleFavourite(id: String) =
    if (PlaylistEntry.isYouTubeToken(id)) this
    else copy(favourites = if (id in favourites) favourites - id else favourites + id)

private fun AudioListsState.youTubeCount() = playlists.sumOf { p -> p.trackIds.count { PlaylistEntry.isYouTubeToken(it) } }

/** Drops metadata for video ids no playlist references. */
internal fun AudioListsState.pruneMeta(): AudioListsState {
    if (ytMeta.isEmpty()) return this
    val used = playlists.flatMapTo(HashSet()) { p -> p.trackIds.mapNotNull { PlaylistEntry.parseYouTube(it)?.videoId } }
    return if (used.containsAll(ytMeta.keys)) this else copy(ytMeta = ytMeta.filterKeys { it in used })
}

internal fun AudioListsState.addYouTube(
    listId: String, videoId: String, requested: YouTubeMode, meta: YouTubeMeta
): Pair<AudioListsState, YouTubeAddResult> {
    if (!PlaylistEntry.isValidVideoId(videoId)) return this to YouTubeAddResult.INVALID_ID
    val list = playlists.firstOrNull { it.id == listId } ?: return this to YouTubeAddResult.NO_SUCH_LIST
    val mode = if (list.kind == ListKind.VIDEO) YouTubeMode.VIDEO else requested
    val token = PlaylistEntry.format(PlaylistEntry.YouTube(videoId, mode))
    if (token in list.trackIds) return this to YouTubeAddResult.ALREADY_IN_LIST
    // The video is already here in the other mode: switch it in place (same position) rather than hold two entries.
    val other = PlaylistEntry.format(PlaylistEntry.YouTube(videoId, if (mode == YouTubeMode.AUDIO) YouTubeMode.VIDEO else YouTubeMode.AUDIO))
    if (other in list.trackIds) {
        val switched = mapList(listId) { l -> l.copy(trackIds = l.trackIds.map { if (it == other) token else it }) }
        return switched.copy(ytMeta = switched.ytMeta + (videoId to meta)) to YouTubeAddResult.MODE_CHANGED
    }
    if (youTubeCount() >= MAX_YOUTUBE_ITEMS) return this to YouTubeAddResult.LIMIT_REACHED
    val next = mapList(listId) { it.copy(trackIds = it.trackIds + token) }
    return next.copy(ytMeta = next.ytMeta + (videoId to meta)) to YouTubeAddResult.ADDED
}

/** [name] is the stored name (may carry " (2)"); [saved] counts entries actually added, [limited] is set when the YouTube cap stopped some. */
data class QueueSaveResult(val name: String, val saved: Int, val limited: Boolean)

/** A new playlist [listId] holding [items] in order; duplicates are added once. A blank [name] changes nothing (null result). */
internal fun AudioListsState.createWith(
    listId: String, name: String, items: List<Pair<PlaylistEntry, YouTubeMeta>>, kind: ListKind = ListKind.AUDIO
): Pair<AudioListsState, QueueSaveResult>? {
    var s = create(listId, name, kind)
    val stored = s.playlists.firstOrNull { it.id == listId }?.name ?: return null
    var saved = 0
    var limited = false
    for ((e, meta) in items) when (e) {
        is PlaylistEntry.Download -> {
            if (e.id !in s.playlists.first { it.id == listId }.trackIds) { s = s.add(listId, listOf(e.id)); saved++ }
        }
        is PlaylistEntry.YouTube -> {
            val (next, r) = s.addYouTube(listId, e.videoId, e.mode, meta)
            s = next
            if (r == YouTubeAddResult.ADDED) saved++
            if (r == YouTubeAddResult.LIMIT_REACHED) limited = true
        }
    }
    return s to QueueSaveResult(stored, saved, limited)
}

/** Blank names are ignored (state unchanged). */
internal fun AudioListsState.create(listId: String, name: String, kind: ListKind = ListKind.AUDIO): AudioListsState {
    val n = name.trim()
    return if (n.isEmpty()) this else copy(playlists = playlists + Playlist(listId, uniqueName(n, null, kind), emptyList(), kind))
}

internal fun AudioListsState.rename(listId: String, name: String): AudioListsState {
    val n = name.trim()
    return if (n.isEmpty()) this else mapList(listId) { it.copy(name = uniqueName(n, listId, it.kind)) }
}

/** [name] as is, or with " (2)", " (3)"... when another playlist of [kind] (not [ownId]) has it, ignoring case and outer spaces. */
private fun AudioListsState.uniqueName(name: String, ownId: String?, kind: ListKind): String {
    val taken = playlists.filter { it.id != ownId && it.kind == kind }.map { it.name.trim().lowercase() }.toSet()
    if (name.lowercase() !in taken) return name
    var k = 2
    while ("$name ($k)".lowercase() in taken) k++
    return "$name ($k)"
}

/** Drops deleted tracks from the favourites and every playlist. */
internal fun AudioListsState.pruneTracks(ids: Set<String>) = copy(
    favourites = favourites - ids,
    playlists = playlists.map { it.copy(trackIds = it.trackIds.filter { t -> t !in ids }) }
).pruneMeta()

internal fun AudioListsState.delete(listId: String) = copy(playlists = playlists.filter { it.id != listId }).pruneMeta()

internal fun AudioListsState.add(listId: String, ids: Collection<String>) =
    mapList(listId) { it.copy(trackIds = PlaylistEntry.tokensFor(it.kind, it.trackIds + ids)) }

/** Moves the track at [from] to position [to] (indices into [Playlist.trackIds]); an index out of range changes nothing. */
internal fun AudioListsState.move(listId: String, from: Int, to: Int) = mapList(listId) { l ->
    if (from == to || from !in l.trackIds.indices || to !in l.trackIds.indices) l
    else l.copy(trackIds = l.trackIds.toMutableList().apply { add(to, removeAt(from)) })
}

/** [move] with the indices [pick] finds in the list's current [Playlist.trackIds]; null, or no such list, changes nothing. */
internal fun AudioListsState.move(listId: String, pick: (List<String>) -> Pair<Int, Int>?): AudioListsState {
    val (from, to) = playlists.firstOrNull { it.id == listId }?.let { pick(it.trackIds) } ?: return this
    return move(listId, from, to)
}

internal fun AudioListsState.remove(listId: String, id: String) =
    mapList(listId) { it.copy(trackIds = it.trackIds - id) }.pruneMeta()

internal fun AudioListsState.removeEntry(listId: String, entry: PlaylistEntry) = remove(listId, PlaylistEntry.format(entry))

private fun AudioListsState.mapList(listId: String, f: (Playlist) -> Playlist) =
    copy(playlists = playlists.map { if (it.id == listId) f(it) else it })

internal fun encodeFavourites(s: AudioListsState): String = JSONArray(s.favourites.toList()).toString()

internal fun encodePlaylists(s: AudioListsState): String = JSONArray().also { a ->
    s.playlists.forEach { p ->
        val o = JSONObject().put("i", p.id).put("n", p.name).put("t", JSONArray(p.trackIds))
        // Only video lists carry "k", so audio lists stay byte for byte what older versions wrote.
        if (p.kind == ListKind.VIDEO) o.put("k", "v")
        a.put(o)
    }
}.toString()

internal fun encodeYouTubeMeta(s: AudioListsState): String =
    JSONObject().also { o -> s.ytMeta.forEach { (k, v) -> o.put(k, v.toJson()) } }.toString()

private fun decodeYouTubeMeta(json: String?): Map<String, YouTubeMeta> = runCatching {
    val o = JSONObject(json)
    o.keys().asSequence().mapNotNull { k ->
        runCatching {
            val m = o.getJSONObject(k)
            val t = m.getString("t").takeIf { it.isNotBlank() } ?: return@runCatching null
            k to YouTubeMeta(t, m.optString("c").takeIf { m.has("c") && it.isNotEmpty() },
                m.optInt("d", 0).takeIf { it > 0 })
        }.getOrNull()
    }.toMap()
}.getOrDefault(emptyMap())

/** Corrupt or missing JSON gives an empty state, never throws; one bad playlist or id is skipped, the rest kept. */
internal fun decodeAudioLists(fav: String?, lists: String?, ym: String? = null): AudioListsState = AudioListsState(
    favourites = runCatching {
        JSONArray(fav).let { a -> (0 until a.length()).mapNotNull { runCatching { a.get(it) as? String }.getOrNull() }.toSet() }
    }.getOrDefault(emptySet()),
    playlists = runCatching {
        JSONArray(lists).let { a ->
            (0 until a.length()).mapNotNull { i ->
                runCatching {
                    val o = a.getJSONObject(i)
                    val t = o.getJSONArray("t")
                    Playlist(o.getString("i"), o.getString("n"), (0 until t.length()).mapNotNull { runCatching { t.getString(it) }.getOrNull() },
                        if (o.optString("k") == "v") ListKind.VIDEO else ListKind.AUDIO)
                }.getOrNull()
            }
        }
    }.getOrDefault(emptyList()),
    ytMeta = decodeYouTubeMeta(ym)
)

/** Favourites (audio) and audio or video playlists, by download id or YouTube token. Ids whose file is gone are filtered at read time. */
@Singleton
class AudioLists @Inject constructor(@ApplicationContext private val context: Context) {

    private val favKey = stringPreferencesKey("fav")
    private val listsKey = stringPreferencesKey("lists")
    private val ymKey = stringPreferencesKey("ym")

    private fun androidx.datastore.preferences.core.Preferences.decode() = decodeAudioLists(this[favKey], this[listsKey], this[ymKey])
    private fun androidx.datastore.preferences.core.MutablePreferences.write(s: AudioListsState) {
        this[favKey] = encodeFavourites(s)
        this[listsKey] = encodePlaylists(s)
        this[ymKey] = encodeYouTubeMeta(s)
    }

    val state: Flow<AudioListsState> = context.audioListsStore.data.map { it.decode() }

    suspend fun snapshot(): AudioListsState {
        return context.audioListsStore.data.first().decode()
    }

    /** Backup restore: union with [incoming], nothing removed. Returns what was added. */
    suspend fun mergeFromBackup(incoming: AudioListsState, byName: Boolean = false): AudioListsBackup.Merged {
        var result = AudioListsBackup.Merged(AudioListsState(), 0, 0)
        context.audioListsStore.edit { prefs ->
            result = AudioListsBackup.merge(prefs.decode(), incoming, byName)
            prefs.write(result.state)
        }
        return result
    }

    /** Files were deleted: forget their ids everywhere. */
    suspend fun prune(ids: Set<String>) = update { it.pruneTracks(ids) }

    suspend fun toggleFavourite(id: String) = update { it.toggleFavourite(id) }

    /** Returns the new playlist id, or "" when the name is blank. */
    suspend fun create(name: String, kind: ListKind = ListKind.AUDIO): String {
        if (name.isBlank()) return ""
        val id = UUID.randomUUID().toString()
        update { it.create(id, name, kind) }
        return id
    }

    /** Creates a playlist from [items] in one write; null when the name is blank or the write failed. */
    suspend fun createWith(
        name: String, items: List<Pair<PlaylistEntry, YouTubeMeta>>, kind: ListKind = ListKind.AUDIO
    ): QueueSaveResult? {
        var result: QueueSaveResult? = null
        runCatching {
            context.audioListsStore.edit { prefs ->
                prefs.decode().createWith(UUID.randomUUID().toString(), name, items, kind)?.let { (next, r) -> prefs.write(next); result = r }
            }
        }.onFailure { result = null }
        return result
    }

    suspend fun rename(listId: String, name: String) = update { it.rename(listId, name) }
    suspend fun delete(listId: String) = update { it.delete(listId) }
    suspend fun add(listId: String, ids: Collection<String>) = update { it.add(listId, ids) }
    suspend fun remove(listId: String, id: String) = update { it.remove(listId, id) }
    suspend fun move(listId: String, from: Int, to: Int) = update { it.move(listId, from, to) }

    /** [pick] sees the tokens inside the write itself, so a removal or prune cannot shift them in between. */
    suspend fun move(listId: String, pick: (List<String>) -> Pair<Int, Int>?) = update { it.move(listId, pick) }

    /** Adds a YouTube item with its metadata; a duplicate token is not added twice, and at [MAX_YOUTUBE_ITEMS] adds are refused. */
    suspend fun addYouTube(listId: String, videoId: String, mode: YouTubeMode, meta: YouTubeMeta): YouTubeAddResult {
        var result = YouTubeAddResult.NO_SUCH_LIST
        runCatching {
            context.audioListsStore.edit { prefs ->
                val (next, r) = prefs.decode().addYouTube(listId, videoId, mode, meta)
                result = r
                if (r == YouTubeAddResult.ADDED || r == YouTubeAddResult.MODE_CHANGED) prefs.write(next)
            }
        }
        return result
    }

    suspend fun removeEntry(listId: String, entry: PlaylistEntry) = update { it.removeEntry(listId, entry) }

    /** Playlists as typed entries, with the YouTube metadata by video id. */
    suspend fun typedSnapshot(): Pair<List<TypedPlaylist>, Map<String, YouTubeMeta>> =
        snapshot().let { it.typedPlaylists() to it.ytMeta }

    private suspend fun update(change: (AudioListsState) -> AudioListsState) {
        runCatching {
            context.audioListsStore.edit { prefs ->
                prefs.write(change(prefs.decode()))
            }
        }
    }
}
