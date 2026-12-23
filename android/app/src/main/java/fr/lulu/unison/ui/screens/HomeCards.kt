package fr.lulu.unison.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.Pick
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.offline.OfflineArt
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.YtParser

private val PosterWidth = 236.dp
private val PosterHeight = 300.dp

/** Grande affiche d'un mix : ses pochettes, son nom, et la lecture au toucher. */
@Composable
fun MixPoster(title: String, subtitle: String, covers: List<String>, busy: Boolean = false, onPlay: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.size(PosterWidth, PosterHeight).clip(Radius.Panel).background(Ink.Panel)
            .semantics { role = Role.Button; contentDescription = tr(R.string.play_title, title) }
            .pressable(enabled = !busy) { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onPlay() },
    ) {
        PosterArt(covers)
        // Le nom reste lisible sur une pochette claire.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.66f), 1f to Color.Black.copy(alpha = 0.88f))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp)) {
            Text(title, style = Type.Heading, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = Type.Caption, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.66f)), contentAlignment = Alignment.Center) {
            if (busy) Spinner(size = 18.dp, color = Color.White) else Glyph(R.drawable.ic_play_fill, tint = Color.White, size = 18.dp)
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

/** Une découverte : l'artiste, et de qui il est proche. La pochette est celle du titre qui se lance. */
@Composable
fun DiscoveryCard(pick: Pick, onClick: () -> Unit, onLong: () -> Unit) {
    val reason = Recommend.reason(pick.because)
    Column(
        Modifier.width(136.dp).pressable(onLongClick = onLong, onClick = onClick)
            .clearAndSetSemantics { role = Role.Button; contentDescription = tr(R.string.play_title_with_reason, pick.track.title, pick.track.artist, reason) },
    ) {
        Cover(pick.track.cover, 136.dp)
        Spacer(Modifier.height(8.dp))
        Text(pick.track.artist, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(reason, style = Type.Caption, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
