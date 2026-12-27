package com.abhinavxt.debforge.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.profile.Profile

/** A profile stores an index into these. All dark enough for a white letter. */
val PROFILE_COLOURS = listOf(
    Color(0xFF3F6FD8), Color(0xFFC0392B), Color(0xFF2E7D4F), Color(0xFF8E44AD),
    Color(0xFFB35C00), Color(0xFF00838F), Color(0xFFAD1457), Color(0xFF546E7A)
)

fun profileColour(index: Int): Color = PROFILE_COLOURS[Math.floorMod(index, PROFILE_COLOURS.size)]

/** The first letter of [name] as shown on its circle; a whole character, emoji and accents included. */
fun initial(name: String): String {
    val text = name.trim()
    if (text.isEmpty()) return ""
    val characters = java.text.BreakIterator.getCharacterInstance()
    characters.setText(text)
    return text.substring(0, characters.next()).uppercase()
}

/** Only the default profile can be without a name. */
@Composable
fun profileName(profile: Profile): String = profile.name.ifBlank { stringResource(R.string.profile_default_name) }

@Composable
fun ProfileCircle(name: String, color: Int, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(profileColour(color), CircleShape), contentAlignment = Alignment.Center) {
        // Sized to the circle, not to the font scale, so it stays inside.
        val text = with(LocalDensity.current) { (size * 0.45f).toSp() }
        Text(initial(name), color = Color.White, fontSize = text, fontWeight = FontWeight.Bold)
    }
}
