package com.abhinavxt.debforge.ui.player

import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.abhinavxt.debforge.ui.components.channelLink
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import com.abhinavxt.debforge.player.chapterIndexAt
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay30
import androidx.compose.material.icons.rounded.Replay5
import com.abhinavxt.debforge.player.DEFAULT_SKIP_SECONDS
import com.abhinavxt.debforge.player.skipMs
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.player.AudioRepeat
import com.abhinavxt.debforge.player.AUDIO_SPEEDS
import com.abhinavxt.debforge.player.AudioState
import com.abhinavxt.debforge.player.AudioTrack
import com.abhinavxt.debforge.player.SLEEP_END_OF_TRACK
import com.abhinavxt.debforge.player.SLEEP_MINUTES
import com.abhinavxt.debforge.player.sleepMinutesLeft
import com.abhinavxt.debforge.player.speedLabel
import com.abhinavxt.debforge.player.formatClock
import com.abhinavxt.debforge.player.upNextOrder
import com.abhinavxt.debforge.ui.theme.DebforgeTheme

/** "Watch video": a D-pad focusable icon button that shows a spinner while the video is looked up. */
@Composable
internal fun WatchVideoButton(busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    IconButton(onClick, modifier.size(48.dp).focusRing(source, CircleShape), enabled = !busy, interactionSource = source) {
        if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Icon(Icons.Rounded.Videocam, stringResource(R.string.audio_watch_video))
    }
}

