package fr.lulu.unison.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.source.SourceHealth
import fr.lulu.unison.source.SourcePolicy
import fr.lulu.unison.ui.AddSourceUi
import fr.lulu.unison.ui.components.Chip
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.theme.Radius
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import fr.lulu.unison.ui.components.Glyph
import sh.calvin.reorderable.ReorderableColumn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.lulu.unison.R
import fr.lulu.unison.source.SourceConfig
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Type

/**
 * Sources importées, dans l'ordre où elles sont interrogées, puis YouTube Music en dernier recours.
 * Le catalogue (accueil, artistes, albums, radio) reste toujours celui de YouTube Music.
 */
@Composable
fun SourcesPanel(vm: AppViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val health by vm.sourceHealth.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    var removing by remember { mutableStateOf<SourceConfig?>(null) }
    LaunchedEffect(sources.size) { vm.refreshSourceHealth() }
    fun move(from: Int, to: Int) = vm.reorderSources(sources.map { it.id }.toMutableList().apply { add(to, removeAt(from)) })

    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Text(stringResource(R.string.where_the_sound_comes_from), style = Type.Row, color = Ink.Primary)
        Text(
            if (sources.isEmpty()) stringResource(R.string.everything_comes_from_youtube_music_add)
            else stringResource(R.string.each_track_is_requested_from_the_first),
            style = Type.Caption, color = Ink.Tertiary,
        )
        Spacer(Modifier.height(8.dp))
        ReorderableColumn(
            list = sources,
            onSettle = { from, to -> haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); move(from, to) },
            modifier = Modifier.fillMaxWidth(),
        ) { index, s, dragging ->
            key(s.id) {
                ReorderableItem {
                    SourceRow(
                        s, health[s.id], dragging,
                        onToggle = { vm.setSourceEnabled(s.id, !s.enabled) },
                        onRemove = { removing = s },
                        onQuality = { vm.setSourceQuality(s.id, it) },
                        handle = if (sources.size < 2) null else Modifier
                            .draggableHandle(onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) })
                            .semantics {
                                contentDescription = tr(R.string.move, s.name)
                                customActions = listOfNotNull(
                                    if (index > 0) CustomAccessibilityAction(tr(R.string.move_up)) { move(index, index - 1); true } else null,
                                    if (index < sources.lastIndex) CustomAccessibilityAction(tr(R.string.move_down)) { move(index, index + 1); true } else null,
                                )
                            },
                    )
                }
            }
        }
        if (sources.isNotEmpty()) {
            // Sans source activée, YouTube Music sert toujours : il n'y a rien d'autre.
            val alone = sources.none { it.enabled }
            val on = settings.fallbackToYouTube || alone
            Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
            Row(
                Modifier.fillMaxWidth()
                    .semantics(mergeDescendants = true) { role = Role.Switch; stateDescription = if (on) tr(R.string.state_on) else tr(R.string.state_off) }
                    .pressable(scale = 0.99f) { if (!alone) vm.setFallbackToYouTube(!settings.fallbackToYouTube) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("YouTube Music", style = Type.Row, color = Ink.Primary)
                    Text(
                        when {
                            alone -> stringResource(R.string.no_source_turned_on_everything_comes)
                            on -> stringResource(R.string.as_a_last_resort_in_a_group)
                            else -> stringResource(R.string.off_a_track_missing_from_your_sources)
                        },
                        style = Type.Caption, color = Ink.Tertiary,
                    )
                }
                Toggle(on)
            }
        }
        Spacer(Modifier.height(10.dp))
        GlassButton(stringResource(R.string.add_a_source), vm::startAddSource, Modifier.fillMaxWidth(), icon = R.drawable.ic_add_line)
    }

    val adding by vm.addSource.collectAsStateWithLifecycle()
    AddSourceDialog(adding, vm)

    removing?.let { s ->
        DialogCard({ removing = null }) {
            Text(stringResource(R.string.remove_source_question, s.name), style = Type.Heading, color = Ink.Primary)
            Text(
                stringResource(R.string.tracks_found_in_this_source_stay_in),
                style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GlassButton(stringResource(R.string.cancel), { removing = null })
                PrimaryButton(stringResource(R.string.remove), { vm.removeSource(s.id); removing = null })
            }
        }
    }
}

