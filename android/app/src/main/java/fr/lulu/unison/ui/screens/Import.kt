package fr.lulu.unison.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.importer.ImportEntry
import fr.lulu.unison.importer.ImportReport
import fr.lulu.unison.importer.ImportTarget
import fr.lulu.unison.importer.ImportUi
import fr.lulu.unison.importer.RemoteList
import fr.lulu.unison.importer.RemoteSource
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.Load
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.YouTubeSignIn
import fr.lulu.unison.ui.components.CenterBox
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.TrackRow
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type

/** Types de fichiers proposés par le sélecteur : les exports CSV portent des types variés selon l'appareil. */
private val CsvTypes = arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")

/** Import d'une bibliothèque : compte YouTube, lien d'une playlist, ou fichier CSV ; choix, progression, bilan. */
@Composable
fun ImportScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Importer une bibliothèque", onBack = nav.back)
        ImportFlow(vm, onDone = nav.back) { pickFile -> Intro(vm, onPick = pickFile) }
    }
}

/** L'import lui-même, du choix des playlists au bilan. [idle] : ce qui s'affiche tant que rien n'est commencé. */
@Composable
internal fun ImportFlow(vm: AppViewModel, onDone: () -> Unit, modifier: Modifier = Modifier, idle: @Composable (pickFile: () -> Unit) -> Unit) {
    val state by vm.importState.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::openImport) }
    var manual by remember { mutableStateOf<ImportEntry.Song?>(null) }

    Column(modifier) {
        when (val s = state) {
            ImportUi.Idle -> idle { pick.launch(CsvTypes) }
            ImportUi.Reading -> CenterBox(Modifier.fillMaxSize()) { Spinner() }
            is ImportUi.Choose -> Choose(s, onImport = { lists, favorites -> vm.importLists(s, lists, favorites) }, onCancel = vm::dismissImport)
            is ImportUi.Fetching -> ProgressPanel("Lecture des playlists…", "${s.done} sur ${s.total}", s.done, s.total)
            is ImportUi.Failed -> if (!s.fromFile) Notice(
                "Import impossible", detail = s.message, icon = R.drawable.ic_info_line, action = "Retour", onAction = vm::dismissImport,
            ) else Notice(
                "Import impossible", detail = s.message, icon = R.drawable.ic_info_line,
                action = "Choisir un autre fichier", onAction = { pick.launch(CsvTypes) },
            )
            is ImportUi.Interrupted -> Column {
                Notice(
                    "Import interrompu", detail = "L'import de « ${s.name} » s'est arrêté avant la fin. Les titres déjà retrouvés ne seront pas recherchés à nouveau.",
                    icon = R.drawable.ic_refresh_line, action = "Reprendre", onAction = vm::startImport,
                )
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { GlassButton("Abandonner", vm::cancelImport) }
            }
            is ImportUi.Ready -> Preview(s, onStart = vm::startImport, onCancel = vm::cancelImport)
            is ImportUi.Running -> Progress(s)
            is ImportUi.Finished -> Report(s.name, s.report, onManual = { manual = it }, onRetry = vm::startImport, onDone = { vm.dismissImport(); onDone() })
        }
    }
    manual?.let { entry -> ManualMatch(entry, vm, onDismiss = { manual = null }) }
}

@Composable
private fun Intro(vm: AppViewModel, onPick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Space.Gutter).padding(bottom = LocalBottomInset.current + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ImportCard(R.drawable.ic_music_line, "Importer depuis YouTube Music", "Tes playlists et tes titres aimés, copiés tels quels. Tu choisis lesquels.") {
            YouTubeImportAction(vm) { Text("$MICROG_MISSING Sinon, colle le lien d'une playlist publique ci-dessous.", style = Type.Caption, color = Ink.Tertiary) }
        }
        ImportCard(R.drawable.ic_link_line, "Importer avec un lien", "Une playlist publique YouTube Music ou Deezer, ou un profil Deezer public pour voir toutes ses playlists.") {
            LinkImportAction(vm)
        }
        ImportCard(
            R.drawable.ic_import_line, "Importer un fichier CSV",
            "Pour Spotify, Apple Music et les autres : exporte ta bibliothèque avec TuneMyMusic, Exportify ou Soundiiz, puis choisis le fichier. " +
                "Favoris, playlists et artistes suivis sont repris.",
        ) { GlassButton("Choisir un fichier CSV", onPick, Modifier.fillMaxWidth()) }
    }
}

