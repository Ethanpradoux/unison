package fr.lulu.unison.ui.screens

import androidx.compose.ui.res.stringResource
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trackCountLabel
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.LibrarySearch
import fr.lulu.unison.library.LocalTrackId
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.lulu.unison.R
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.SectionHeader
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.ArtistItem

/** Pochette générée pour les listes locales : un dégradé sombre et un pictogramme. */
@Composable
fun GeneratedCover(icon: Int, colors: List<Color>, size: Dp, modifier: Modifier = Modifier, shape: Shape = if (size > 100.dp) Radius.Art else Radius.Control) {
    Box(
        modifier.size(size).clip(shape).background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, tint = Color.White, size = size * 0.42f) }
}

val FavoritesColors = listOf(Color(0xFF7A4DFF), Color(0xFF2A1B5E))
val HistoryColors = listOf(Color(0xFF1FA39A), Color(0xFF0E3B46))
val PlaylistColors = listOf(Color(0xFF4A4F6A), Color(0xFF1B1D2A))
val LocalFilesColors = listOf(Color(0xFFD9822B), Color(0xFF4A2408))

@Composable
fun LibraryScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val smart by vm.smartPlaylists.collectAsStateWithLifecycle()
    val downloads by vm.downloadRows.collectAsStateWithLifecycle()
    val artists by vm.subscribed.collectAsStateWithLifecycle()
    val localTracks by vm.localTracks.collectAsStateWithLifecycle()
    val mixing by vm.mixing.collectAsStateWithLifecycle()
    val account by vm.account.session.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 24.dp)) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(start = Space.Gutter, end = Space.Gutter, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tab_library), style = Type.Hero, color = Ink.Primary, modifier = Modifier.weight(1f))
                IconBtn(R.drawable.ic_search_line, stringResource(R.string.search_your_library), nav.librarySearch, background = Ink.Fill, size = 44.dp, iconSize = 22.dp)
            }
        }
        item(key = "mix") { MixCard(mixing, onPlay = vm::playMix) }
        item {
            LibraryRow(stringResource(R.string.favorites), tracksOrNone(favorites.size), onClick = nav.favorites) { GeneratedCover(R.drawable.ic_heart_fill, FavoritesColors, 54.dp) }
            LibraryRow(stringResource(R.string.history), tracksOrNone(history.size), onClick = nav.history) { GeneratedCover(R.drawable.ic_history_line, HistoryColors, 54.dp) }
            val downloaded = downloads.count { it.state == fr.lulu.unison.library.DownloadState.DONE }
            val pending = downloads.size - downloaded
            LibraryRow(
                stringResource(R.string.download_channel),
                tracksOrNone(downloaded) + if (pending > 0) stringResource(R.string.downloads_in_progress_suffix, pending) else "",
                onClick = nav.downloads,
            ) { GeneratedCover(R.drawable.ic_downloaded_fill, DownloadsColors, 54.dp) }
            LibraryRow(
                stringResource(R.string.my_files),
                if (localTracks.isEmpty()) stringResource(R.string.the_music_on_your_phone) else tracksOrNone(localTracks.size),
                onClick = nav.localFiles,
            ) { GeneratedCover(R.drawable.ic_phone_line, LocalFilesColors, 54.dp) }
        }
        smart?.let { lists -> item(key = "smart") { SmartPlaylistRow(lists) } }
        item {
            Row(Modifier.fillMaxWidth().padding(end = Space.Gutter), verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(stringResource(R.string.playlists), Modifier.weight(1f))
                IconBtn(R.drawable.ic_import_line, stringResource(R.string.import_a_library), nav.import, Modifier.padding(top = 16.dp, end = 8.dp), background = Ink.Fill, size = 40.dp, iconSize = 20.dp)
                IconBtn(R.drawable.ic_add_line, stringResource(R.string.new_playlist), { creating = true }, Modifier.padding(top = 16.dp), background = Ink.Fill, size = 40.dp, iconSize = 20.dp)
            }
        }
        if (playlists.isEmpty()) {
            item { Text(
                if (account == null) stringResource(R.string.create_a_playlist_kept_on_phone)
                else stringResource(R.string.create_a_playlist),
                style = Type.Body, color = Ink.Tertiary, modifier = Modifier.padding(horizontal = Space.Gutter)) }
        }
        items(playlists, key = { "p${it.pid}" }) { p ->
            LibraryRow(p.name, tracksOrNone(p.count), onClick = { nav.playlist(p.pid) }) {
                if (p.cover.isNullOrBlank()) GeneratedCover(R.drawable.ic_queue_line, PlaylistColors, 54.dp) else Cover(p.cover, 54.dp, shape = Radius.Control)
            }
        }
        if (artists.isNotEmpty()) {
            item {
                SectionHeader(stringResource(R.string.artists))
                LazyRow(contentPadding = PaddingValues(horizontal = Space.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(artists, key = { it.browseId }) { a ->
                        ItemCard(ArtistItem(a.browseId, a.name, "", a.thumbnail), onClick = { nav.artist(a.browseId) }, width = 96.dp)
                    }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.saved_albums_and_playlists)) }
            items(saved, key = { "s${it.browseId}" }) { s ->
                LibraryRow(s.title, s.subtitle.ifBlank { if (s.isAlbum) stringResource(R.string.album) else stringResource(R.string.playlist) }, onClick = { nav.collection(s.browseId) }) {
                    Cover(s.thumbnail, 54.dp, shape = Radius.Control)
                }
            }
        }
    }
    if (creating) TextPrompt(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name), confirm = stringResource(R.string.create), onDismiss = { creating = false }) { name ->
        creating = false; vm.createPlaylist(name)
    }
}

