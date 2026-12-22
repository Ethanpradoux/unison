package fr.lulu.unison.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.lyrics.Lyrics
import fr.lulu.unison.playback.Gapless
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalDownloads
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.LyricsUi
import fr.lulu.unison.ui.components.DownloadBadge
import fr.lulu.unison.ui.components.ExplicitBadge
import fr.lulu.unison.ui.components.HeartButton
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.kawarp.KawarpBackground
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Motion
import fr.lulu.unison.ui.theme.Type

enum class PlayerPage { Art, Lyrics, Queue }

/** Lecteur plein écran : pochette, paroles ou file, avec les commandes toujours sous le pouce. */
@Composable
fun PlayerScreen(vm: AppViewModel, page: PlayerPage, onPage: (PlayerPage) -> Unit, onClose: () -> Unit, gesturing: Boolean = false) {
    val nav = LocalNav.current
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val item = snap.anchor.item
    val track = item?.track
    val sleepLabel = rememberSleepLabel(vm)
    var sleepOpen by remember { mutableStateOf(false) }
    if (sleepOpen) SleepTimerSheet(vm, onDismiss = { sleepOpen = false })
    val devices by vm.remoteDevices.collectAsStateWithLifecycle()
    val remoteTarget by vm.remoteTarget.collectAsStateWithLifecycle()
    val remoteName = devices.firstOrNull { it.id == remoteTarget }?.name
    var devicesOpen by remember { mutableStateOf(false) }
    if (devicesOpen) DeviceSheet(vm, onDismiss = { devicesOpen = false })

    // Le glisser vers le bas (qui abaisse le lecteur en suivant le doigt) est géré par PlayerSheet.
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Tant que le lecteur bouge (glisser, retour), le fond se fige : chaque image du geste reste fluide.
        KawarpBackground(
            track?.cover, Modifier.fillMaxSize(), dim = if (page == PlayerPage.Art) 0.22f else 0.42f,
            maxBrightness = if (page == PlayerPage.Art) 0.34f else 0.26f, animated = settings.animatedBackground && !gesturing,
        )
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(R.drawable.ic_down_line, "Réduire", onClose)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (page) { PlayerPage.Art -> if (snap.shared) "Écoute à ${snap.members.size}" else "En écoute"; PlayerPage.Lyrics -> "Paroles"; PlayerPage.Queue -> "File d'attente" },
                        style = Type.Label, color = Ink.Secondary,
                    )
                    // Minuteur armé : le temps restant, sous le titre de la page.
                    if (sleepLabel != null) Text("Arrêt dans $sleepLabel", style = Type.Caption, color = Ink.Accent, maxLines = 1)
                    // Lecture déportée : le nom de l'appareil, sous le titre de la page.
                    if (remoteName != null) Text("Sur $remoteName", style = Type.Caption, color = Ink.Accent, maxLines = 1)
                }
                // Le choix de l'appareil est en haut pour ne pas pousser « File » hors de la barre du bas.
                IconBtn(
                    if (remoteTarget != null) R.drawable.ic_headphone_fill else R.drawable.ic_headphone_line, "Appareils",
                    { devicesOpen = true }, tint = if (remoteTarget != null) Ink.Accent else Ink.Primary,
                )
                // Le minuteur ne sert qu'en écoute seul : à plusieurs, une pause concernerait tout le monde.
                if (!snap.shared) IconBtn(R.drawable.ic_time_line, "Minuteur de sommeil", { sleepOpen = true }, tint = if (sleepLabel != null) Ink.Accent else Ink.Primary)
                IconBtn(R.drawable.ic_more_line, "Plus d'options", { track?.let(nav.trackMenu) }, enabled = track != null)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    page, transitionSpec = { fadeIn(tween(Motion.Page, easing = Motion.Ease)) togetherWith fadeOut(tween(Motion.Fast)) }, label = "page",
                ) { p ->
                    when (p) {
                        PlayerPage.Art -> ArtPage(
                            cover = track?.cover,
                            playing = snap.anchor.playing,
                            nextCover = Gapless.afterSkip(snap)?.track?.cover,
                            hasNext = Gapless.canSkip(snap),
                            // « Précédent » recommence le titre après 5 s : la pochette voisine est alors la même.
                            previousCover = { if (vm.positionMs() > 5_000) track?.cover else snap.history.lastOrNull()?.track?.cover ?: track?.cover },
                            onNext = { vm.send(Cmd.Skip) },
                            onPrevious = { vm.send(Cmd.Previous) },
                        )
                        PlayerPage.Lyrics -> LyricsPage(vm)
                        PlayerPage.Queue -> QueuePage(vm, snap)
                    }
                }
            }

            if (track != null) {
                val favorites by vm.favoriteIds.collectAsStateWithLifecycle()
                Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        // Un titre trop long défile ; avec « Réduire les animations », il est coupé.
                        val reduce = LocalReduceMotion.current
                        Text(
                            track.title, style = Type.PlayerTitle, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = if (reduce) Modifier else Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 3_000, initialDelayMillis = 2_000),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DownloadBadge(LocalDownloads.current[track.id], size = 16.dp)
                            if (track.explicit) ExplicitBadge()
                            Text(track.artist, style = Type.PlayerArtist, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    // « + » : ajouter le titre en cours à une playlist, sans passer par le menu.
                    var picking by remember { mutableStateOf(false) }
                    if (picking) PlaylistPicker(listOf(track), vm, onDismiss = { picking = false })
                    IconBtn(R.drawable.ic_add_line, "Ajouter à une playlist", { picking = true }, background = Ink.FillHover)
                    Spacer(Modifier.width(10.dp))
                    // Une instance par titre : passer à un titre déjà en favori ne rejoue pas l'animation.
                    key(track.id) { HeartButton(track.id in favorites, onToggle = { vm.toggleFavorite(track) }) }
                }
            }
            // Paroles « en petit » : la ligne chantée, au-dessus de la barre, quand la pochette est affichée.
            val lyricsUi by vm.lyrics.collectAsStateWithLifecycle()
            val strip = (lyricsUi as? LyricsUi.Ready)?.takeIf { it.trackId == track?.id && it.lyrics.synced && it.lyrics.lines.isNotEmpty() }?.lyrics
            AnimatedVisibility(
                page == PlayerPage.Art && strip != null,
                enter = fadeIn(tween(Motion.Slow)) + expandVertically(tween(Motion.Slow, easing = Motion.Ease)),
                exit = fadeOut(tween(Motion.Fast)) + shrinkVertically(tween(Motion.Slow, easing = Motion.Ease)),
            ) {
                strip?.let { LyricStrip(it, vm, onOpen = { onPage(PlayerPage.Lyrics) }, modifier = Modifier.padding(horizontal = 28.dp).padding(top = 10.dp)) }
            }
            SeekBar(vm, Modifier.padding(horizontal = 28.dp).padding(top = 14.dp))
            Transport(vm, snap)
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                PageToggle(R.drawable.ic_lyrics_line, R.drawable.ic_lyrics_fill, "Paroles", page == PlayerPage.Lyrics) { onPage(if (page == PlayerPage.Lyrics) PlayerPage.Art else PlayerPage.Lyrics) }
                PageToggle(R.drawable.ic_group_line, R.drawable.ic_group_fill, if (snap.shared) "${snap.members.size}" else "Ensemble", snap.shared, onClick = nav.together)
                PageToggle(R.drawable.ic_queue_line, R.drawable.ic_queue_line, "File", page == PlayerPage.Queue) { onPage(if (page == PlayerPage.Queue) PlayerPage.Art else PlayerPage.Queue) }
            }
        }
    }
}

