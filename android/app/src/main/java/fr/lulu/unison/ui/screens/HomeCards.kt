package fr.lulu.unison.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import fr.lulu.unison.R
import fr.lulu.unison.library.Pick
import fr.lulu.unison.offline.OfflineArt
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.YtParser

private val PosterWidth = 212.dp
private val PosterHeight = 262.dp

/** Grande affiche d'un mix : ses pochettes, son nom, et la lecture au toucher. */
@Composable
fun MixPoster(title: String, subtitle: String, covers: List<String>, busy: Boolean = false, onPlay: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.size(PosterWidth, PosterHeight).clip(Radius.Panel).background(Ink.Panel)
            .semantics { role = Role.Button; contentDescription = "Lire $title" }
            .pressable(enabled = !busy) { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onPlay() },
    ) {
        PosterArt(covers)
        // Le nom reste lisible sur une pochette claire.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.66f), 1f to Color.Black.copy(alpha = 0.88f))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.Heading, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = Type.Caption, color = Color.White.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                if (busy) Spinner(size = 20.dp, color = Color.Black) else Glyph(R.drawable.ic_play_fill, tint = Color.Black, size = 20.dp)
            }
        }
    }
}

/** Quatre pochettes en damier, ou une seule en grand. */
@Composable
private fun PosterArt(covers: List<String>) {
    @Composable
    fun Art(url: String, modifier: Modifier, px: Int) = AsyncImage(
        model = OfflineArt[url] ?: YtParser.resize(url, px), contentDescription = null, contentScale = ContentScale.Crop,
        // Agrandie de ce qu'il faut pour pousser les bandes noires hors du cadre.
        modifier = if (YtParser.hasBlackBars(url)) modifier.clipToBounds().scale(4f / 3) else modifier,
    )
    when {
        covers.isEmpty() -> Box(Modifier.fillMaxSize().background(Brush.linearGradient(FavoritesColors)))
        covers.size < 4 -> Art(covers.first(), Modifier.fillMaxSize(), 720)
        else -> Column(Modifier.fillMaxSize()) {
            covers.take(4).chunked(2).forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth()) { row.forEach { Art(it, Modifier.weight(1f).fillMaxSize(), 360) } }
            }
        }
    }
}

/** Un titre à découvrir, et pourquoi on le propose. */
@Composable
fun DiscoveryCard(pick: Pick, onClick: () -> Unit, onLong: () -> Unit) {
    Column(Modifier.width(148.dp).pressable(onLongClick = onLong, onClick = onClick)) {
        Cover(pick.track.cover, 148.dp)
        Spacer(Modifier.height(8.dp))
        Text(pick.track.title, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(pick.track.artist, style = Type.Caption, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Proche de ${pick.because}", style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Artiste à choisir au premier lancement : une coche quand on le suit. */
@Composable
fun ArtistChoice(artist: ArtistItem, chosen: Boolean, onToggle: () -> Unit, size: Dp = 96.dp) {
    Column(
        Modifier.width(size).semantics { role = Role.Checkbox; selected = chosen }.pressable(onClick = onToggle),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Cover(artist.thumbnail, size, shape = CircleShape)
            if (chosen) Box(
                Modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).border(2.dp, Ink.Accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Glyph(R.drawable.ic_check_line, tint = Color.White, size = 32.dp) }
        }
        Spacer(Modifier.height(8.dp))
        Text(artist.title, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