/** Full-screen "now playing": artwork, title, seek bar, transport, shuffle/repeat and the queue. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NowPlaying(
    state: AudioState,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onShuffle: (Boolean) -> Unit,
    onRepeat: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSleep: (Int) -> Unit,
    onSkipTo: (Int) -> Unit,
    onClose: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    /** Queue row menu: move the entry at (from) to (to), or remove the entry with this id. */
    onMove: (Int, Int) -> Unit = { _, _ -> },
    onDequeue: (Int) -> Unit = {},
    /** Asks for the current track's chapters while the player is showing (a downloaded YouTube track has none until looked up). */
    onChapters: () -> Unit = {},
    /** Undo of a removal: puts the track back at its queue index. */
    onRestore: (AudioTrack, Int) -> Unit = { _, _ -> },
    share: ArtworkShare? = null,
    /** Takes focus when the player opens (D-pad). */
    playFocus: FocusRequester? = null,
    /** Opens the artist's channel page: (name, url). Only offered for a track that has a channel url. */
    onChannel: (String, String) -> Unit = { _, _ -> },
    /** Pads the content for the system bars while the sheet itself stays full-bleed (so it slides over the screen below). */
    padSystemBars: Boolean = false,
    /** Tints the background from the track's artwork. */
    artColor: Boolean = true,
    /** Length of the skip back / forward buttons. */
    skipSeconds: Int = DEFAULT_SKIP_SECONDS,
    /** Turns autoplay of related YouTube videos on or off; mirrors the setting. */
    onAutoplay: (Boolean) -> Unit = {},
    /** Continues this item as video; the button shows only when the track can be watched. */
    onWatch: (() -> Unit)? = null,
    watchBusy: Boolean = false,
    /** Queues the playing stream as a download; the button shows only for a streamed track (YouTube or podcast). */
    onDownload: (() -> Unit)? = null,
    /** "Save queue as playlist" in the ⋮ menu: creates a playlist with this name from the queue. */
    onSaveQueue: ((String) -> Unit)? = null,
    /** Looks up lyrics (title, artist, duration); no lyrics button when null. */
    lyrics: (suspend (String, String?, Long) -> com.abhinavxt.debforge.data.lyrics.LyricsResult)? = null,
    /** False while the sheet is fading out; true again when it is reopened in that window. */
    open: Boolean = true
) {
    val track = state.track ?: return
    var lyricsOn by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val showLyrics = lyricsOn && lyrics != null
    val onLyrics = if (lyrics != null) ({ lyricsOn = !lyricsOn }) else null
    var bookmarksOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (bookmarksOpen) {
        // Live position, so "Add" takes the moment it is tapped; the key shares YouTube audio and video bookmarks.
        com.abhinavxt.debforge.ui.bookmarks.BookmarksSheet(
            com.abhinavxt.debforge.data.bookmarks.bookmarkKey(track.resumeId), state.positionMs, state.durationMs,
            onSeek, { bookmarksOpen = false }
        )
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(track.id, open) { if (open) onChapters() }
    val surface = MaterialTheme.colorScheme.surface
    val art = rememberArtColor(track, artColor)
    val top by animateColorAsState(
        art?.let { Color(artBackground(it.toArgb(), surface.toArgb(), MaterialTheme.colorScheme.onSurface.toArgb())) } ?: surface,
        tween(400), label = "artTint"
    )
    // Trap D-pad focus inside the player: focusProperties on a wrapper does not reach focusables nested in
    // another focusable behind it, so the player itself refuses to let focus leave.
    val dismiss = rememberSwipeDown(onClose, open, slideOut = share == null)
    Surface(modifier.fillMaxSize().swipeDownToDismiss(dismiss).focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, surface))).then(if (padSystemBars) Modifier.windowInsetsPadding(WindowInsets.systemBars) else Modifier)) {
            val wide = maxWidth > maxHeight && maxWidth >= 600.dp
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
                val s = remember { MutableInteractionSource() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClose, Modifier.size(48.dp).focusRing(s, CircleShape), interactionSource = s) {
                        Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.audio_close))
                    }
                    Row {
                        if (track.resumeId.isNotBlank()) {
                            val bk = remember { MutableInteractionSource() }
                            IconButton({ bookmarksOpen = true }, Modifier.size(48.dp).focusRing(bk, CircleShape), interactionSource = bk) {
                                Icon(Icons.Rounded.Bookmarks, stringResource(R.string.bookmarks))
                            }
                        }
                        if (onWatch != null && track.canWatch) WatchVideoButton(watchBusy, onWatch)
                        if (onDownload != null && (track.youtube != null || track.isRemoteStream)) {
                            val dl = remember { MutableInteractionSource() }
                            IconButton(onDownload, Modifier.size(48.dp).focusRing(dl, CircleShape), interactionSource = dl) {
                                Icon(Icons.Rounded.Download, stringResource(R.string.action_download))
                            }
                        }
                        run {
                            var menu by remember { mutableStateOf(false) }
                            var naming by remember { mutableStateOf(false) }
                            var eqOpen by remember { mutableStateOf(false) }
                            var chaptersOpen by remember { mutableStateOf(false) }
                            val canSave = onSaveQueue != null && state.queue.any { it.youtube != null || !it.isRemoteStream }
                            val mx = remember { MutableInteractionSource() }
                            val context = LocalContext.current
                            // Whether there is a link at all does not depend on the position; the link is made on the tap.
                            val canShare = com.abhinavxt.debforge.domain.ShareLinks.audio(
                                track.videoId, track.uri.toString().takeIf { track.isRemoteStream }, 0
                            ) != null
                            Box {
                                IconButton({ menu = true }, Modifier.size(48.dp).focusRing(mx, CircleShape), interactionSource = mx) {
                                    Icon(Icons.Rounded.MoreVert, stringResource(R.string.player_more))
                                }
                                DropdownMenu(menu, { menu = false }) {
                                    if (canSave) DropdownMenuItem({ Text(stringResource(R.string.queue_save_playlist)) }, { menu = false; naming = true })
                                    if (canShare) DropdownMenuItem({ Text(stringResource(R.string.action_share)) }, {
                                        menu = false
                                        com.abhinavxt.debforge.domain.ShareLinks.audio(
                                            track.videoId, track.uri.toString().takeIf { track.isRemoteStream }, state.positionMs
                                        )?.let { com.abhinavxt.debforge.ui.shareText(context, it) }
                                    })
                                    if (state.chapters.size >= 2) DropdownMenuItem({ Text(stringResource(R.string.player_chapters)) }, { menu = false; chaptersOpen = true })
                                    DropdownMenuItem({ Text(stringResource(R.string.eq_title)) }, { menu = false; eqOpen = true })
                                }
                            }
                            if (chaptersOpen && state.chapters.size >= 2) ChaptersDialog(state.chapters, state.positionMs, onSeek) { chaptersOpen = false }
                            if (eqOpen) EqualizerDialog({ eqOpen = false })
                            if (naming && onSaveQueue != null) com.abhinavxt.debforge.ui.media.PlaylistNameDialog(
                                stringResource(R.string.queue_save_playlist), "", onSaveQueue, { naming = false }
                            )
                        }
                        val sx = remember { MutableInteractionSource() }
                        IconButton(onStop, Modifier.size(48.dp).focusRing(sx, CircleShape), interactionSource = sx) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.audio_stop_close))
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            if (showLyrics) LyricsPanel(track, state.positionMs, state.durationMs, lyrics!!, onSeek, Modifier.fillMaxSize())
                            else Artwork(state, share, onNext, onPrevious, Modifier.fillMaxWidth(0.7f).widthIn(max = 360.dp))
                        }
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                            Controls(state, onToggle, onNext, onPrevious, onSeek, onSkip, onShuffle, onRepeat, onSpeed, onSleep, playFocus = playFocus, onChannel = onChannel, skipSeconds = skipSeconds, lyricsOn = showLyrics, onLyrics = onLyrics)
                            Queue(state, onSkipTo, onAutoplay, onMove, onDequeue, onRestore, snackbar, Modifier.weight(1f, fill = false).heightIn(max = 220.dp))
                        }
                    }
                } else {
                    Queue(
                        state, onSkipTo, onAutoplay, onMove, onDequeue, onRestore, snackbar, Modifier.weight(1f),
                        header = {
                            // With nothing up next the player fills the screen, centred, instead of leaving the lower half blank.
                            val alone = upNextOrder(state.order, state.index, state.repeat).none { it in state.queue.indices }
                            Column(
                                if (alone) Modifier.heightIn(min = (this@BoxWithConstraints.maxHeight - 48.dp).coerceAtLeast(0.dp)) else Modifier,
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // Capped by the screen height so tall tablets keep the controls and Up next on screen.
                                val artMod = Modifier.widthIn(max = this@BoxWithConstraints.maxHeight * 0.4f / 0.85f).fillMaxWidth(0.85f)
                                if (showLyrics) LyricsPanel(track, state.positionMs, state.durationMs, lyrics!!, onSeek, artMod.aspectRatio(1f))
                                else Artwork(state, share, onNext, onPrevious, artMod)
                                Controls(state, onToggle, onNext, onPrevious, onSeek, onSkip, onShuffle, onRepeat, onSpeed, onSleep, Modifier.padding(top = 24.dp), playFocus, onChannel, skipSeconds, showLyrics, onLyrics)
                            }
                        }
                    )
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}