/** Se connecter à YouTube, puis choisir ses playlists. [missing] : ce qui s'affiche si microG n'est pas installé. */
@Composable
internal fun YouTubeImportAction(vm: AppViewModel, missing: @Composable () -> Unit) {
    val login by vm.youtubeLogin.collectAsStateWithLifecycle()
    val signIn by vm.youtubeSignIn.collectAsStateWithLifecycle()
    val connected by vm.offerYouTubeImport.collectAsStateWithLifecycle()
    val connect = rememberYouTubeSignIn(vm)
    // Connecté depuis cet écran : c'est pour importer, inutile de reposer la question.
    LaunchedEffect(connected) { if (connected) vm.openYouTubeImport() }
    when {
        login != null -> PrimaryButton("Choisir mes playlists", vm::openYouTubeImport, Modifier.fillMaxWidth())
        !vm.microGInstalled() -> missing()
        signIn != YouTubeSignIn.Idle -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Spinner() }
        else -> PrimaryButton("Se connecter avec microG", connect, Modifier.fillMaxWidth())
    }
}

@Composable
internal fun LinkImportAction(vm: AppViewModel) {
    var link by rememberSaveable { mutableStateOf("") }
    val submit = { if (link.isNotBlank()) vm.openImportLink(link) }
    InputField(link, { link = it.take(500) }, "Colle le lien ici", R.drawable.ic_link_line, ImeAction.Go, submit)
    Spacer(Modifier.height(12.dp))
    PrimaryButton("Continuer", submit, Modifier.fillMaxWidth(), enabled = link.isNotBlank())
}

@Composable
private fun ImportCard(icon: Int, title: String, detail: String, action: @Composable () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph(icon, tint = Ink.Accent, size = 24.dp)
            Spacer(Modifier.width(12.dp))
            Text(title, style = Type.Heading, color = Ink.Primary)
        }
        Text(detail, style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
        action()
    }
}

/** Les playlists trouvées, à cocher ; pour une seule, où la mettre. */
@Composable
private fun Choose(s: ImportUi.Choose, onImport: (List<RemoteList>, Boolean) -> Unit, onCancel: () -> Unit) {
    val single = s.lists.singleOrNull()
    // Un compte peut suivre des dizaines de playlists : on part de rien plutôt que de tout importer par mégarde.
    var picked by remember(s) { mutableStateOf(if (single != null) setOf(single.id) else emptySet()) }
    var favorites by remember(s) { mutableStateOf(single?.liked == true) }
    Column(Modifier.fillMaxSize().padding(bottom = LocalBottomInset.current + 12.dp)) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Space.Gutter)) {
            if (single != null) item {
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Cover(single.cover, 64.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(single.title, style = Type.Heading, color = Ink.Primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOf(s.source.label, single.detail).filter { it.isNotBlank() }.joinToString(" · "), style = Type.Body, color = Ink.Secondary)
                        }
                    }
                    Text("Où mettre les titres ?", style = Type.Label, color = Ink.Secondary, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
                    Option("Dans une playlist", "Une playlist du même nom sera complétée", !favorites, Role.RadioButton) { favorites = false }
                    Option("Dans mes favoris", "", favorites, Role.RadioButton) { favorites = true }
                }
            } else {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Que veux-tu importer ?", style = Type.Heading, color = Ink.Primary)
                            Text("Une playlist du même nom sera complétée.", style = Type.Caption, color = Ink.Tertiary)
                        }
                        val all = picked.size == s.lists.size
                        GlassButton(if (all) "Aucune" else "Toutes", { picked = if (all) emptySet() else s.lists.map { it.id }.toSet() })
                    }
                }
                items(s.lists, key = { it.id }) { l ->
                    Option(l.title, if (l.liked) "Vers tes favoris" else l.detail, l.id in picked, Role.Checkbox, l) {
                        picked = if (l.id in picked) picked - l.id else picked + l.id
                    }
                }
            }
            item {
                Text(
                    if (s.source == RemoteSource.DEEZER) "Deezer donne le nom des titres ; chacun est ensuite cherché sur YouTube Music. Tu peux quitter cet écran pendant ce temps."
                    else "Les titres sont copiés tels quels, sans recherche.",
                    style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 14.dp),
                )
            }
        }
        // Toujours visible, même au bout de cent playlists.
        Row(Modifier.padding(start = Space.Gutter, end = Space.Gutter, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Annuler", onCancel)
            PrimaryButton(
                if (single != null || picked.isEmpty()) "Importer" else "Importer (${picked.size})",
                { onImport(s.lists.filter { it.id in picked }, single != null && favorites) },
                Modifier.weight(1f).alpha(if (picked.isEmpty()) 0.4f else 1f), icon = R.drawable.ic_import_line, enabled = picked.isNotEmpty(),
            )
        }
    }
}