private fun tracksOrNone(n: Int) = if (n == 0) tr(R.string.no_tracks) else trackCountLabel(n)

@Composable
private fun LibraryRow(title: String, subtitle: String, onClick: () -> Unit, cover: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(72.dp).pressable(scale = 0.985f, onClick = onClick).padding(horizontal = Space.Gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cover()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = Type.Body, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Glyph(R.drawable.ic_right_line, tint = Ink.Tertiary, size = 18.dp)
    }
}

/** Liste locale de titres : favoris, historique ou playlist. */
@Composable
internal fun LocalList(
    title: String,
    cover: @Composable () -> Unit,
    tracks: List<Track>,
    vm: AppViewModel,
    emptyTitle: String,
    emptyDetail: String,
    actions: @Composable () -> Unit = {},
    downloadable: Boolean = false,
    /** Retirer les titres choisis (par position) : playlist de l'utilisateur ou « Mes fichiers » ; null quand la liste ne se modifie pas. */
    onRemoveSelected: ((List<Int>) -> Unit)? = null,
    /** D'où vient la liste, retenu pour l'accueil ; null pour l'historique. */
    from: PlayContext? = null,
    onMore: (index: Int, Track) -> Unit,
    /** Lance un blind test sur cette liste ; null quand il n'est pas proposé (invité d'une session, liste sans intérêt). */
    onBlindTest: (() -> Unit)? = null,
    /** Bouton propre à la liste, sous les boutons de lecture. */
    extra: (@Composable () -> Unit)? = null,
) {
    val nav = LocalNav.current
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    var query by rememberSaveable(title) { mutableStateOf<String?>(null) }
    val shown = remember(tracks, query) { query?.let { LibrarySearch.within(it, tracks) } }
    val selection = rememberTrackSelection(tracks)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (selection.active) SelectionTopBar(selection, shown ?: tracks.indices.toList())
            else SearchableTopBar(query, { query = it }, stringResource(R.string.in_this_list), nav.back) { actions() }
            LazyColumn(contentPadding = PaddingValues(bottom = LocalBottomInset.current + if (selection.active) 110.dp else 24.dp)) {
                if (shown != null) {
                    if (shown.isEmpty()) item { Notice(stringResource(R.string.no_tracks), detail = stringResource(R.string.nothing_matches_here, query.orEmpty()), icon = R.drawable.ic_search_line) }
                    trackPanel(tracks, vm, snap.anchor.item?.track?.id, snap.anchor.playing, numbered = false, onMore = { t -> onMore(tracks.indexOf(t), t) }, shown = shown, selection = selection, from = from)
                    return@LazyColumn
                }
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = Space.Gutter), horizontalAlignment = Alignment.CenterHorizontally) {
                        cover()
                        Spacer(Modifier.height(18.dp))
                        Text(title, style = Type.Hero, color = Ink.Primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(tracksOrNone(tracks.size), style = Type.Label, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp))
                        Row(Modifier.padding(top = 18.dp, bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            fr.lulu.unison.ui.components.PrimaryButton(stringResource(R.string.play_all), { vm.playAll(tracks, from = from) }, icon = R.drawable.ic_play_fill, enabled = tracks.isNotEmpty())
                            GlassButton(null, { vm.playAll(tracks, shuffle = true, from = from) }, icon = R.drawable.ic_shuffle_line, enabled = tracks.isNotEmpty())
                            GlassButton(null, { vm.addAllToQueue(tracks) }, icon = R.drawable.ic_queue_line, enabled = tracks.isNotEmpty())
                            if (downloadable) DownloadAllButton(tracks, vm)
                        }
                        extra?.invoke()
                        if (onBlindTest != null) {
                            GlassButton(stringResource(R.string.blind_test), onBlindTest, Modifier.padding(bottom = 20.dp), icon = R.drawable.ic_sparkles_fill, enabled = tracks.size >= 4)
                        }
                    }
                }
                if (tracks.isEmpty()) item { Notice(emptyTitle, detail = emptyDetail, icon = R.drawable.ic_music_line) }
                trackPanel(tracks, vm, snap.anchor.item?.track?.id, snap.anchor.playing, numbered = false, onMore = { t -> onMore(tracks.indexOf(t), t) }, selection = selection, from = from)
            }
        }
        SelectionActions(selection, tracks, vm, onRemoveSelected)
    }
}