/** Une source importée : poignée pour la déplacer (null s'il n'y en a qu'une), état, interrupteur, retrait, et ses qualités. */
@Composable
private fun SourceRow(
    s: SourceConfig, health: SourceHealth?, dragging: Boolean,
    onToggle: () -> Unit, onRemove: () -> Unit, onQuality: (String) -> Unit, handle: Modifier?,
) {
    Column(Modifier.fillMaxWidth().clip(Radius.Control).background(if (dragging) Ink.FillStrong else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (handle != null) Box(handle.size(40.dp), contentAlignment = Alignment.CenterStart) { Glyph(R.drawable.ic_handle_line, tint = Ink.Tertiary, size = 20.dp) }
            Row(
                Modifier.weight(1f)
                    .semantics(mergeDescendants = true) { role = Role.Switch; stateDescription = if (s.enabled) tr(R.string.state_on_feminine) else tr(R.string.state_off_feminine) }
                    .pressable(scale = 0.99f, onClick = onToggle).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(s.name, style = Type.Row, color = if (s.enabled) Ink.Primary else Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(s.version.ifBlank { null }?.let { "v$it" }, hostOf(s.baseUrl)).joinToString(" · "),
                        style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (s.enabled) HealthLine(health) else Text(stringResource(R.string.state_off_feminine), style = Type.Caption, color = Ink.Tertiary)
                }
                Toggle(s.enabled)
            }
            IconBtn(R.drawable.ic_delete_line, stringResource(R.string.remove_source_description, s.name), onRemove, size = 40.dp, iconSize = 18.dp, tint = Ink.Tertiary)
        }
        if (s.enabled && s.qualityOptions.size > 1) {
            val picked = s.pickedQuality ?: s.defaults["quality"]
            FlowRow(
                Modifier.padding(start = if (handle != null) 40.dp else 0.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                s.qualityOptions.forEach { o -> Chip(o.label, picked == o.value, onClick = { onQuality(o.value) }) }
            }
        }
    }
}

/** État d'une source importée sous son nom. */
@Composable
private fun HealthLine(h: SourceHealth?) {
    val (text, color) = when (h) {
        null -> stringResource(R.string.testing) to Ink.Tertiary
        SourceHealth.Ok -> stringResource(R.string.online) to Ink.Accent
        is SourceHealth.Unreachable -> stringResource(R.string.unreachable_because, h.reason) to Ink.Secondary
        is SourceHealth.Rejected -> stringResource(R.string.refused_because, h.reason) to Ink.Danger
    }
    Text(text, style = Type.Caption, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Ajout d'une source : adresse, vérification (manifest et test de santé), puis confirmation explicite. */
@Composable
private fun AddSourceDialog(ui: AddSourceUi, vm: AppViewModel) {
    when (ui) {
        AddSourceUi.Idle -> Unit
        is AddSourceUi.Entering -> DialogCard(vm::dismissAddSource) {
            var value by remember(ui) { mutableStateOf(TextFieldValue(ui.url, TextRange(ui.url.length))) }
            val requester = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
            Text(stringResource(R.string.add_a_source), style = Type.Heading, color = Ink.Primary)
            Text(
                stringResource(R.string.address_of_the_sources_manifest_https),
                style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(50.dp).clip(Radius.Control).background(Ink.FillHover).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                if (value.text.isEmpty()) Text("https://…", style = Type.Row, color = Ink.Tertiary)
                BasicTextField(
                    value = value,
                    onValueChange = { value = it.copy(text = it.text.take(SourcePolicy.MAX_URL)) },
                    singleLine = true,
                    textStyle = Type.Row.copy(color = Ink.Primary),
                    cursorBrush = SolidColor(Ink.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { if (value.text.isNotBlank()) vm.inspectSource(value.text) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(requester),
                )
            }
            ui.error?.let { Text(it, style = Type.Caption, color = Ink.Danger, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GlassButton(stringResource(R.string.cancel), vm::dismissAddSource)
                PrimaryButton(stringResource(R.string.check), { vm.inspectSource(value.text) }, enabled = value.text.isNotBlank())
            }
        }
        is AddSourceUi.Checking -> DialogCard(vm::dismissAddSource) {
            Text(stringResource(R.string.checking_the_source), style = Type.Heading, color = Ink.Primary)
            Text(hostOf(ui.url.trim()), style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
            Spinner()
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { GlassButton(stringResource(R.string.cancel), vm::dismissAddSource) }
        }
        is AddSourceUi.Confirm -> DialogCard(vm::dismissAddSource) {
            val c = ui.inspection.config
            val m = ui.inspection.manifest
            val ok = ui.inspection.health == SourceHealth.Ok
            Text(stringResource(R.string.add_source_question, c.name), style = Type.Heading, color = Ink.Primary)
            Column(Modifier.padding(top = 12.dp).heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Fact(stringResource(R.string.name), c.name)
                Fact(stringResource(R.string.identifier), m.id)
                Fact(stringResource(R.string.version), c.version.ifBlank { stringResource(R.string.not_specified) })
                Fact(stringResource(R.string.address), c.baseUrl)
                Fact(stringResource(R.string.features), (m.resources.ifEmpty { listOf("search", "stream") }).joinToString(", "))
                Fact(stringResource(R.string.download_channel), if (c.allowDownloads) stringResource(R.string.allowed) else stringResource(R.string.not_allowed_by_the_source))
                Fact(stringResource(R.string.health_check), when (val h = ui.inspection.health) {
                    SourceHealth.Ok -> stringResource(R.string.passed)
                    is SourceHealth.Unreachable -> stringResource(R.string.failed, h.reason)
                    is SourceHealth.Rejected -> stringResource(R.string.failed, h.reason)
                }, if (ok) Ink.Accent else Ink.Danger)
                Box(Modifier.padding(top = 12.dp).fillMaxWidth().clip(Radius.Control).background(Ink.Fill).padding(12.dp)) {
                    Text(SOURCE_WARNING, style = Type.Caption, color = Ink.Secondary)
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GlassButton(stringResource(R.string.cancel), vm::dismissAddSource)
                PrimaryButton(stringResource(R.string.add), vm::confirmSource, enabled = ok)
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String, color: Color = Ink.Primary) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.width(112.dp))
        Text(value, style = Type.Caption, color = color, modifier = Modifier.weight(1f))
    }
}

/** Avertissement montré avant d'ajouter une source. */
internal val SOURCE_WARNING get() =
    tr(R.string.source_warning)

/** Hôte d'une adresse, pour l'affichage. */
internal fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?')