@Composable
private fun Option(title: String, detail: String, checked: Boolean, role: Role, list: RemoteList? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().semantics { this.role = role; selected = checked }.pressable(scale = 0.985f, onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (list != null) {
            if (list.liked) Box(Modifier.size(48.dp).clip(Radius.Item).background(Ink.FillStrong), contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_heart_fill, tint = Ink.Accent, size = 22.dp) }
            else Cover(list.cover, 48.dp)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        val shape = if (role == Role.RadioButton) CircleShape else RoundedCornerShape(8.dp)
        Box(Modifier.size(26.dp).clip(shape).background(if (checked) Ink.Accent else Ink.FillStrong), contentAlignment = Alignment.Center) {
            if (checked) Glyph(R.drawable.ic_check_line, tint = Color.White, size = 18.dp)
        }
    }
}

/** Champ d'une ligne, avec son icône et un bouton pour l'effacer. */
@Composable
internal fun InputField(value: String, onChange: (String) -> Unit, hint: String, icon: Int, action: ImeAction, onSubmit: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(50.dp).clip(Radius.Item).background(Ink.FillHover).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, tint = Ink.Secondary, size = 20.dp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, style = Type.Row, color = Ink.Tertiary)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = Type.Row.copy(color = Ink.Primary),
                cursorBrush = SolidColor(Ink.Accent),
                keyboardOptions = KeyboardOptions(imeAction = action),
                keyboardActions = KeyboardActions(onAny = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) IconBtn(R.drawable.ic_close_line, "Effacer", { onChange("") }, size = 42.dp, iconSize = 18.dp, tint = Ink.Secondary)
    }
}

@Composable
private fun Preview(s: ImportUi.Ready, onStart: () -> Unit, onCancel: () -> Unit) {
    val plan = s.plan
    LazyColumn(contentPadding = PaddingValues(start = Space.Gutter, end = Space.Gutter, bottom = LocalBottomInset.current + 24.dp)) {
        item {
            GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
                Text("« ${s.name} »", style = Type.Heading, color = Ink.Primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Voici ce que contient le fichier :", style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                if (plan.favorites > 0) Line(R.drawable.ic_heart_fill, "Favoris", "${plan.favorites}")
                plan.playlists.forEach { (name, n) -> Line(R.drawable.ic_queue_line, name, "$n") }
                if (plan.artists.isNotEmpty()) Line(R.drawable.ic_user_line, "Artistes à suivre", "${plan.artists.size}")
                if (plan.skipped > 0) Line(R.drawable.ic_info_line, "Lignes ignorées", "${plan.skipped}")
                Text(
                    "La recherche prend un peu de temps (quelques recherches à la fois). Tu peux quitter cet écran : l'import continue, et reprend là où il en était si l'app est fermée.",
                    style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 12.dp),
                )
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Annuler", onCancel)
                    PrimaryButton("Importer", onStart, icon = R.drawable.ic_import_line)
                }
            }
        }
    }
}

@Composable
private fun Line(icon: Int, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, tint = Ink.Secondary, size = 18.dp)
        Spacer(Modifier.padding(start = 12.dp))
        Text(label, style = Type.Row, color = Ink.Primary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = Type.Label, color = Ink.Secondary)
    }
}

@Composable
private fun Progress(s: ImportUi.Running) = ProgressPanel(
    if (s.artists) "Recherche des artistes…" else "Recherche des titres…",
    "${s.done} titres sur ${s.total} · ${s.found} retrouvés", s.done, s.total,
)

