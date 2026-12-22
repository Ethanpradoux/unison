package fr.lulu.unison.ui.screens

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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.pressable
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
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().fadeEdges(), contentPadding = PaddingValues(top = 18.dp, bottom = 32.dp)) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("À suivre", style = Type.Heading, color = Ink.Primary)
                    Text(if (local.isEmpty()) "La file est vide" else "${local.size} titre${if (local.size > 1) "s" else ""}", style = Type.Body, color = Ink.Secondary)
                }
                if (local.isNotEmpty()) IconBtn(R.drawable.ic_delete_line, "Vider la file", { vm.send(Cmd.Clear) }, tint = Ink.Secondary)
            }
        }
        item(key = "auto") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(Radius.Item).background(Ink.Fill)
                    .pressable(scale = 0.99f) { vm.send(Cmd.SetAutoplay(!snap.autoplay)) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(if (snap.autoplay) R.drawable.ic_sparkles_fill else R.drawable.ic_sparkles_line, tint = if (snap.autoplay) Ink.Accent else Ink.Secondary, size = 20.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Radio automatique", style = Type.Row, color = Ink.Primary)
                    Text("Prolonge la file avec des titres proches", style = Type.Caption, color = Ink.Tertiary)
                }
                Toggle(snap.autoplay)
            }
        }
        items(local, key = { it.uid }) { item ->
            ReorderableItem(reorder, key = item.uid) { dragging ->
                QueueRow(
                    item, snap, dragging,
                    onPlay = { vm.send(Cmd.PlayNow(item.uid)) },
                    onRemove = { vm.send(Cmd.Remove(item.uid)) },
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

@Composable
private fun QueueRow(item: QueueItem, snap: SessionSnapshot, dragging: Boolean, onPlay: () -> Unit, onRemove: () -> Unit, handle: Modifier) {
    val by = when {
        item.addedBy == QueueItem.AUTO -> "Radio"
        snap.shared -> snap.member(item.addedBy)?.name
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().height(64.dp).background(if (dragging) Ink.FillStrong else Color.Transparent).pressable(scale = 0.99f, onClick = onPlay).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item.track.cover, 46.dp, shape = Radius.Control)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.track.title, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                DownloadBadge(LocalDownloads.current[item.track.id])
                Text(listOfNotNull(item.track.artist, by).joinToString(" • "), style = Type.Body, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconBtn(R.drawable.ic_close_line, "Retirer", onRemove, size = 40.dp, iconSize = 18.dp, tint = Ink.Tertiary)
        Box(handle.size(44.dp), contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_handle_line, tint = Ink.Tertiary, size = 20.dp) }
    }
}
