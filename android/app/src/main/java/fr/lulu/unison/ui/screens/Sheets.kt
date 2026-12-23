package fr.lulu.unison.ui.screens

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.source.SourceTrackId
import fr.lulu.unison.library.DownloadState
import fr.lulu.unison.library.LocalTrackId
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.components.DownloadBadge
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type

/** Feuille qui monte du bas de l'écran. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, expand: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = expand),
        containerColor = Ink.Sheet,
        contentColor = Ink.Primary,
        shape = Radius.Sheet,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.FillStrong))
        },
    ) { Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp), content = content) }
}

@Composable
fun SheetAction(@DrawableRes icon: Int, label: String, tint: Color = Ink.Primary, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(54.dp).pressable(scale = 0.99f, onClick = onClick).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, tint = tint, size = 22.dp)
        Spacer(Modifier.width(16.dp))
        Text(label, style = Type.Row, color = tint, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = Type.Body, color = Ink.Tertiary)
    }
}

/** Menu d'un titre : file d'attente, favoris, playlists, radio, partage. */
@Composable
fun TrackMenu(
    track: Track,
    vm: AppViewModel,
    onDismiss: () -> Unit,
    removeLabel: String? = null,
    onRemove: (() -> Unit)? = null,
    /** Menu du lecteur : ouvre le minuteur de sommeil ; [sleepLabel] : le temps restant s'il tourne. */
    onSleepTimer: (() -> Unit)? = null,
    sleepLabel: String? = null,
    /** Ouvert depuis le lecteur : ce qui sert le plus là passe en premier (retirer de la file, playlist, minuteur). */
    inPlayer: Boolean = false,
) {
    val context = LocalContext.current
    val favorites by vm.favoriteIds.collectAsStateWithLifecycle()
    val downloads by vm.downloadStatus.collectAsStateWithLifecycle()
    val download = downloads[track.id]
    var picking by remember { mutableStateOf(false) }
    val local = LocalTrackId.isLocal(track.id)
    if (picking) { PlaylistPicker(listOf(track), vm, onDismiss = { picking = false; onDismiss() }); return }
    Sheet(onDismiss) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(track.cover, 52.dp, shape = Radius.Control)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(track.title, style = Type.Title, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DownloadBadge(download)
                    Text(track.artist, style = Type.Body, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        // Les actions défilent sur un petit écran.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (inPlayer && removeLabel != null && onRemove != null) {
                SheetAction(R.drawable.ic_delete_line, removeLabel, tint = Ink.Danger) { onRemove(); onDismiss() }
            }
            if (inPlayer) SheetAction(R.drawable.ic_add_line, stringResource(R.string.add_to_a_playlist)) { picking = true }
            if (onSleepTimer != null) SheetAction(R.drawable.ic_time_line, stringResource(R.string.sleep_timer), detail = sleepLabel) { onDismiss(); onSleepTimer() }
            SheetAction(R.drawable.ic_next_fill, stringResource(R.string.play_next)) { vm.playNext(track); onDismiss() }
            SheetAction(R.drawable.ic_queue_line, stringResource(R.string.add_to_queue)) { vm.addToQueue(track); onDismiss() }
            val hidden by vm.hiddenRecommendations.collectAsStateWithLifecycle()
            val excluded = track.id in hidden
            SheetAction(
                if (excluded) R.drawable.ic_eye_line else R.drawable.ic_eye_off_line,
                if (excluded) stringResource(R.string.recommend_this_track_again) else stringResource(R.string.dont_recommend_this_track),
            ) { vm.toggleRecommendation(track.id); onDismiss() }
            val hiddenArtists by vm.hiddenArtists.collectAsStateWithLifecycle()
            val artistKey = Recommend.mainArtist(track)
            if (artistKey.isNotEmpty()) SheetAction(
                R.drawable.ic_user_line,
                if (artistKey in hiddenArtists) stringResource(R.string.recommend_this_artist_again) else stringResource(R.string.dont_recommend_this_artist),
            ) { vm.toggleArtistRecommendation(track); onDismiss() }
            val fav = track.id in favorites
            SheetAction(if (fav) R.drawable.ic_heart_fill else R.drawable.ic_heart_line, if (fav) stringResource(R.string.remove_from_favorites) else stringResource(R.string.add_to_favorites), tint = if (fav) Ink.Accent else Ink.Primary) {
                vm.toggleFavorite(track); onDismiss()
            }
            if (!inPlayer) SheetAction(R.drawable.ic_add_line, stringResource(R.string.add_to_a_playlist)) { picking = true }
            when {
                local -> Unit
                download == null || download.state == DownloadState.FAILED ->
                    SheetAction(R.drawable.ic_download_line, stringResource(R.string.download)) { vm.download(listOf(track)); onDismiss() }
                download.done ->
                    SheetAction(R.drawable.ic_downloaded_fill, stringResource(R.string.delete_download), tint = Ink.Accent) { vm.removeDownload(track.id); onDismiss() }
                else ->
                    SheetAction(R.drawable.ic_close_line, stringResource(R.string.cancel_download), detail = stringResource(R.string.percent, (download.progress * 100).toInt())) { vm.removeDownload(track.id); onDismiss() }
            }
            SheetAction(R.drawable.ic_radio_line, stringResource(R.string.start_this_tracks_radio)) { vm.startRadio(track); onDismiss() }
            SheetAction(R.drawable.ic_share_line, stringResource(R.string.share)) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    // Un titre d'une source importée ou un fichier n'a pas de lien public : on partage son nom seulement.
                    .putExtra(Intent.EXTRA_TEXT, if (local || SourceTrackId.isSource(track.id)) "${track.title} — ${track.artist}" else "${track.title} — ${track.artist}\nhttps://music.youtube.com/watch?v=${track.id}")
                context.startActivity(Intent.createChooser(send, tr(R.string.share_track)))
                onDismiss()
            }
            if (!inPlayer && removeLabel != null && onRemove != null) {
                SheetAction(R.drawable.ic_delete_line, removeLabel, tint = Ink.Danger) { onRemove(); onDismiss() }
            }
        }
    }
}