@Composable
private fun ProgressPanel(title: String, detail: String, done: Int, total: Int) {
    val fraction = if (total > 0) done.toFloat() / total else 0f
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.Gutter)) {
        GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
            Text(title, style = Type.Heading, color = Ink.Primary)
            Text(detail, style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp))
            Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Ink.FillStrong)) {
                Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(6.dp).clip(RoundedCornerShape(50)).background(Color.White))
            }
            Text("Tu peux continuer à utiliser Unison pendant ce temps.", style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun Report(name: String, r: ImportReport, onManual: (ImportEntry.Song) -> Unit, onRetry: () -> Unit, onDone: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(start = Space.Gutter, end = Space.Gutter, bottom = LocalBottomInset.current + 24.dp)) {
        item {
            GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
                Text("Import terminé", style = Type.Heading, color = Ink.Primary)
                Text("« $name »", style = Type.Body, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Line(R.drawable.ic_heart_fill, "Favoris importés", "${r.favorites}")
                r.playlists.forEach { (p, n) -> Line(R.drawable.ic_queue_line, p, "$n") }
                if (r.artists > 0 || r.artistsNotFound.isNotEmpty()) Line(R.drawable.ic_user_line, "Artistes suivis", "${r.artists}")
                Line(R.drawable.ic_search_line, "Non trouvés", "${r.notFound.size}")
                if (r.ignored > 0) Line(R.drawable.ic_info_line, "Ignorés (doublons, lignes vides…)", "${r.ignored}")
                if (r.failed > 0) {
                    Text("${r.failed} recherches ont échoué faute de réseau.", style = Type.Caption, color = Ink.Accent, modifier = Modifier.padding(top = 8.dp))
                }
                if (r.failedLists.isNotEmpty()) {
                    Text("Playlists non lues, à réessayer : " + r.failedLists.joinToString(", "), style = Type.Caption, color = Ink.Accent, modifier = Modifier.padding(top = 8.dp))
                }
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (r.failed > 0) GlassButton("Reprendre", onRetry, icon = R.drawable.ic_refresh_line)
                    PrimaryButton("Terminé", onDone)
                }
            }
        }
        if (r.notFound.isNotEmpty()) {
            item {
                Text("Non trouvés", style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(start = 8.dp, top = 22.dp))
                Text("Touche un titre pour le chercher toi-même.", style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            }
            items(r.notFound, key = { "${it.line}" }) { e ->
                Row(
                    Modifier.fillMaxWidth().height(60.dp).pressable(scale = 0.99f) { onManual(e) }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOf(e.artist, (e.target as? ImportTarget.Playlist)?.name ?: "Favoris").filter { it.isNotBlank() }.joinToString(" · "),
                            style = Type.Body, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Glyph(R.drawable.ic_search_line, tint = Ink.Secondary, size = 20.dp)
                }
            }
        }
        if (r.artistsNotFound.isNotEmpty()) item {
            Text("Artistes non trouvés : " + r.artistsNotFound.joinToString(", "), style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(8.dp))
        }
    }
}

/** Recherche manuelle d'un titre que l'import n'a pas retrouvé. */
@Composable
private fun ManualMatch(entry: ImportEntry.Song, vm: AppViewModel, onDismiss: () -> Unit) {
    // Recherche proposée : titre et artiste du fichier ; on peut la réécrire si elle ne donne rien de bon.
    var input by remember(entry) { mutableStateOf(entry.query) }
    var submitted by remember(entry) { mutableStateOf<String?>(null) }
    var attempt by remember(entry) { mutableIntStateOf(0) }
    val results by produceState<Load<List<Track>>>(Load.Loading, entry, submitted, attempt) {
        value = Load.Loading
        value = vm.importCandidates(entry, submitted)?.let { Load.Ready(it) } ?: Load.Failed("Recherche impossible, vérifie ta connexion.")
    }
    val submit = { if (input.isNotBlank()) { submitted = input.trim(); attempt++ } }
    Sheet(onDismiss, expand = true) {
        Text(entry.title, style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(horizontal = 22.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "Choisis la bonne version pour « ${(entry.target as? ImportTarget.Playlist)?.name ?: "Favoris"} »",
            style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp),
        )
        InputField(input, { input = it.take(120) }, "Titre, artiste…", R.drawable.ic_search_line, ImeAction.Search, submit, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            when (val r = results) {
                Load.Loading -> CenterBox { Spinner() }
                is Load.Failed -> Notice("Recherche impossible", detail = r.message, icon = R.drawable.ic_wifi_line, action = "Réessayer", onAction = { attempt++ })
                is Load.Ready -> if (r.value.isEmpty()) Notice("Aucun résultat", detail = "Essaie avec d'autres mots.", icon = R.drawable.ic_search_line)
                else r.value.forEach { t -> TrackRow(t, onClick = { vm.resolveImport(entry, t); onDismiss() }) }
            }
        }
    }
}
