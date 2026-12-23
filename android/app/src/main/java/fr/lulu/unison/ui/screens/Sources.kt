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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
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
        Text("D'où vient le son", style = Type.Row, color = Ink.Primary)
        Text(
            if (sources.isEmpty()) "Tout vient de YouTube Music. Ajoute une source pour y lire les titres qu'elle propose."
            else "Chaque titre est demandé à la première source, puis à la suivante si elle ne l'a pas ou ne répond pas. Glisse-les pour changer l'ordre. L'accueil, les artistes, les albums et la radio restent ceux de YouTube Music.",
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
                                contentDescription = "Déplacer ${s.name}"
                                customActions = listOfNotNull(
                                    if (index > 0) CustomAccessibilityAction("Monter") { move(index, index - 1); true } else null,
                                    if (index < sources.lastIndex) CustomAccessibilityAction("Descendre") { move(index, index + 1); true } else null,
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
                    .semantics(mergeDescendants = true) { role = Role.Switch; stateDescription = if (on) "Activé" else "Désactivé" }
                    .pressable(scale = 0.99f) { if (!alone) vm.setFallbackToYouTube(!settings.fallbackToYouTube) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("YouTube Music", style = Type.Row, color = Ink.Primary)
                    Text(
                        when {
                            alone -> "Aucune source activée : tout vient d'ici."
                            on -> "En dernier recours. À plusieurs, tout le monde l'utilise pour rester synchronisé."
                            else -> "Désactivé : un titre absent de tes sources ne se lit pas. À plusieurs, tout le monde l'utilise quand même."
                        },
                        style = Type.Caption, color = Ink.Tertiary,
                    )
                }
                Toggle(on)
            }
        }
        Spacer(Modifier.height(10.dp))
        GlassButton("Ajouter une source", vm::startAddSource, Modifier.fillMaxWidth(), icon = R.drawable.ic_add_line)
    }

    val adding by vm.addSource.collectAsStateWithLifecycle()
    AddSourceDialog(adding, vm)

    removing?.let { s ->
        DialogCard({ removing = null }) {
            Text("Retirer « ${s.name} » ?", style = Type.Heading, color = Ink.Primary)
            Text(
                "Les titres trouvés dans cette source restent dans ta bibliothèque ; ils se liront sur tes autres sources ou sur YouTube Music quand c'est possible.",
                style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GlassButton("Annuler", { removing = null })
                PrimaryButton("Retirer", { vm.removeSource(s.id); removing = null })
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
                    .semantics(mergeDescendants = true) { role = Role.Switch; stateDescription = if (s.enabled) "Activée" else "Désactivée" }
                    .pressable(scale = 0.99f, onClick = onToggle).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(s.name, style = Type.Row, color = if (s.enabled) Ink.Primary else Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(s.version.ifBlank { null }?.let { "v$it" }, hostOf(s.baseUrl)).joinToString(" · "),
                        style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (s.enabled) HealthLine(health) else Text("Désactivée", style = Type.Caption, color = Ink.Tertiary)
                }
                Toggle(s.enabled)
            }
            IconBtn(R.drawable.ic_delete_line, "Retirer ${s.name}", onRemove, size = 40.dp, iconSize = 18.dp, tint = Ink.Tertiary)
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
        null -> "Test en cours…" to Ink.Tertiary
        SourceHealth.Ok -> "En ligne" to Ink.Accent
        is SourceHealth.Unreachable -> "Injoignable : ${h.reason}" to Ink.Secondary
        is SourceHealth.Rejected -> "Refusée : ${h.reason}" to Ink.Danger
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
            Text("Ajouter une source", style = Type.Heading, color = Ink.Primary)
            Text(
                "Adresse du manifest de la source (https://…, ou http://127.0.0.1… pour une app de ce téléphone). Unison lit son manifest et fait une recherche d'essai avant de te demander confirmation.",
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
                GlassButton("Annuler", vm::dismissAddSource)
                PrimaryButton("Vérifier", { vm.inspectSource(value.text) }, enabled = value.text.isNotBlank())
            }
        }
        is AddSourceUi.Checking -> DialogCard(vm::dismissAddSource) {
            Text("Vérification de la source…", style = Type.Heading, color = Ink.Primary)
            Text(hostOf(ui.url.trim()), style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
            Spinner()
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { GlassButton("Annuler", vm::dismissAddSource) }
        }
        is AddSourceUi.Confirm -> DialogCard(vm::dismissAddSource) {
            val c = ui.inspection.config
            val m = ui.inspection.manifest
            val ok = ui.inspection.health == SourceHealth.Ok
            Text("Ajouter « ${c.name} » ?", style = Type.Heading, color = Ink.Primary)
            Column(Modifier.padding(top = 12.dp).heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Fact("Nom", c.name)
                Fact("Identifiant", m.id)
                Fact("Version", c.version.ifBlank { "non indiquée" })
                Fact("Adresse", c.baseUrl)
                Fact("Fonctions", (m.resources.ifEmpty { listOf("search", "stream") }).joinToString(", "))
                Fact("Téléchargements", if (c.allowDownloads) "autorisés" else "non autorisés par la source")
                Fact("Test de santé", when (val h = ui.inspection.health) {
                    SourceHealth.Ok -> "réussi"
                    is SourceHealth.Unreachable -> "échec : ${h.reason}"
                    is SourceHealth.Rejected -> "échec : ${h.reason}"
                }, if (ok) Ink.Accent else Ink.Danger)
                Box(Modifier.padding(top = 12.dp).fillMaxWidth().clip(Radius.Control).background(Ink.Fill).padding(12.dp)) {
                    Text(SOURCE_WARNING, style = Type.Caption, color = Ink.Secondary)
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GlassButton("Annuler", vm::dismissAddSource)
                PrimaryButton("Ajouter", vm::confirmSource, enabled = ok)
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
internal const val SOURCE_WARNING =
    "Unison ne contrôle pas cette source et ne vérifie pas ce qu'elle diffuse. Tu es seul responsable de la légalité " +
        "des contenus que tu écoutes ou télécharges par son intermédiaire, et du respect de ses conditions d'utilisation. " +
        "La source reçoit tes recherches, les titres que tu écoutes et ton adresse IP ; rien d'autre (ni ton nom ni ton profil)."

/** Hôte d'une adresse, pour l'affichage. */
internal fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?')
