package fr.lulu.unison.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import fr.lulu.unison.library.ContextKind
import fr.lulu.unison.library.HeardArtist
import fr.lulu.unison.library.HomeRank
import fr.lulu.unison.library.Replay
import fr.lulu.unison.library.SubscriptionRow
import fr.lulu.unison.artists.RadioMix
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.library.RewindItem
import fr.lulu.unison.model.Track
import fr.lulu.unison.onboarding.OnboardingFlow
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.Load
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.Nav
import fr.lulu.unison.ui.components.Avatar
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.RollingText
import fr.lulu.unison.ui.components.SectionHeader
import fr.lulu.unison.ui.components.SkeletonSection
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.Section
import fr.lulu.unison.youtube.SongItem
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.random.Random

/** Titre des mixes, selon l'heure. */
private fun mixesTitle(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> tr(R.string.for_you_this_morning)
    in 12..17 -> tr(R.string.for_you_this_afternoon)
    else -> tr(R.string.for_you_this_evening)
}

/**
 * Accueil centré sur l'utilisateur : ses raccourcis (ce qu'il écoute en ce moment et souvent), les grandes affiches
 * de ses mixes, puis ce qu'il aime déjà (écoutes récentes, titres du moment, oubliés, favoris, artistes) entrecoupé de
 * découvertes proches de ses goûts. L'accueil
 * générique de YouTube Music ne sert que tant qu'on ne sait rien de ses goûts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val home by vm.home.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val mostPlayed by vm.mostPlayed.collectAsStateWithLifecycle()
    val hidden by vm.hiddenRecommendations.collectAsStateWithLifecycle()
    val hiddenArtists by vm.hiddenArtists.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val mixing by vm.mixing.collectAsStateWithLifecycle()
    val session by vm.sessionSummary.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val artistFeed by vm.artistFeed.collectAsStateWithLifecycle()
    val found by vm.recommendations.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val needsTaste by vm.needsTaste.collectAsStateWithLifecycle()
    // Ce qu'on vient de masquer disparaît tout de suite, sans attendre la prochaine sélection.
    fun wanted(t: Track) = t.id !in hidden && !Recommend.isHiddenArtist(t, hiddenArtists)
    val discover = remember(found, hidden, hiddenArtists) { found.discover.filter { wanted(it.track) } }
    val newArtists = remember(found, hiddenArtists) { found.artists.filterNot { Recommend.artistKey(it.title) in hiddenArtists } }
    val seed by vm.homeSeed.collectAsStateWithLifecycle()
    val replayed by vm.replay.collectAsStateWithLifecycle()
    val replay = remember(replayed, hidden, hiddenArtists) { replayed.filtered(::wanted) }
    val artists = remember(artistFeed, replay) { mergeArtists(artistFeed?.artists.orEmpty(), replay.artists) }
    val scope = rememberCoroutineScope()
    val hello = remember(profile?.name, seed) { Greeting.pick(profile?.name.orEmpty(), Calendar.getInstance().get(Calendar.HOUR_OF_DAY), Random(seed)) }
    val forYou = remember { mixesTitle() }

    val ranked by vm.shortcuts.collectAsStateWithLifecycle()
    val rewind by vm.rewind.collectAsStateWithLifecycle()
    // Ordre figé tant qu'on reste sur l'accueil : un raccourci touché ne saute pas sous le doigt. Il est refait
    // en revenant sur l'écran.
    val placed = remember { mutableListOf<String>() }
    var visit by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { placed.clear(); visit++ }
    val places = remember(ranked, visit) {
        HomeRank.keepOrder(placed.toList(), ranked.orEmpty()).also { placed.clear(); placed += it.map { c -> c.key } }
    }
    // « Ton mix » mélange la bibliothèque : sans elle, il n'aurait rien à jouer.
    val library = favorites.isNotEmpty() || playlists.any { it.count > 0 } || saved.isNotEmpty()
    val mixCovers = remember(favorites, playlists, saved, seed) {
        val art = favorites.shuffled(Random(seed)).take(12).map { it.cover } + playlists.mapNotNull { it.cover } + saved.map { it.thumbnail }
        art.filter { it.isNotBlank() }.distinct().let { if (it.size >= 4) it.take(4) else it.take(1) }
    }
    val known = history.size >= 5 || favorites.size >= 3 || playlists.isNotEmpty()
    val personal = known || !found.isEmpty

    PullToRefreshBox(refreshing, vm::refreshHome, Modifier.fillMaxSize().background(HomeGlow).statusBarsPadding()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 24.dp)) {
        item(key = "head", contentType = "head") {
            Row(Modifier.fillMaxWidth().padding(start = Space.Gutter, end = 6.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                profile?.let { Avatar(it.name, it.color, 38.dp, Modifier.pressable(scale = 0.92f, onClick = nav.settings)) }
                Spacer(Modifier.width(12.dp))
                Text(hello, style = Type.Section, color = Ink.Primary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(contentAlignment = Alignment.TopEnd) {
                    IconBtn(
                        if (session.shared) R.drawable.ic_group_fill else R.drawable.ic_group_line, stringResource(R.string.listen_together), nav.together,
                        tint = if (session.shared) Ink.Accent else Ink.Secondary,
                    )
                    if (session.shared) Box(Modifier.padding(top = 9.dp, end = 9.dp).size(8.dp).clip(CircleShape).background(Ink.Accent))
                }
                IconBtn(R.drawable.ic_settings_line, stringResource(R.string.settings), nav.settings, tint = Ink.Secondary)
            }
        }
        if (session.shared) {
            item(key = "session", contentType = "session") { SessionPill(session.members, session.hostName, vm.isHost, nav.together) }
        }
        // Compte : choisir sur quel appareil la musique se joue.
        item(key = "devices", contentType = "devices") { DevicePill(vm, Modifier.padding(horizontal = Space.Gutter, vertical = 4.dp)) }
        // Compte : reprendre ici ce qu'on écoutait sur un autre appareil.
        item(key = "resume", contentType = "resume") { ResumeBanner(vm, Modifier.padding(horizontal = Space.Gutter, vertical = 4.dp)) }
        if (places.isNotEmpty()) {
            item(key = "shortcuts", contentType = "shortcuts") {
                Column(Modifier.padding(horizontal = Space.Gutter, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    places.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { ctx -> ShortcutTile(ctx, Modifier.weight(1f)) { open(ctx, nav, vm, mostPlayed) } }
                        }
                    }
                }
            }
        }

        if (needsTaste == true) item(key = "taste", contentType = "taste") { TasteCard { nav.onboarding(OnboardingFlow.SHORT) } }

        if (library || found.mixes.isNotEmpty()) {
            item(key = "mixes", contentType = "mixes") {
                SectionHeader(forYou)
                LazyRow(state = rowState(found.mixes.map { it.key }, library), contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (library) item(key = "mix") {
                        MixPoster(stringResource(R.string.your_mix), if (discover.isEmpty()) stringResource(R.string.your_tracks_shuffled) else stringResource(R.string.your_tracks_plus_something_new), mixCovers, busy = mixing) { vm.playMix(discoveries = true) }
                    }
                    items(found.mixes, key = { it.key }) { mix ->
                        MixPoster(mix.title, mix.subtitle, remember(mix) { mix.covers }) { vm.playHomeMix(mix) }
                    }
                }
            }
        }

        if (rewind.isNotEmpty()) {
            item(key = "recent", contentType = "row") {
                SectionHeader(stringResource(R.string.listen_again), action = stringResource(R.string.history), onAction = nav.history)
                val songs = rewind.filterIsInstance<RewindItem.Song>().map { it.track }
                LazyRow(contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(rewind, key = { it.key }) { item ->
                        when (item) {
                            is RewindItem.Song -> RecentCard(item.track, onClick = { vm.play(songs, songs.indexOf(item.track)) }, onLong = { nav.trackMenu(item.track) })
                            is RewindItem.Place -> PlaceCard(item.context, onClick = { open(item.context, nav, vm, mostPlayed) })
                        }
                    }
                }
            }
        }
        if (replay.hot.isNotEmpty()) {
            item(key = "hot", contentType = "hot") {
                SectionHeader(stringResource(R.string.on_repeat), action = stringResource(R.string.play_all), onAction = { vm.playAll(replay.hot, from = HotContext) })
                val rows = minOf(replay.hot.size / 2, 4).coerceAtLeast(2)
                LazyHorizontalGrid(
                    GridCells.Fixed(rows), Modifier.fillMaxWidth().height(60.dp * rows), state = rememberSaveable(seed, saver = LazyGridState.Saver) { LazyGridState() },
                    contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    gridItemsIndexed(replay.hot, key = { _, t -> t.id }) { i, t ->
                        HotRow(t, onClick = { vm.play(replay.hot, i, HotContext) }, onLong = { nav.trackMenu(t) })
                    }
                }
            }
        }
        if (discover.size >= 3) {
            item(key = "discover", contentType = "row") {
                SectionHeader(stringResource(R.string.discover))
                LazyRow(state = rowState(found.savedAt), contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(discover, key = { _, p -> p.track.id }) { i, pick ->
                        DiscoveryCard(pick, onClick = { vm.playDiscovery(discover, i) }, onLong = { nav.trackMenu(pick.track) })
                    }
                }
            }
        }

        if (artists.isNotEmpty()) {
            item(key = "mine", contentType = "row") {
                SectionHeader(stringResource(R.string.your_artists))
                LazyRow(state = rowState(seed), contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(artists, key = { it.key }) { a ->
                        ItemCard(
                            ArtistItem(a.browseId.orEmpty(), a.name, "", a.thumbnail), width = 92.dp,
                            onClick = { if (a.browseId != null) nav.artist(a.browseId) else a.track?.let { t -> scope.launch { vm.findArtist(t)?.let(nav.artist) } } },
                        )
                    }
                }
            }
        }
        songs("missed", tr(R.string.its_been_a_while), replay.missed, seed, vm, nav)
        replay.bestOf.getOrNull(0)?.let { songs("best:0", tr(R.string.your_best_of, it.name), it.tracks, seed, vm, nav) }
        val releases = artistFeed?.releases.orEmpty().filter { RadioMix.isRecent(it) }
        if (releases.isNotEmpty()) item(key = "mine-new", contentType = "section") { SectionBlock(Section(stringResource(R.string.new_releases), releases), vm) }
        songs("loved", tr(R.string.songs_you_love), replay.loved, seed, vm, nav, action = tr(R.string.favorites), onAction = nav.favorites)
        replay.bestOf.getOrNull(1)?.let { songs("best:1", tr(R.string.your_best_of, it.name), it.tracks, seed, vm, nav) }
        if (newArtists.size >= 3) {
            item(key = "new-artists", contentType = "row") {
                SectionHeader(stringResource(R.string.artists_to_discover))
                LazyRow(contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(newArtists, key = { it.browseId }) { a -> ItemCard(a.copy(subtitle = ""), onClick = { nav.artist(a.browseId) }, width = 112.dp) }
                }
            }
        }

        // Rien de personnel à proposer (encore) : l'accueil de YouTube Music, en bref si la bibliothèque est fournie.
        if (found.isEmpty) when (val h = home) {
            Load.Loading -> if (!personal) item(key = "loading") { Column { repeat(3) { SkeletonSection() } } }
            is Load.Failed -> if (!personal) item(key = "failed") {
                Notice(stringResource(R.string.youtube_music_isnt_responding), detail = h.message, icon = R.drawable.ic_wifi_line, action = stringResource(R.string.try_again), onAction = vm::loadHome)
            }
            is Load.Ready -> {
                val sections = h.value.map { sec -> sec.copy(items = sec.items.filterNot { it is SongItem && !wanted(it.track) }) }
                    .filter { it.items.isNotEmpty() }.let { if (personal) it.take(2) else it }
                items(sections, key = { "s:" + it.title }, contentType = { "section" }) { section -> SectionBlock(section, vm) }
            }
        }
    }
    }
}

/** Un artiste de la rangée « Tes artistes » : suivi, ou seulement écouté (sa page se cherche alors au toucher). */
private class MyArtist(val key: String, val name: String, val thumbnail: String, val browseId: String?, val track: Track?)