/** The chapters of the playing track; a tap seeks to one and closes the list. */
@Composable
private fun ChaptersDialog(chapters: List<com.abhinavxt.debforge.domain.MkvChapters.Chapter>, positionMs: Long, onSeek: (Long) -> Unit, onDismiss: () -> Unit) {
    val current = remember { chapterIndexAt(chapters, positionMs) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_chapters)) },
        text = {
            LazyColumn(state = listState) {
                itemsIndexed(chapters) { i, c ->
                    val name = c.title ?: stringResource(R.string.player_chapter_n, i + 1)
                    val cs = MaterialTheme.colorScheme
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                            .clickable { onSeek(c.startMs); onDismiss() }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(formatClock(c.startMs), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = cs.onSurfaceVariant)
                        Text(
                            name, Modifier.padding(start = 12.dp).weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (i == current) cs.primary else cs.onSurface,
                            fontWeight = if (i == current) FontWeight.Bold else null,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Artwork(state: AudioState, share: ArtworkShare?, onNext: () -> Unit, onPrevious: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val shape = ArtShape
    // The shadow waits for the flight to land so it never frames an empty slot.
    val enter = share?.visibility?.transition
    val settled = share == null || (enter!!.currentState == EnterExitState.Visible && enter.targetState == EnterExitState.Visible &&
        !share.transition.isTransitionActive)
    val elevation by animateDpAsState(
        if (settled) 16.dp else 0.dp,
        animationSpec = if (settled) tween(200) else snap(),
        label = "artShadow"
    )
    val visible = share?.visibility?.transition?.targetState != EnterExitState.PostExit
    val context = LocalContext.current
    val swipeState = remember { ArtworkSwipeState() }
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val stateNow by rememberUpdatedState(state)
    // While a committed swipe slides, the centre and the arriving neighbour are frozen as they were at release; once it has
    // landed the arrived track stays in the centre until the player reports it (it changes tracks asynchronously).
    var frozen by remember { mutableStateOf<Triple<AudioTrack?, AudioTrack?, Int>?>(null) }
    var pinned by remember { mutableStateOf<AudioTrack?>(null) }
    var pinnedSet by remember { mutableStateOf(false) }
    // The track a swipe just landed on (set in the same frame), so its arrival is not mistaken for a button press and faded in.
    val arrived = remember { arrayOfNulls<String>(1) }
    val current = state.track
    LaunchedEffect(pinnedSet, pinned?.id, current?.id) {
        if (!pinnedSet) return@LaunchedEffect
        if (pinned == null || pinned?.id == current?.id) { pinnedSet = false; pinned = null; return@LaunchedEffect }
        // The player never moved there (an error, a refused seek): fall back to what it plays.
        kotlinx.coroutines.delay(1500)
        pinnedSet = false; pinned = null
    }
    val centre = when {
        frozen != null -> frozen!!.first
        pinnedSet -> pinned ?: current
        else -> current
    }
    // Next sits on the right in LTR (swiping left brings it in), previous on the left; mirrored in RTL.
    val nextSide = if (rtl) -1 else 1
    // The neighbours only change with the queue position, so they are not recomputed on every position tick.
    val memo = remember { NeighbourMemo() }
    val neighbours = memo.get(listOf(state.index, state.order, state.repeat, state.queue, state.track?.id, state.positionMs > PREVIOUS_RESTARTS_AFTER_MS)) {
        artworkNeighbour(state, 1) to artworkNeighbour(state, -1)
    }
    // Set when a swipe landed on a track not known ahead (previous under shuffle): the placeholder stays in the centre until the player reports the new track.
    var holdId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(holdId, current?.id) {
        if (holdId == null) return@LaunchedEffect
        if (holdId != current?.id) { holdId = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(1500)
        holdId = null
    }
    val holding = holdId != null && holdId == current?.id && frozen == null
    fun neighbourAt(side: Int): AudioTrack? {
        val dir = if (side == nextSide) 1 else -1
        frozen?.let { (_, arriving, slideDir) -> return if (side == arrivingSide(slideDir, rtl)) arriving else null }
        return if (holding || (pinnedSet && centre?.id != current?.id)) null else if (dir > 0) neighbours.first else neighbours.second
    }
    val swipe = Modifier.artworkSwipe(
        swipeState,
        gap = gap,
        canSwipe = { canArtworkSwipe(stateNow, it) },
        animate = animatorDurationScale(context) > 0f,
        onSwipe = { dir ->
            frozen = Triple(stateNow.track, artworkNeighbour(stateNow, dir), dir)
            if (dir > 0) onNext() else onPrevious()
        },
        onLanded = {
            if (frozen?.second == null) holdId = stateNow.track?.id
            arrived[0] = frozen?.second?.id
            pinned = frozen?.second
            pinnedSet = true
            frozen = null
        }
    )
    // A track change that did not come from a swipe (buttons, the queue, the end of a track) fades the new artwork in.
    val fadeIn = remember { androidx.compose.animation.core.Animatable(1f) }
    var shownId by remember { mutableStateOf(centre?.id) }
    LaunchedEffect(centre?.id) {
        if (centre?.id == shownId) return@LaunchedEffect
        val fromSwipe = swipeState.sliding || frozen != null || (centre?.id != null && centre?.id == arrived[0])
        arrived[0] = null
        shownId = centre?.id
        if (fromSwipe || animatorDurationScale(context) == 0f) fadeIn.snapTo(1f) else { fadeIn.snapTo(0f); fadeIn.animateTo(1f, tween(250)) }
    }
    val artMod = Modifier.fillMaxSize().shadow(elevation, shape, ambientColor = cs.surfaceTint, spotColor = cs.surfaceTint)
    Box(modifier.aspectRatio(1f).then(swipe)) {
        // Three slots keyed by track: the arriving neighbour's composition (and its loaded image) becomes the centre as is.
        val used = HashSet<String>()
        fun keyFor(t: AudioTrack, slot: Int): String = if (used.add(t.id)) t.id else "${t.id}#$slot".also { used.add(it) }
        val slots = buildList {
            if (!holding) centre?.let { add(Triple(it, 0, keyFor(it, 0))) }
            for (side in intArrayOf(1, -1)) neighbourAt(side)?.let { add(Triple(it, side, keyFor(it, side))) }
        }
        for ((t, side, k) in slots) androidx.compose.runtime.key(k) {
            val layer = Modifier.graphicsLayer {
                translationX = swipeState.offset + side * swipeState.span
                // Neighbours stay composed (so their artwork is loaded before it is needed) but only show while the carousel moves.
                alpha = if (side == 0) fadeIn.value else if (swipeState.offset != 0f || swipeState.sliding) 1f else 0f
            }
            // One call site for every slot, so the arriving artwork keeps its composition (and its drawn image) as it becomes the centre.
            TrackArt(t, layer.then(artMod).sharedArtwork(share?.transition?.takeIf { side == 0 }, t.id, visible).clip(ArtShape))
        }
        if (holding) Box(Modifier.fillMaxSize().clip(ArtShape).background(cs.surfaceVariant))
        // A committed swipe whose track is not known ahead (previous under shuffle) still slides something in.
        frozen?.let { (_, arriving, slideDir) ->
            if (arriving == null) {
                val side = arrivingSide(slideDir, rtl)
                Box(
                    Modifier.fillMaxSize().graphicsLayer { translationX = swipeState.offset + side * swipeState.span }
                        .clip(ArtShape).background(cs.surfaceVariant)
                )
            }
        }
    }
}

/** The side (1 right, -1 left) a swipe in [dir] (1 next, -1 previous) brings its track in from: opposite to where the artwork leaves. */
internal fun arrivingSide(dir: Int, rtl: Boolean): Int = (if (dir > 0) 1 else -1) * (if (rtl) -1 else 1)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Controls(
    state: AudioState,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onShuffle: (Boolean) -> Unit,
    onRepeat: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSleep: (Int) -> Unit,
    modifier: Modifier = Modifier,
    playFocus: FocusRequester? = null,
    onChannel: (String, String) -> Unit = { _, _ -> },
    skipSeconds: Int = DEFAULT_SKIP_SECONDS,
    lyricsOn: Boolean = false,
    onLyrics: (() -> Unit)? = null
) {
    val track = state.track ?: return
    Column(modifier.fillMaxWidth()) {
        Crossfade(track, label = "title") { t ->
            Column(Modifier.fillMaxWidth()) {
                val context = LocalContext.current
                val scroll = remember(t) { titleMarqueeEnabled(animatorDurationScale(context)) }
                Text(
                    t.title,
                    style = MaterialTheme.typography.headlineSmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                    maxLines = 1,
                    overflow = if (scroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                    modifier = if (scroll) Modifier.basicMarquee(
                        iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 1500, spacing = MarqueeSpacing(48.dp)
                    ) else Modifier
                )
                val artistUrl = t.artistUrl?.takeIf { !t.artist.isNullOrBlank() }
                Text(
                    t.artist ?: stringResource(R.string.audio_unknown_artist),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (artistUrl != null && t.artist != null) Modifier.channelLink(stringResource(R.string.yt_open_channel, t.artist)) { onChannel(t.artist, artistUrl) } else Modifier
                )
            }
        }
        SeekBar(state.positionMs, state.durationMs, onSeek, state.chapters.takeIf { it.size >= 2 } ?: emptyList())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            val cs = MaterialTheme.colorScheme
            val s0 = remember { MutableInteractionSource() }
            IconButton({ onSkip(-skipMs(skipSeconds)) }, Modifier.size(48.dp).focusRing(s0, CircleShape), interactionSource = s0) {
                SkipIcon(skipSeconds, forward = false, stringResource(R.string.audio_back_n, skipSeconds))
            }
            val s1 = remember { MutableInteractionSource() }
            IconButton(onPrevious, Modifier.size(52.dp).focusRing(s1, CircleShape), interactionSource = s1) {
                Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.audio_previous), Modifier.size(32.dp))
            }
            val s2 = remember { MutableInteractionSource() }
            FilledIconButton(
                onToggle, Modifier.size(72.dp).then(if (playFocus != null) Modifier.focusRequester(playFocus) else Modifier).focusRing(s2, CircleShape), interactionSource = s2,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = cs.primary, contentColor = cs.onPrimary)
            ) { PlayPauseIcon(state.isPlaying, Modifier.size(36.dp)) }
            val s3 = remember { MutableInteractionSource() }
            IconButton(onNext, Modifier.size(52.dp).focusRing(s3, CircleShape), enabled = state.hasNext, interactionSource = s3) {
                Icon(Icons.Rounded.SkipNext, stringResource(R.string.audio_next), Modifier.size(32.dp))
            }
            val s4 = remember { MutableInteractionSource() }
            IconButton({ onSkip(skipMs(skipSeconds)) }, Modifier.size(48.dp).focusRing(s4, CircleShape), interactionSource = s4) {
                SkipIcon(skipSeconds, forward = true, stringResource(R.string.audio_forward_n, skipSeconds))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ToggleButton(
                Icons.Rounded.Shuffle, state.shuffle,
                stringResource(if (state.shuffle) R.string.audio_shuffle_on else R.string.audio_shuffle_off)
            ) { onShuffle(!state.shuffle) }
            if (onLyrics != null) ToggleButton(Icons.Rounded.Lyrics, lyricsOn, stringResource(if (lyricsOn) R.string.lyrics_hide else R.string.lyrics_show), onLyrics)
            SpeedButton(state.speed, onSpeed)
            SleepButton(state, onSleep)
            ToggleButton(
                if (state.repeat == AudioRepeat.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                state.repeat != AudioRepeat.OFF,
                stringResource(
                    when (state.repeat) {
                        AudioRepeat.OFF -> R.string.audio_repeat_off
                        AudioRepeat.ALL -> R.string.audio_repeat_all
                        AudioRepeat.ONE -> R.string.audio_repeat_one
                    }
                ),
                onRepeat
            )
        }
    }
}

@Composable
private fun SpeedButton(speed: Float, onSpeed: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val s = remember { MutableInteractionSource() }
    val desc = stringResource(R.string.audio_speed_cd, speedLabel(speed))
    Box {
        TextButton(
            { open = true }, Modifier.heightIn(min = 48.dp).focusRing(s, CircleShape).semantics { contentDescription = desc },
            interactionSource = s
        ) { Text(speedLabel(speed), color = if (speed == 1f) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary) }
        DropdownMenu(open, { open = false }) {
            AUDIO_SPEEDS.forEach { v -> DropdownMenuItem({ Text(speedLabel(v)) }, { open = false; onSpeed(v) }) }
        }
    }
}

@Composable
private fun SleepButton(state: AudioState, onSleep: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val s = remember { MutableInteractionSource() }
    val left = state.sleepLeftMs?.let { sleepMinutesLeft(it) }
    val label = when {
        state.sleepAtEnd -> stringResource(R.string.audio_sleep_end)
        left != null -> pluralStringResource(R.plurals.player_minutes_n, left, left)
        else -> null
    }
    val desc = when {
        state.sleepAtEnd -> stringResource(R.string.audio_sleep_end_cd)
        left != null -> pluralStringResource(R.plurals.audio_sleep_left_cd, left, left)
        else -> stringResource(R.string.audio_sleep_off_cd)
    }
    val tint = if (label != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        TextButton(
            { open = true }, Modifier.heightIn(min = 48.dp).focusRing(s, CircleShape).semantics { contentDescription = desc },
            interactionSource = s
        ) {
            Icon(Icons.Rounded.Bedtime, null, tint = tint)
            if (label != null) Text(label, Modifier.padding(start = 8.dp), color = tint)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.player_sleep_off)) }, { open = false; onSleep(0) })
            SLEEP_MINUTES.forEach { m ->
                DropdownMenuItem({ Text(pluralStringResource(R.plurals.player_minutes_n, m, m)) }, { open = false; onSleep(m) })
            }
            DropdownMenuItem({ Text(stringResource(R.string.audio_sleep_end)) }, { open = false; onSleep(SLEEP_END_OF_TRACK) })
        }
    }
}