@Composable
fun PlaylistPicker(tracks: List<Track>, vm: AppViewModel, onDismiss: () -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        TextPrompt(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name), confirm = stringResource(R.string.create), onDismiss = { creating = false }) { name ->
            vm.createPlaylist(name, tracks); creating = false; onDismiss()
        }
        return
    }
    Sheet(onDismiss) {
        Text(stringResource(R.string.add_to_a_playlist), style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp))
        SheetAction(R.drawable.ic_add_line, stringResource(R.string.new_playlist)) { creating = true }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            playlists.forEach { p ->
                SheetAction(R.drawable.ic_queue_line, p.name, detail = "${p.count}") { vm.addToPlaylist(p, tracks); onDismiss() }
            }
        }
    }
}

@Composable
internal fun DialogCard(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(Radius.Panel).background(Ink.Panel).border(0.5.dp, Ink.Hairline, Radius.Panel).padding(22.dp),
            content = content,
        )
    }
}

@Composable
fun TextPrompt(
    title: String,
    hint: String,
    confirm: String,
    initial: String = "",
    /** Saisie d'un nombre : clavier numérique, chiffres seulement (4 au plus). */
    numeric: Boolean = false,
    valid: (String) -> Boolean = { it.isNotEmpty() },
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    DialogCard(onDismiss) {
        Text(title, style = Type.Heading, color = Ink.Primary)
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().height(50.dp).clip(Radius.Control).background(Ink.FillHover).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
            if (value.text.isEmpty()) Text(hint, style = Type.Row, color = Ink.Tertiary)
            BasicTextField(
                value = value,
                onValueChange = { value = if (numeric) it.copy(text = it.text.filter(Char::isDigit).take(4)) else it.copy(text = it.text.take(60)) },
                singleLine = true,
                textStyle = Type.Row.copy(color = Ink.Primary),
                cursorBrush = SolidColor(Ink.Accent),
                keyboardOptions = if (numeric) KeyboardOptions(imeAction = ImeAction.Done, keyboardType = KeyboardType.Number)
                else KeyboardOptions(imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.Sentences),
                keyboardActions = KeyboardActions(onDone = { if (valid(value.text.trim())) onConfirm(value.text.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(requester),
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            GlassButton(stringResource(R.string.cancel), onDismiss)
            PrimaryButton(confirm, { onConfirm(value.text.trim()) }, enabled = valid(value.text.trim()))
        }
    }
}

@Composable
fun Confirm(title: String, detail: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    DialogCard(onDismiss) {
        Text(title, style = Type.Heading, color = Ink.Primary)
        Spacer(Modifier.height(8.dp))
        Text(detail, style = Type.Body, color = Ink.Secondary)
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            GlassButton(stringResource(R.string.cancel), onDismiss)
            PrimaryButton(confirm, onConfirm)
        }
    }
}

/** Message seul, avec un bouton pour le fermer. */
@Composable
fun Alert(title: String, detail: String, onDismiss: () -> Unit) {
    DialogCard(onDismiss) {
        Text(title, style = Type.Heading, color = Ink.Primary)
        Spacer(Modifier.height(8.dp))
        Text(detail, style = Type.Body, color = Ink.Secondary)
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { PrimaryButton(stringResource(R.string.ok), onDismiss) }
    }
}