/** Les artistes suivis et ceux qu'on écoute, tour à tour : suivre trois artistes n'efface pas ceux qu'on écoute le plus. */
private fun mergeArtists(followed: List<SubscriptionRow>, heard: List<HeardArtist>): List<MyArtist> {
    val known = followed.mapTo(HashSet()) { Recommend.artistKey(it.name) }
    val a = followed.map { MyArtist(it.browseId, it.name, it.thumbnail, it.browseId, null) }
    val b = heard.filter { Recommend.artistKey(it.name) !in known }.map { MyArtist("h:" + Recommend.artistKey(it.name), it.name, it.track.cover, null, it.track) }
    return (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }.distinctBy { it.key }
}

private fun Replay.filtered(wanted: (Track) -> Boolean) = Replay(
    hot.filter(wanted), missed.filter(wanted), loved.filter(wanted),
    bestOf.map { it.copy(tracks = it.tracks.filter(wanted)) }, artists.filter { wanted(it.track) },
)

private val HotContext get() = PlayContext.mark("hot", tr(R.string.on_repeat))

/** Une rangée de titres qu'on connaît ; toucher un titre enchaîne sur les suivants. */
private fun LazyListScope.songs(
    key: String, title: String, tracks: List<Track>, seed: Int, vm: AppViewModel, nav: Nav, action: String? = null, onAction: (() -> Unit)? = null,
) {
    if (tracks.size < 3) return
    val from = PlayContext.mark(key, title)
    item(key = key, contentType = "row") {
        SectionHeader(title, action = action ?: tr(R.string.play_all), onAction = onAction ?: { vm.playAll(tracks, from = from) })
        LazyRow(state = rowState(seed), contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t -> RecentCard(t, onClick = { vm.play(tracks, i, from) }, onLong = { nav.trackMenu(t) }) }
        }
    }
}