@Composable
private fun ToggleButton(icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, label: String, onClick: () -> Unit) {
    val s = remember { MutableInteractionSource() }
    IconButton(onClick, Modifier.size(48.dp).focusRing(s, CircleShape), interactionSource = s) {
        Icon(
            icon, label,
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, chapters: List<com.abhinavxt.debforge.domain.MkvChapters.Chapter> = emptyList()) {
    // While dragging, show the thumb's value; seek once on release.
    var dragging by remember { mutableStateOf<Float?>(null) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    val duration = durationMs.coerceAtLeast(1)
    val shown = dragging ?: positionMs.coerceIn(0, duration).toFloat()
    val tnum = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val s = remember { MutableInteractionSource() }
    val dragged by s.collectIsDraggedAsState()
    val desc = stringResource(R.string.audio_position_state, spoken(shown.toLong()), spoken(duration))
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Slider(
            value = shown,
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { onSeek(it.toLong()) }; dragging = null },
            valueRange = 0f..duration.toFloat(),
            interactionSource = s,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                // Vertical drags on the bar are taken here so they never minimise the player.
                .draggable(rememberDraggableState { }, Orientation.Vertical)
                .focusRing(s, RoundedCornerShape(24.dp))
                // D-pad: LEFT/RIGHT step the position while the bar is focused.
                .onPreviewKeyEvent { e ->
                    val step = when (e.key) { Key.DirectionLeft -> -SEEK_STEP_MS; Key.DirectionRight -> SEEK_STEP_MS; else -> return@onPreviewKeyEvent false }
                    when (e.type) {
                        // Held keys repeat before positionMs catches up, so step from the last target, not the stale position.
                        KeyEventType.KeyDown -> { val t = nextSeekTarget(pendingSeek, positionMs, step, duration); pendingSeek = t; onSeek(t) }
                        KeyEventType.KeyUp -> pendingSeek = null
                        else -> Unit
                    }
                    true
                }
                .onFocusChanged { if (!it.hasFocus) pendingSeek = null }
                .semantics { stateDescription = desc },
            thumb = {
                // The slot keeps one size so the track does not shift when the thumb grows on drag.
                val thumb by animateDpAsState(if (dragged) 16.dp else 12.dp, label = "thumb")
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    SliderDefaults.Thumb(s, thumbSize = DpSize(thumb, thumb))
                }
            },
            track = { state ->
                val cs = MaterialTheme.colorScheme
                val range = state.valueRange
                val fraction = ((state.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(cs.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(cs.primary))
                    // Chapters: a thin gap in the bar where each one starts.
                    if (chapters.isNotEmpty() && durationMs > 0) Box(Modifier.matchParentSize().drawBehind {
                        var last = -Float.MAX_VALUE
                        chapters.forEach { c ->
                            if (c.startMs <= 0 || c.startMs >= durationMs) return@forEach
                            val x = size.width * (c.startMs.toFloat() / durationMs)
                            if (x - last < 4.dp.toPx()) return@forEach // too close to the last gap to tell apart
                            last = x
                            // The screen's own colour as a gap, so it reads on light and dark.
                            drawLine(cs.surface, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 2.dp.toPx())
                        }
                    })
                }
            }
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatClock(shown.toLong()), style = tnum, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (chapters.isNotEmpty()) {
                val i = chapterIndexAt(chapters, shown.toLong())
                if (i >= 0) Text(
                    chapters[i].title ?: stringResource(R.string.player_chapter_n, i + 1),
                    Modifier.weight(1f).padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                ) else Spacer(Modifier.weight(1f))
            }
            Text("-" + formatClock(duration - shown.toLong()), style = tnum, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val SEEK_STEP_MS = 10_000L

/** Replay/Forward icon for [seconds]: Material has 5, 10 and 30; 15 is the plain arrow with the number over it. */
@Composable
private fun SkipIcon(seconds: Int, forward: Boolean, description: String) {
    val icon = when (seconds) {
        5 -> if (forward) Icons.Rounded.Forward5 else Icons.Rounded.Replay5
        30 -> if (forward) Icons.Rounded.Forward30 else Icons.Rounded.Replay30
        10 -> if (forward) Icons.Rounded.Forward10 else Icons.Rounded.Replay10
        else -> null
    }
    if (icon != null) {
        Icon(icon, description, Modifier.size(28.dp))
        return
    }
    Box(Modifier.size(28.dp).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Replay, null, Modifier.fillMaxSize().then(if (forward) Modifier.graphicsLayer { scaleX = -1f } else Modifier))
        Text(seconds.toString(), fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Next position for a D-pad step: continues from [pending] while a key is held, else from [positionMs]. */
internal fun nextSeekTarget(pending: Long?, positionMs: Long, step: Long, durationMs: Long): Long =
    ((pending ?: positionMs) + step).coerceIn(0, durationMs)

/** The title scrolls only when the system animations are on; with them off it stays one line with an ellipsis. */
internal fun titleMarqueeEnabled(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f

internal fun animatorDurationScale(context: android.content.Context): Float =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

@Composable
private fun spoken(ms: Long): String {
    val s = (ms / 1000).toInt()
    val seconds = pluralStringResource(R.plurals.audio_time_seconds, s % 60, s % 60)
    return if (s >= 60) stringResource(R.string.audio_time_minutes_seconds, pluralStringResource(R.plurals.audio_time_minutes, s / 60, s / 60), seconds)
    else seconds
}

/** Stable lazy-list keys for queue rows: the track id, made unique when the same track is queued twice. */
internal fun queueRowKeys(ids: List<String>): List<String> {
    val seen = HashSet<String>()
    return ids.mapIndexed { n, id -> if (seen.add(id)) id else "$id#$n" }
}

/**
 * The row to swap the dragged row at [from] with, given the row [hit] its centre is over: one step toward it, so a fast
 * drag moves through its neighbours; [from] when over itself or off the list.
 */
internal fun dragSwapTarget(from: Int, hit: Int?): Int = when {
    hit == null || hit == from -> from
    hit > from -> from + 1
    else -> from - 1
}

/** "Up next" list; [header] scrolls with it so a phone in portrait fits everything. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Queue(
    state: AudioState, onSkipTo: (Int) -> Unit, onAutoplay: (Boolean) -> Unit, onMove: (Int, Int) -> Unit, onDequeue: (Int) -> Unit,
    onRestore: (AudioTrack, Int) -> Unit, snackbar: SnackbarHostState, modifier: Modifier, header: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val undoLabel = stringResource(R.string.bookmarks_undo)
    val upNext = upNextOrder(state.order, state.index, state.repeat).filter { it in state.queue.indices }
    val keys = queueRowKeys(upNext.map { state.queue[it].id })
    val upNextNow by rememberUpdatedState(upNext)
    val keysNow by rememberUpdatedState(keys)
    val onMoveNow by rememberUpdatedState(onMove)
    // Drag: the row's top when it was picked up, and how far the finger has moved since.
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragStartTop by remember { mutableFloatStateOf(0f) }
    var dragTotal by remember { mutableFloatStateOf(0f) }
    var swappedAt by remember { mutableStateOf<List<String>?>(null) } // the keys when the last swap was asked for: wait until the queue shows it

    fun remove(t: AudioTrack, queueIndex: Int) {
        onDequeue(queueIndex)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(context.getString(R.string.queue_removed, t.title), undoLabel, duration = androidx.compose.material3.SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) onRestore(t, queueIndex)
        }
    }

    fun swapIfOver() {
        val k = dragKey ?: return
        val keysList = keysNow
        if (swappedAt == keysList) return
        val from = keysList.indexOf(k).takeIf { it >= 0 } ?: return
        val shown = listState.layoutInfo.visibleItemsInfo
        val own = shown.firstOrNull { it.key == k } ?: return
        val centre = dragStartTop + dragTotal + own.size / 2f
        val hit = keysList.indices.firstOrNull { p ->
            val info = shown.firstOrNull { it.key == keysList[p] }
            info != null && centre >= info.offset && centre < info.offset + info.size
        }
        val to = dragSwapTarget(from, hit)
        if (to == from) return
        val up = upNextNow
        // Only neighbouring queue entries swap, like the menu: a wrapped (repeat all) row has no neighbour.
        if (up[to] != up[from] + (to - from)) return
        swappedAt = keysList
        onMoveNow(up[from], up[to])
    }

    LazyColumn(modifier.fillMaxWidth(), state = listState) {
        if (header != null) item { header() }
        val streamed = state.queue.any { it.videoId != null }
        if (upNext.isNotEmpty() || streamed) item {
            Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.audio_up_next),
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (streamed) {
                    val si = remember { MutableInteractionSource() }
                    // The whole chip is the switch, so a D-pad can reach it and a screen reader announces its state.
                    Row(
                        Modifier.heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                            .focusRing(si, MaterialTheme.shapes.small)
                            .toggleable(state.autoplayOn, si, androidx.compose.material3.ripple(), role = Role.Switch, onValueChange = onAutoplay)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.audio_autoplay), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        androidx.compose.material3.Switch(state.autoplayOn, null, Modifier.scale(0.7f))
                    }
                }
            }
        }
        itemsIndexed(upNext, key = { pos, _ -> keys[pos] }) { pos, i ->
            val key = keys[pos]
            val t = state.queue[i]
            val s = remember { MutableInteractionSource() }
            // Moves swap with the neighbouring queue entry; shuffle has no order to edit, and a wrapped (repeat all) row has no neighbour.
            val up = upNext.getOrNull(pos - 1)?.takeIf { !state.shuffle && it == i - 1 }
            val down = upNext.getOrNull(pos + 1)?.takeIf { !state.shuffle && it == i + 1 }
            val dragging = dragKey == key
            // The state outlives recompositions that renumber the row, so read its queue index when the swipe lands.
            val iNow by rememberUpdatedState(i)
            val tNow by rememberUpdatedState(t)
            val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { target ->
                if (target == SwipeToDismissBoxValue.Settled) false else { remove(tNow, iNow); true }
            })
            SwipeToDismissBox(
                state = dismiss,
                // Not under shuffle: an undo could not put the row back at its place in the shuffled order (the menu still removes).
                enableDismissFromStartToEnd = dragKey == null && !state.shuffle,
                enableDismissFromEndToStart = dragKey == null && !state.shuffle,
                modifier = Modifier.fillMaxWidth()
                    .then(if (dragging) Modifier.zIndex(1f) else Modifier.animateItem())
                    .graphicsLayer {
                        translationY = if (dragging) dragStartTop + dragTotal - (listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset?.toFloat() ?: dragStartTop) else 0f
                    },
                backgroundContent = {
                    if (dismiss.dismissDirection != SwipeToDismissBoxValue.Settled) {
                        Box(
                            Modifier.fillMaxSize().background(cs.errorContainer).padding(horizontal = 20.dp),
                            contentAlignment = if (dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
                        ) { Icon(Icons.Rounded.Close, null, tint = cs.onErrorContainer) }
                    }
                }
            ) {
            Row(
                Modifier.fillMaxWidth().background(if (dragging) cs.surfaceContainerHigh else Color.Transparent)
                    .then(if (!state.shuffle) Modifier.pointerInput(key) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                dragStartTop = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset?.toFloat() ?: 0f
                                dragTotal = 0f; swappedAt = null; dragKey = key
                            },
                            onDragEnd = { dragKey = null },
                            onDragCancel = { dragKey = null },
                            onDrag = { change, amount -> change.consume(); dragTotal += amount.y; swapIfOver() }
                        )
                    } else Modifier),
                verticalAlignment = Alignment.CenterVertically
            ) {
            Column(
                Modifier.weight(1f).heightIn(min = 56.dp)
                    .clip(MaterialTheme.shapes.small)
                    .focusRing(s, MaterialTheme.shapes.small)
                    .clickable(interactionSource = s, indication = androidx.compose.material3.ripple()) { onSkipTo(i) }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(t.title, style = MaterialTheme.typography.bodyLarge.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val artist = t.artist ?: stringResource(R.string.audio_unknown_artist)
                Text(
                    if (t.id in state.autoplayIds) stringResource(R.string.audio_autoplay_item, artist) else artist,
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.queue_more, t.title)) }
                DropdownMenu(menu, { menu = false }) {
                    if (up != null) DropdownMenuItem({ Text(stringResource(R.string.queue_move_up)) }, { menu = false; onMove(i, up) })
                    if (down != null) DropdownMenuItem({ Text(stringResource(R.string.queue_move_down)) }, { menu = false; onMove(i, down) })
                    DropdownMenuItem({ Text(stringResource(R.string.queue_remove)) }, { menu = false; remove(t, i) })
                }
            }
            }
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 780)
@Composable
private fun NowPlayingPreview() = DebforgeTheme {
    NowPlaying(previewState, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
}

@Preview(showBackground = true, widthDp = 900, heightDp = 480)
@Composable
private fun NowPlayingWidePreview() = DebforgeTheme {
    NowPlaying(previewState.copy(shuffle = true, repeat = AudioRepeat.ONE), {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
}