// --- Paroles ---

@Composable
private fun LyricsPage(vm: AppViewModel) {
    val ui by vm.lyrics.collectAsStateWithLifecycle()
    when (val l = ui) {
        LyricsUi.Idle -> Notice("Rien ne joue", icon = R.drawable.ic_lyrics_line)
        is LyricsUi.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
        is LyricsUi.Missing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Notice("Pas de paroles pour ce titre", detail = "Cherchées sur Apple Music (BetterLyrics, LyricsPlus), NetEase et LRCLIB.", icon = R.drawable.ic_lyrics_line)
        }
        is LyricsUi.Ready -> if (l.lyrics.synced) SyncedLyrics(l.lyrics, vm) else PlainLyrics(l.lyrics)
    }
}

/** Fondu en haut et en bas de la liste, pour que les lignes entrent et sortent en douceur. */
internal fun Modifier.fadeEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.12f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
private fun PlainLyrics(lyrics: Lyrics) {
    Column(Modifier.fillMaxSize().fadeEdges().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp)) {
        Text("Paroles non synchronisées", style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(bottom = 14.dp))
        lyrics.lines.forEach { line ->
            Text(line.text, style = Type.Lyric.copy(fontSize = Type.Lyric.fontSize * 0.78f, lineHeight = Type.Lyric.lineHeight * 0.8f), color = Ink.Primary.copy(alpha = 0.86f), modifier = Modifier.padding(vertical = 5.dp))
        }
        Spacer(Modifier.height(40.dp))
    }
}

// --- File d'attente ---