@Composable
fun FavoritesScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val tracks by vm.favorites.collectAsStateWithLifecycle()
    LocalList(
        stringResource(R.string.favorites), { GeneratedCover(R.drawable.ic_heart_fill, FavoritesColors, 180.dp) }, tracks, vm,
        emptyTitle = stringResource(R.string.no_favorites_yet), emptyDetail = stringResource(R.string.tap_a_tracks_heart_to_find_it),
        downloadable = true,
        from = PlayContext.Favorites,
        onMore = { _, t -> nav.trackMenu(t) },
    )
}

@Composable
fun HistoryScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val tracks by vm.history.collectAsStateWithLifecycle()
    LocalList(
        stringResource(R.string.history), { GeneratedCover(R.drawable.ic_history_line, HistoryColors, 180.dp) }, tracks, vm,
        emptyTitle = stringResource(R.string.nothing_yet), emptyDetail = stringResource(R.string.the_tracks_you_listen_to_will_show),
        actions = { if (tracks.isNotEmpty()) IconBtn(R.drawable.ic_delete_line, stringResource(R.string.clear_history), { vm.clearHistory() }, tint = Ink.Secondary) },
        onMore = { _, t -> nav.trackMenu(t) },
    )
}

/** La musique de l'utilisateur : les fichiers audio des dossiers qu'il a choisis sur son téléphone. */
@Composable
fun LocalFilesScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val tracks by vm.localTracks.collectAsStateWithLifecycle()
    val scanning by vm.scanningFiles.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val hiddenCount by vm.hiddenLocalCount.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf<Track?>(null) }
    val none = settings.localFolders.isEmpty()
    LocalList(
        stringResource(R.string.my_files), { GeneratedCover(R.drawable.ic_phone_line, LocalFilesColors, 180.dp) }, tracks, vm,
        emptyTitle = if (none) stringResource(R.string.your_music_in_unison) else if (scanning) stringResource(R.string.reading_folders) else stringResource(R.string.no_tracks),
        emptyDetail = if (none) stringResource(R.string.choose_the_folders_on_your_phone_where)
        else if (hiddenCount > 0) stringResource(R.string.all_tracks_in_these_folders_have_been)
        else stringResource(R.string.no_audio_files_in_the_chosen_folders),
        onMore = { _, t -> menu = t },
        // Appui long : choisir plusieurs titres, puis « Retirer ».
        onRemoveSelected = { positions -> vm.hideLocal(positions.mapNotNull { tracks.getOrNull(it)?.id }) },
        extra = {
            GlassButton(
                if (none) stringResource(R.string.choose_folders) else stringResource(R.string.folders),
                { nav.settingsPage(SettingsPage.LocalFiles.route) },
                Modifier.padding(bottom = 20.dp),
                icon = if (none) R.drawable.ic_add_line else R.drawable.ic_edit_line,
            )
            if (hiddenCount > 0) {
                GlassButton(
                    stringResource(R.string.show_removed_tracks_again, hiddenCount), { vm.restoreHiddenLocal() },
                    Modifier.padding(bottom = 20.dp), icon = R.drawable.ic_refresh_line,
                )
            }
        },
    )
    menu?.let { track ->
        TrackMenu(track, vm, onDismiss = { menu = null }, removeLabel = stringResource(R.string.remove_from_my_files), onRemove = { vm.hideLocal(listOf(track.id)) })
    }
}

