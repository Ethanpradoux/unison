package fr.lulu.unison.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.i18n.trackCountLabel
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.SectionHeader
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type

val SmartPlaylist.icon: Int
    @DrawableRes get() = when (this) {
        SmartPlaylist.Month -> R.drawable.ic_fire_fill
        SmartPlaylist.Forgotten -> R.drawable.ic_history_line
        SmartPlaylist.Discoveries -> R.drawable.ic_sparkles_fill
        SmartPlaylist.Classics -> R.drawable.ic_star_fill
        SmartPlaylist.Night -> R.drawable.ic_moon_fill
        SmartPlaylist.Unplayed -> R.drawable.ic_headphone_fill
    }

/** Les mêmes couleurs que les tuiles du widget (drawable/widget_tile_*). */
val SmartPlaylist.colors: List<Color>
    get() = when (this) {
        SmartPlaylist.Month -> listOf(Color(0xFFFF7A45), Color(0xFFA81E4C))
        SmartPlaylist.Forgotten -> listOf(Color(0xFFE0609F), Color(0xFF5A1F6E))
        SmartPlaylist.Discoveries -> listOf(Color(0xFF22B8A6), Color(0xFF0E4F6B))
        SmartPlaylist.Classics -> listOf(Color(0xFFD99A2B), Color(0xFF7A3512))
        SmartPlaylist.Night -> listOf(Color(0xFF4B5FD6), Color(0xFF171B4A))
        SmartPlaylist.Unplayed -> listOf(Color(0xFF6E7C96), Color(0xFF262D3D))
    }

/** Les playlists intelligentes, en rangée dans la bibliothèque. */
@Composable
fun SmartPlaylistRow(lists: Map<SmartPlaylist, List<Track>>) {
    val nav = LocalNav.current
    SectionHeader(stringResource(R.string.smart_playlists))
    if (lists.isEmpty()) {
        Text(
            stringResource(R.string.smart_playlists_empty), style = Type.Body, color = Ink.Tertiary,
            modifier = Modifier.padding(horizontal = Space.Gutter),
        )
        return
    }
    LazyRow(contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(lists.entries.toList(), key = { it.key.id }) { (kind, tracks) -> SmartCard(kind, tracks.size) { nav.smart(kind) } }
    }
}

@Composable
private fun SmartCard(kind: SmartPlaylist, count: Int, onClick: () -> Unit) {
    Box(
        Modifier.width(148.dp).height(132.dp).pressable(onClick = onClick).clip(Radius.Panel).background(Brush.linearGradient(kind.colors)),
    ) {
        // Le même pictogramme en grand, à peine visible, donne du relief au dégradé.
        Glyph(kind.icon, Modifier.align(Alignment.TopEnd).padding(top = 6.dp), tint = Color.White.copy(alpha = 0.13f), size = 92.dp)
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Glyph(kind.icon, tint = Color.White, size = 24.dp)
            Column {
                Text(stringResource(kind.title), style = Type.Title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(trackCountLabel(count), style = Type.Caption, color = Color.White.copy(alpha = 0.78f), maxLines = 1)
            }
        }
    }
}

@Composable
fun SmartPlaylistScreen(kind: SmartPlaylist, vm: AppViewModel) {
    val nav = LocalNav.current
    val lists by vm.smartPlaylists.collectAsStateWithLifecycle()
    val tracks = lists?.get(kind).orEmpty()
    val title = stringResource(kind.title)
    var blindSetup by remember { mutableStateOf(false) }
    LocalList(
        title, { GeneratedCover(kind.icon, kind.colors, 180.dp) }, tracks, vm,
        emptyTitle = if (lists == null) "" else stringResource(R.string.nothing_yet),
        emptyDetail = if (lists == null) "" else stringResource(R.string.smart_playlists_empty),
        downloadable = true,
        from = PlayContext.smart(kind, tracks.firstOrNull()?.cover),
        onMore = { _, t -> nav.trackMenu(t) },
        onBlindTest = if (vm.isHost) ({ blindSetup = true }) else null,
        extra = {
            Text(
                stringResource(kind.detail), style = Type.Body, color = Ink.Secondary, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp),
            )
            GlassButton(
                stringResource(R.string.save_as_playlist), { vm.createPlaylist(title, tracks) },
                Modifier.padding(bottom = 12.dp), icon = R.drawable.ic_add_line, enabled = tracks.isNotEmpty(),
            )
        },
    )
    if (blindSetup) BlindSetupSheet(tracks, vm, onDismiss = { blindSetup = false })
}
