@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.abhinavxt.debforge.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.ui.discover.Poster
import com.abhinavxt.debforge.ui.discover.firstFocus

/** Above the results for a picked movie or show: what it is, "Want to watch", and for shows the season. */
@Composable
internal fun TitleHeader(
    picked: TitleContext,
    wanted: Boolean,
    busy: Boolean,
    onToggleWanted: () -> Unit,
    season: Int?,
    onSeason: (Int?) -> Unit
) {
    val year = picked.resolved?.year ?: picked.title.year
    // D-pad: a newly picked title starts on its button.
    val first = firstFocus(true, picked.title.tmdbId)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Poster(picked.name, year, picked.title.posterPath, Modifier.width(72.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                picked.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }
            )
            year?.let { Text(it.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Never disabled while busy: a disabled button would drop the D-pad's focus.
                FilledTonalButton(onClick = { if (!busy) onToggleWanted() }, modifier = first) {
                    // Adding asks TMDB for the details first.
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                    else Icon(if (wanted) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (wanted) R.string.title_wanted else R.string.titles_want_row))
                }
                val seasons = picked.resolved?.seasons
                if (picked.title.kind == MediaKind.SHOW && seasons != null) {
                    Box(Modifier.align(Alignment.CenterVertically)) {
                        NumberPicker(
                            value = season,
                            range = 1..seasons,
                            anyLabel = stringResource(R.string.search_season_any),
                            label = { stringResource(R.string.search_season, it) },
                            onPick = onSeason
                        )
                    }
                }
            }
        }
    }
}