/** Titre du moment : une ligne compacte, plusieurs par colonne. */
@Composable
private fun HotRow(track: Track, onClick: () -> Unit, onLong: () -> Unit) {
    Row(Modifier.width(272.dp).height(60.dp).pressable(scale = 0.98f, onLongClick = onLong, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Cover(track.cover, 50.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = Type.Caption, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Halo violet du haut de l'accueil, par-dessus le fond aux couleurs de la pochette en cours. */
private val HomeGlow = Brush.verticalGradient(0f to Color(0xB34A2478), 0.5f to Color.Transparent)

private val TILE = 50.dp

/** Pas assez d'écoutes, de favoris ni d'artistes suivis : quelques artistes suffisent à préparer des mixes. */
@Composable
private fun TasteCard(onClick: () -> Unit) {
    Column(
        Modifier.padding(horizontal = Space.Gutter, vertical = 10.dp).fillMaxWidth().clip(Radius.Panel)
            .background(Brush.linearGradient(listOf(Color(0xFF4A2478), Color(0xFF2B3F86)))).padding(18.dp),
    ) {
        Text(stringResource(R.string.pick_your_artists), style = Type.Heading, color = Ink.Primary)
        Text(stringResource(R.string.three_are_enough_to_prepare_your_mixes), style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        PrimaryButton(stringResource(R.string.choose), onClick, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ShortcutTile(ctx: PlayContext, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(TILE).clip(Radius.Item).background(Ink.Fill).pressable(scale = 0.97f, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceCover(ctx, TILE)
        Spacer(Modifier.width(10.dp))
        Text(ctx.title, style = Type.Label, color = Ink.Primary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
    }
}

/** Position d'une rangée, remise au début quand sa sélection change ([keys]) : sinon elle s'ouvrirait au milieu. */
@Composable
private fun rowState(vararg keys: Any?) = rememberSaveable(*keys, saver = LazyListState.Saver) { LazyListState() }

/** Session ouverte : rappel discret sous l'en-tête, qui mène à « Écouter ensemble ». */
@Composable
private fun SessionPill(members: Int, hostName: String, isHost: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.padding(horizontal = Space.Gutter, vertical = 4.dp).fillMaxWidth().clip(Radius.Pill).background(Ink.FillStrong)
            .pressable(scale = 0.98f, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Ink.Accent))
        Spacer(Modifier.width(10.dp))
        RollingText(
            when {
                isHost && members < 2 -> stringResource(R.string.your_session_is_open_waiting_for_guests)
                isHost -> trn(R.plurals.n_your_session_people, members)
                else -> trn(R.plurals.n_session_of_people, members, hostName)
            },
            style = Type.Label, color = Ink.Primary, maxLines = 1, modifier = Modifier.weight(1f),
        )
        Glyph(R.drawable.ic_right_line, tint = Ink.Tertiary, size = 18.dp)
    }
}

/** Ouvre l'endroit d'un raccourci : sa page, ou la lecture directe pour « Les plus écoutés ». */
private fun open(ctx: PlayContext, nav: Nav, vm: AppViewModel, mostPlayed: List<Track>) {
    when (ctx.kind) {
        ContextKind.PLAYLIST -> ctx.id.toLongOrNull()?.let { nav.playlist(it) }
        ContextKind.ALBUM, ContextKind.YT_PLAYLIST -> nav.collection(ctx.id)
        ContextKind.ARTIST -> nav.artist(ctx.id)
        ContextKind.FAVORITES -> nav.favorites()
        ContextKind.DOWNLOADS -> nav.downloads()
        ContextKind.SMART -> SmartPlaylist.of(ctx.id)?.let(nav.smart)
        ContextKind.MOST_PLAYED -> vm.playAll(mostPlayed, from = PlayContext.MostPlayed)
    }
}

/** Pochette d'un endroit : celle de l'album ou de la playlist, ronde pour un artiste, dessinée pour les listes de l'app. */
@Composable
private fun PlaceCover(ctx: PlayContext, size: Dp) {
    // Dans une tuile, la pochette va jusqu'aux bords : c'est la tuile qui arrondit.
    val tile = size == TILE
    val shape = if (tile) RectangleShape else Radius.Item
    val drawn = if (tile) RectangleShape else Radius.Art
    when (ctx.kind) {
        ContextKind.FAVORITES -> GeneratedCover(R.drawable.ic_heart_fill, FavoritesColors, size, shape = drawn)
        ContextKind.MOST_PLAYED -> GeneratedCover(R.drawable.ic_sparkles_fill, HistoryColors, size, shape = drawn)
        ContextKind.DOWNLOADS -> GeneratedCover(R.drawable.ic_downloaded_fill, DownloadsColors, size, shape = drawn)
        ContextKind.SMART -> SmartPlaylist.of(ctx.id)?.let { GeneratedCover(it.icon, it.colors, size, shape = drawn) }
        ContextKind.PLAYLIST ->
            if (ctx.thumbnail.isBlank()) GeneratedCover(R.drawable.ic_queue_line, PlaylistColors, size, shape = drawn)
            else Cover(ctx.thumbnail, size, shape = shape)
        ContextKind.ARTIST -> Cover(ctx.thumbnail, size, shape = if (tile) RectangleShape else CircleShape)
        else -> Cover(ctx.thumbnail, size, shape = shape)
    }
}

@Composable
private fun PlaceCard(ctx: PlayContext, onClick: () -> Unit) {
    val artist = ctx.kind == ContextKind.ARTIST
    Column(Modifier.width(124.dp).pressable(onClick = onClick), horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start) {
        PlaceCover(ctx, 124.dp)
        Spacer(Modifier.height(8.dp))
        Text(ctx.title, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(ctx.subtitle.takeIf { it.isNotBlank() && !artist } ?: kindLabel(ctx.kind), style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun kindLabel(kind: String) = when (kind) {
    ContextKind.ALBUM -> tr(R.string.album)
    ContextKind.ARTIST -> tr(R.string.artist)
    else -> tr(R.string.playlist)
}

@Composable
private fun RecentCard(track: Track, onClick: () -> Unit, onLong: () -> Unit) {
    Column(Modifier.width(124.dp).pressable(onLongClick = onLong, onClick = onClick)) {
        Cover(track.cover, 124.dp)
        Spacer(Modifier.height(8.dp))
        Text(track.title, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(track.artist, style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
