package fr.lulu.unison.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.lulu.unison.R
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalDownloads
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.DownloadBadge
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.SWIPE_THRESHOLD
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.components.swipeToAct
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun QueuePage(vm: AppViewModel, snap: SessionSnapshot) {
    val haptics = LocalHapticFeedback.current
    var local by remember(snap.queue) { mutableStateOf(snap.queue) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val a = local.indexOfFirst { it.uid == from.key }
        val b = local.indexOfFirst { it.uid == to.key }
        if (a >= 0 && b >= 0) local = local.toMutableList().apply { add(b, removeAt(a)) }
    }
    var clearing by remember { mutableStateOf(false) }
    if (clearing) Confirm(
        "Vider la file ?", if (local.size > 1) "Les ${local.size} titres à suivre seront retirés." else "Le titre à suivre sera retiré.", "Vider",
        onDismiss = { clearing = false }, onConfirm = { clearing = false; vm.removePending(Cmd.Clear) },
    )
    var menu by remember { mutableStateOf<QueueItem?>(null) }
    menu?.let { item ->
        TrackMenu(item.track, vm, onDismiss = { menu = null }, inPlayer = true, removeLabel = "Retirer de la file", onRemove = { vm.removePending(Cmd.Remove(item.uid)) })
    }
    Column(Modifier.fillMaxSize()) {
        // L'en-tête reste en place : « Radio » et « Vider » sont toujours à portée.
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("À suivre", style = Type.Heading, color = Ink.Primary)
                Text(if (local.isEmpty()) "La file est vide" else "${local.size} titre${if (local.size > 1) "s" else ""}", style = Type.Body, color = Ink.Secondary)
            }
            QueuePill(
                if (snap.autoplay) R.drawable.ic_sparkles_fill else R.drawable.ic_sparkles_line, "Radio", "Radio automatique", on = snap.autoplay,
            ) {
                vm.send(Cmd.SetAutoplay(!snap.autoplay))
                vm.toast(if (snap.autoplay) "Radio automatique désactivée" else "La file se prolongera avec des titres proches")
            }
            if (local.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                QueuePill(R.drawable.ic_delete_line, "Vider", "Vider la file") { clearing = true }
            }
        }
        val undo by vm.undoQueue.collectAsStateWithLifecycle()
        if (undo != null) androidx.compose.material3.TextButton(onClick = vm::undoRemoval) {
            Text("Annuler la suppression", color = Ink.Accent)
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().fadeEdges(top = 0.02f), contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp)) {
            items(local, key = { it.uid }) { item ->
                ReorderableItem(reorder, key = item.uid) { dragging ->
                    QueueRow(
                        item, snap, dragging,
                        onPlay = { vm.send(Cmd.PlayNow(item.uid)) },
                        onMenu = { menu = item },
                        onRemove = { vm.removePending(Cmd.Remove(item.uid)) },
                        handle = Modifier.draggableHandle(
                            onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                            onDragStopped = {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                val to = local.indexOfFirst { it.uid == item.uid }
                                if (to >= 0 && snap.queue.getOrNull(to)?.uid != item.uid) vm.send(Cmd.Move(item.uid, to))
                            },
                        ),
                    )
                }
            }
        }
    }
}

/** Bouton de l'en-tête de la file. [on] : allumé ou éteint, pour un réglage ; null pour une simple action. */
@Composable
private fun QueuePill(@DrawableRes icon: Int, label: String, spoken: String, on: Boolean? = null, onClick: () -> Unit) {
    Row(
        Modifier.clip(Radius.Pill).background(if (on == true) Ink.FillStrong else Ink.Fill)
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                role = if (on == null) Role.Button else Role.Switch
                if (on != null) stateDescription = if (on) "Activée" else "Désactivée"
            }
            .pressable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (on == true) Ink.Accent else Ink.Secondary
        Glyph(icon, tint = tint, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(label, style = Type.Label, color = tint, maxLines = 1)
    }
}

/** Titre à suivre : le toucher le lance, le glisser vers la gauche le retire, l'appui long ouvre son menu. */
@Composable
private fun QueueRow(
    item: QueueItem, snap: SessionSnapshot, dragging: Boolean,
    onPlay: () -> Unit, onMenu: () -> Unit, onRemove: () -> Unit, handle: Modifier,
) {
    val by = when {
        item.addedBy == QueueItem.AUTO -> "Radio"
        snap.shared -> snap.member(item.addedBy)?.name
        else -> null
    }
    val haptics = LocalHapticFeedback.current
    val offset = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD.toPx() }
    Box(Modifier.fillMaxWidth().height(60.dp)) {
        Box(
            Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).graphicsLayer {
                val p = (-offset.value / threshold).coerceIn(0f, 1f)
                alpha = p
                scaleX = 0.6f + 0.4f * p; scaleY = scaleX
            },
        ) { Glyph(R.drawable.ic_delete_line, tint = Ink.Primary, size = 24.dp) }
        Row(
            Modifier.fillMaxSize()
                .swipeToAct(offset, threshold, "Retirer de la file", onRemove, direction = -1)
                .background(if (dragging) Ink.FillStrong else Color.Transparent)
                .pressable(
                    scale = 0.985f,
                    onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onMenu() }, onClick = onPlay,
                ).padding(start = 24.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(item.track.cover, 46.dp, shape = Radius.Control)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.track.title, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DownloadBadge(LocalDownloads.current[item.track.id])
                    Text(listOfNotNull(item.track.artist, by).joinToString(" • "), style = Type.Body, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(handle.size(48.dp), contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_handle_line, tint = Ink.Tertiary, size = 20.dp) }
        }
    }
}