@Composable
fun PlaylistScreen(pid: Long, vm: AppViewModel) {
    val nav = LocalNav.current
    val rows by remember(pid) { vm.playlistTracks(pid) }.collectAsStateWithLifecycle(emptyList())
    val playlist by remember(pid) { vm.playlistRow(pid) }.collectAsStateWithLifecycle(null)
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Pair<Long, Track>?>(null) }
    var blindSetup by remember { mutableStateOf(false) }
    val tracks = rows.map { it.track.toTrack() }
    LocalList(
        playlist?.name ?: stringResource(R.string.playlist),
        {
            val cover = tracks.firstOrNull()?.cover
            if (cover.isNullOrBlank()) GeneratedCover(R.drawable.ic_queue_line, PlaylistColors, 180.dp) else Cover(cover, 180.dp, shape = Radius.Art)
        },
        tracks, vm,
        emptyTitle = stringResource(R.string.empty_playlist), emptyDetail = stringResource(R.string.add_tracks_from_their_menu),
        downloadable = true,
        onRemoveSelected = { positions -> vm.removeFromPlaylist(positions.mapNotNull { rows.getOrNull(it)?.rowId }) },
        from = PlayContext.playlist(pid, playlist?.name ?: stringResource(R.string.playlist), tracks.firstOrNull()?.cover),
        actions = {
            IconBtn(R.drawable.ic_edit_line, stringResource(R.string.rename), { renaming = true }, tint = Ink.Secondary)
            IconBtn(R.drawable.ic_delete_line, stringResource(R.string.delete), { deleting = true }, tint = Ink.Secondary)
        },
        onMore = { i, t -> rows.getOrNull(i)?.let { removing = it.rowId to t } },
        onBlindTest = if (vm.isHost) ({ blindSetup = true }) else null,
    )
    if (blindSetup) BlindSetupSheet(tracks, vm, onDismiss = { blindSetup = false })
    if (renaming) TextPrompt(stringResource(R.string.rename_playlist), stringResource(R.string.playlist_name), initial = playlist?.name.orEmpty(), confirm = stringResource(R.string.rename), onDismiss = { renaming = false }) {
        renaming = false; vm.renamePlaylist(pid, it)
    }
    if (deleting) Confirm(stringResource(R.string.delete_this_playlist), stringResource(R.string.the_tracks_are_still_available), stringResource(R.string.delete), onDismiss = { deleting = false }) {
        deleting = false; vm.deletePlaylist(pid); nav.back()
    }
    removing?.let { (rowId, track) ->
        TrackMenu(track, vm, onDismiss = { removing = null }, removeLabel = stringResource(R.string.remove_from_playlist), onRemove = { vm.removeFromPlaylist(rowId) })
    }
}

/** « Tout télécharger » : icône pleine quand toute la liste est déjà sur le téléphone. */
@Composable
fun DownloadAllButton(tracks: List<Track>, vm: AppViewModel, download: () -> Unit = { vm.download(tracks) }) {
    val status by vm.downloadStatus.collectAsStateWithLifecycle()
    val all = tracks.isNotEmpty() && tracks.all { LocalTrackId.isLocal(it.id) || status[it.id]?.done == true }
    GlassButton(
        null, download,
        icon = if (all) R.drawable.ic_downloaded_fill else R.drawable.ic_download_line,
        tint = if (all) Ink.Accent else Ink.Primary,
        enabled = tracks.isNotEmpty(),
    )
}
