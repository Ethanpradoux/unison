package fr.lulu.unison.ui.screens

import androidx.compose.ui.res.stringResource
import fr.lulu.unison.library.PlayContext
import androidx.compose.runtime.mutableStateOf
import fr.lulu.unison.library.LibrarySearch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import fr.lulu.unison.R
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.Load
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.components.SkeletonRows
import fr.lulu.unison.ui.components.CenterBox
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.MetaChip
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.SectionHeader
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.TrackRow
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.AlbumItem
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.PlaylistItem
import fr.lulu.unison.youtube.BrowseRef
import fr.lulu.unison.youtube.Section
import fr.lulu.unison.youtube.SongItem
import fr.lulu.unison.youtube.YtItem
import fr.lulu.unison.youtube.unique

/** Carte d'un album, d'une playlist, d'un artiste ou d'un clip dans un carrousel. */
@Composable
fun ItemCard(
    item: YtItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 148.dp,
    onLong: (() -> Unit)? = null,
    /** Lecture directe depuis la pochette, sans ouvrir la page. */
    onPlay: (() -> Unit)? = null,
) {
    Column(
        modifier.width(width).pressable(onLongClick = onLong, onClick = onClick),
        horizontalAlignment = if (item is ArtistItem) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box {
            Cover(item.thumbnail, width, shape = if (item is ArtistItem) CircleShape else Radius.Item)
            if (onPlay != null) IconBtn(
                R.drawable.ic_play_fill, stringResource(R.string.play_title, item.title), onPlay, Modifier.align(Alignment.BottomEnd).padding(6.dp),
                size = 38.dp, iconSize = 18.dp, tint = Color.White, background = Color.Black.copy(alpha = 0.6f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            item.title, style = Type.Label, color = Ink.Primary, maxLines = if (item is ArtistItem) 1 else 2,
            overflow = TextOverflow.Ellipsis, textAlign = if (item is ArtistItem) TextAlign.Center else TextAlign.Start,
        )
        if (item.subtitle.isNotBlank()) {
            Text(
                item.subtitle, style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Page d'un album ou d'une playlist, null pour le reste. */
private val YtItem.collectionId: String?
    get() = when (this) {
        is AlbumItem -> browseId
        is PlaylistItem -> browseId
        else -> null
    }

/** Appui long sur la carte d'un album ou d'une playlist. */
@Composable
private fun CollectionMenu(item: YtItem, vm: AppViewModel, onDismiss: () -> Unit) {
    val id = item.collectionId ?: return
    val nav = LocalNav.current
    val saved by vm.saved.collectAsStateWithLifecycle()
    val kept = saved.any { it.browseId == id }
    Sheet(onDismiss) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(item.thumbnail, 52.dp, shape = Radius.Control)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(item.title, style = Type.Title, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.subtitle, style = Type.Body, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SheetAction(R.drawable.ic_play_fill, stringResource(R.string.play)) { vm.playCollection(id); onDismiss() }
        SheetAction(R.drawable.ic_shuffle_line, stringResource(R.string.shuffle_play)) { vm.playCollection(id, shuffle = true); onDismiss() }
        SheetAction(R.drawable.ic_queue_line, stringResource(R.string.add_to_queue)) { vm.queueCollection(id); onDismiss() }
        SheetAction(
            if (kept) R.drawable.ic_library_fill else R.drawable.ic_library_line,
            if (kept) stringResource(R.string.remove_from_library) else stringResource(R.string.add_to_library), tint = if (kept) Ink.Accent else Ink.Primary,
        ) { vm.saveCollection(id); onDismiss() }
        SheetAction(R.drawable.ic_right_line, stringResource(R.string.open)) { onDismiss(); nav.collection(id) }
    }
}

/** Une section du catalogue : les titres en colonnes de quatre lignes, le reste en carrousel de cartes. */
@Composable
fun SectionBlock(content: Section, vm: AppViewModel) {
    val section = remember(content) { content.copy(items = content.items.unique()) }
    val nav = LocalNav.current
    val current by vm.currentItem.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val currentId = current?.track?.id
    var menuFor by remember { mutableStateOf<YtItem?>(null) }
    menuFor?.let { CollectionMenu(it, vm, onDismiss = { menuFor = null }) }
    val more = section.more
    SectionHeader(
        section.title,
        action = if (more != null) stringResource(R.string.see_all) else null,
        onAction = more?.let { ref -> { nav.more(ref, section.title) } },
    )
    val songs = section.items.filterIsInstance<SongItem>()
    if (songs.size >= 3 && songs.size == section.items.size) {
        val rows = if (songs.size >= 8) 4 else songs.size.coerceAtMost(4)
        LazyHorizontalGrid(
            rows = GridCells.Fixed(rows),
            modifier = Modifier.fillMaxWidth().height(64.dp * rows),
            contentPadding = PaddingValues(horizontal = 4.dp),
        ) {
            items(songs, key = { it.key }) { item ->
                TrackRow(
                    item.track,
                    onClick = { nav.open(item, vm, songs) },
                    modifier = Modifier.width(320.dp),
                    current = item.track.id == currentId,
                    playing = playing,
                    onMore = { nav.trackMenu(item.track) },
                    trailing = { IconBtn(R.drawable.ic_more_line, stringResource(R.string.more_options), { nav.trackMenu(item.track) }, size = 40.dp, iconSize = 20.dp, tint = Ink.Secondary) },
                )
            }
        }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(section.items, key = { it.key }) { item ->
                val id = item.collectionId
                ItemCard(
                    item, onClick = { nav.open(item, vm, section.items) },
                    onLong = if (item is SongItem) ({ nav.trackMenu(item.track) }) else if (id != null) ({ menuFor = item }) else null,
                    onPlay = id?.let { { vm.playCollection(it) } },
                )
            }
        }
    }
}

@Composable
fun <T> LoadBox(load: Load<T>?, onRetry: (() -> Unit)? = null, content: @Composable (T) -> Unit) {
    when (load) {
        null, Load.Loading -> SkeletonRows(10, Modifier.fillMaxSize().statusBarsPadding().padding(top = 64.dp))
        is Load.Failed -> Notice(stringResource(R.string.couldnt_load), detail = load.message, icon = R.drawable.ic_wifi_line, action = onRetry?.let { stringResource(R.string.try_again) }, onAction = onRetry)
        is Load.Ready -> content(load.value)
    }
}

/** En-tête commun aux albums, playlists et listes locales : pochette, titre, étiquettes, actions. */
@Composable
fun CollectionHeader(
    title: String,
    subtitle: String,
    cover: String?,
    chips: List<String>,
    canPlay: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onSubtitleClick: (() -> Unit)? = null,
    extra: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.Gutter), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(cover, 200.dp, shape = Radius.Art)
        Spacer(Modifier.height(20.dp))
        Text(title, style = Type.Hero, color = Ink.Primary, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(
                subtitle, style = Type.Title, color = Ink.Secondary, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp).then(if (onSubtitleClick != null) Modifier.pressable(onClick = onSubtitleClick) else Modifier),
            )
        }
        if (chips.isNotEmpty()) {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips.forEachIndexed { i, c -> MetaChip(c, icon = if (i == chips.lastIndex && chips.size > 1) R.drawable.ic_music_line else null) }
            }
        }
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(stringResource(R.string.play_all), onPlay, icon = R.drawable.ic_play_fill, enabled = canPlay)
            GlassButton(null, onShuffle, icon = R.drawable.ic_shuffle_line, enabled = canPlay)
            extra()
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** Liste de titres dans un panneau de verre. */
fun LazyListScope.trackPanel(
    tracks: List<Track>,
    vm: AppViewModel,
    currentId: String?,
    playing: Boolean,
    numbered: Boolean,
    onMore: (Track) -> Unit,
    subtitleOf: (Track) -> String = { it.artist },
    /** Positions à montrer (recherche dans la liste) ; un titre touché lance quand même toute la liste. */
    shown: List<Int>? = null,
    /** Sélection multiple : un appui long l'ouvre (au lieu du menu du titre). */
    selection: TrackSelection? = null,
    /** D'où vient la liste (playlist, album, artiste…), retenu pour l'accueil. */
    from: PlayContext? = null,
) {
    val rows = shown ?: tracks.indices.toList()
    itemsIndexed(rows, key = { _, i -> "$i:${tracks[i].id}" }) { pos, i ->
        val track = tracks[i]
        val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
        val selecting = selection?.active == true
        val shape = when {
            rows.size == 1 -> Radius.Panel
            pos == 0 -> androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            pos == rows.lastIndex -> androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
            else -> androidx.compose.foundation.shape.RoundedCornerShape(0.dp)
        }
        Box(Modifier.animateItem().padding(horizontal = Space.Gutter).clip(shape).background(Ink.Fill)) {
            TrackRow(
                track,
                onClick = { if (selecting) selection!!.toggle(i) else vm.play(tracks, i, from) },
                onLongClick = if (selection == null) ({ onMore(track) }) else ({
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    selection.toggle(i)
                }),
                selected = if (selecting) i in selection!!.positions else null,
                onSwipe = { vm.playNext(track) },
                index = if (numbered) i + 1 else null,
                showCover = !numbered,
                current = track.id == currentId,
                playing = playing,
                subtitle = subtitleOf(track),
                onMore = { onMore(track) },
            )
        }
    }
}

@Composable
fun CollectionScreen(browseId: String, vm: AppViewModel) {
    val nav = LocalNav.current
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<Load<fr.lulu.unison.youtube.CollectionPage>>(Load.Loading, browseId, attempt) {
        value = Load.Loading
        vm.collectionPages(browseId).collect { value = it }
    }
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    var pickingPlaylist by rememberSaveable(browseId) { mutableStateOf(false) }
    var query by rememberSaveable(browseId) { mutableStateOf<String?>(null) }
    val tracks = (load as? Load.Ready)?.value?.tracks.orEmpty()
    val shown = remember(tracks, query) { query?.let { LibrarySearch.within(it, tracks) } }
    val selection = rememberTrackSelection(tracks)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (selection.active) SelectionTopBar(selection, shown ?: tracks.indices.toList())
            else SearchableTopBar(query, { query = it }, stringResource(R.string.in_this_list), nav.back)
            LoadBox(load, onRetry = { attempt++ }) { page ->
                if (pickingPlaylist && page.isAlbum && page.tracks.isNotEmpty()) {
                    PlaylistPicker(page.tracks, vm, onDismiss = { pickingPlaylist = false })
                }
                // Longue playlist encore en chargement : les actions « tout » attendent la suite au lieu de s'arrêter à ce qui est affiché.
                val partial = page.continuation != null
                val from = PlayContext.collection(browseId, page.title, page.artist.ifBlank { page.subtitle }, page.thumbnail, page.isAlbum)
                LazyColumn(contentPadding = PaddingValues(bottom = LocalBottomInset.current + if (selection.active) 110.dp else 24.dp)) {
                    if (shown != null) {
                        if (shown.isEmpty()) item { Notice(stringResource(R.string.no_tracks), detail = stringResource(R.string.nothing_matches_here, query.orEmpty()), icon = R.drawable.ic_search_line) }
                        trackPanel(page.tracks, vm, snap.anchor.item?.track?.id, snap.anchor.playing, numbered = page.isAlbum, onMore = nav.trackMenu, shown = shown, selection = selection, from = from)
                        return@LazyColumn
                    }
                    item {
                        CollectionHeader(
                            title = page.title,
                            subtitle = page.artist,
                            cover = page.thumbnail,
                            chips = listOfNotNull(page.subtitle.ifBlank { null }, page.info.ifBlank { null }),
                            canPlay = page.tracks.isNotEmpty(),
                            onPlay = { if (partial) vm.playCollection(browseId) else vm.playAll(page.tracks, from = from) },
                            onShuffle = { if (partial) vm.playCollection(browseId, shuffle = true) else vm.playAll(page.tracks, shuffle = true, from = from) },
                            onSubtitleClick = page.artistId?.let { id -> { nav.artist(id) } },
                        ) {
                            val isSaved = saved.any { it.browseId == browseId }
                            GlassButton(
                                null, { vm.toggleSaved(browseId, page) },
                                icon = if (isSaved) R.drawable.ic_library_fill else R.drawable.ic_library_line,
                                tint = if (isSaved) Ink.Accent else Ink.Primary,
                            )
                            GlassButton(null, { if (partial) vm.queueCollection(browseId) else vm.addAllToQueue(page.tracks) }, icon = R.drawable.ic_queue_line, enabled = page.tracks.isNotEmpty())
                            DownloadAllButton(page.tracks, vm, download = { if (partial) vm.downloadCollection(browseId) else vm.download(page.tracks) })
                        }
                    }
                    if (page.isAlbum && page.tracks.isNotEmpty()) item {
                        GlassButton(
                            stringResource(R.string.add_album_to_a_playlist), { pickingPlaylist = true },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.Gutter).padding(bottom = 20.dp),
                            icon = R.drawable.ic_add_line,
                        )
                    }
                    if (page.tracks.isEmpty()) item { Notice(stringResource(R.string.no_playable_tracks_here), icon = R.drawable.ic_music_line) }
                    trackPanel(page.tracks, vm, snap.anchor.item?.track?.id, snap.anchor.playing, numbered = page.isAlbum, onMore = nav.trackMenu, selection = selection, from = from)
                    itemsIndexed(page.related, key = { i, s -> "rel:$i:${s.title}" }) { _, section -> SectionBlock(section, vm) }
                }
            }
        }
        SelectionActions(selection, tracks, vm)
    }
}

@Composable
fun ArtistScreen(browseId: String, vm: AppViewModel) {
    val nav = LocalNav.current
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<Load<fr.lulu.unison.youtube.ArtistPage>>(Load.Loading, browseId, attempt) {
        value = Load.Loading
        value = vm.artist(browseId)
    }
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val subscribed by vm.subscribedIds.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        LoadBox(load, onRetry = { attempt++ }) { page ->
            val from = PlayContext.artist(browseId, page.name, page.thumbnail)
            LazyColumn(contentPadding = PaddingValues(bottom = LocalBottomInset.current + 24.dp)) {
                item {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.15f)) {
                        AsyncImage(page.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.92f))))
                        Column(Modifier.align(Alignment.BottomStart).padding(Space.Gutter)) {
                            Text(page.name, style = Type.Hero.copy(fontSize = Type.Hero.fontSize * 1.25f, lineHeight = Type.Hero.lineHeight * 1.2f), color = Ink.Primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (page.listeners.isNotBlank()) Text(page.listeners, style = Type.Label, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp))
                            val following = browseId in subscribed
                            Spacer(Modifier.height(12.dp))
                            if (following) GlassButton(stringResource(R.string.following), { vm.toggleSubscription(browseId, page.name, page.thumbnail) }, icon = R.drawable.ic_check_line, tint = Ink.Accent)
                            else PrimaryButton(stringResource(R.string.follow), { vm.toggleSubscription(browseId, page.name, page.thumbnail) }, icon = R.drawable.ic_user_add_line)
                        }
                    }
                }
                page.sections.forEachIndexed { at, section ->
                    val songs = section.items.filterIsInstance<SongItem>()
                    if (songs.isNotEmpty() && songs.size == section.items.size && songs.all { it.track.album.isNotBlank() || it.track.durationMs > 0 }) {
                        item(key = "h:$at:${section.title}") {
                            Row(Modifier.padding(start = Space.Gutter, end = Space.Gutter, top = 20.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PrimaryButton(stringResource(R.string.play), { vm.playAll(songs.map { it.track }, from = from) }, icon = R.drawable.ic_play_fill)
                                GlassButton(stringResource(R.string.radio), { vm.startRadio(songs.first().track) }, icon = R.drawable.ic_radio_line)
                                section.more?.let { ref -> GlassButton(stringResource(R.string.all_songs), { nav.more(ref, section.title) }) }
                            }
                        }
                        trackPanel(songs.map { it.track }, vm, snap.anchor.item?.track?.id, snap.anchor.playing, numbered = false, onMore = nav.trackMenu, subtitleOf = { it.album.ifBlank { it.artist } }, from = from)
                    } else {
                        item(key = "s:$at:${section.title}") { SectionBlock(section, vm) }
                    }
                }
                if (page.description.isNotBlank()) {
                    item {
                        SectionHeader(stringResource(R.string.about))
                        GlassPanel(Modifier.padding(horizontal = Space.Gutter), padding = PaddingValues(16.dp)) {
                            Text(page.description, style = Type.Body, color = Ink.Secondary, maxLines = 8, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        IconBtn(R.drawable.ic_left_line, stringResource(R.string.back), nav.back, Modifier.statusBarsPadding().padding(6.dp), background = Color.Black.copy(alpha = 0.35f))
    }
}

/** Page générique du catalogue (discographie complète, « tout voir »…). */
@Composable
fun BrowseScreen(ref: BrowseRef, title: String, vm: AppViewModel) {
    val nav = LocalNav.current
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<Load<List<Section>>>(Load.Loading, ref, attempt) {
        value = Load.Loading
        value = vm.browse(ref.browseId, ref.params)
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(title, onBack = nav.back)
        LoadBox(load, onRetry = { attempt++ }) { sections ->
            val items = remember(sections) { sections.flatMap { it.items }.unique() }
            if (items.isEmpty()) Notice(stringResource(R.string.nothing_to_show), icon = R.drawable.ic_music_line)
            else LazyColumn(contentPadding = PaddingValues(start = Space.Gutter, end = Space.Gutter, bottom = LocalBottomInset.current + 24.dp)) {
                items(items.chunked(2), key = { row -> row.first().key }) { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { item -> ItemCard(item, onClick = { nav.open(item, vm, items) }, width = 160.dp) }
                        if (row.size == 1) Spacer(Modifier.width(160.dp))
                    }
                }
            }
        }
    }
}
