package fr.lulu.unison.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.update.GITHUB_RELEASES
import fr.lulu.unison.importer.ImportUi
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.R
import fr.lulu.unison.data.AvatarColors
import fr.lulu.unison.onboarding.Onboarding
import fr.lulu.unison.onboarding.OnboardingFlow
import fr.lulu.unison.onboarding.OnboardingStep
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.Load
import fr.lulu.unison.ui.OnboardingViewModel
import fr.lulu.unison.ui.components.Avatar
import fr.lulu.unison.ui.components.CenterBox
import fr.lulu.unison.ui.components.Chip
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Motion
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.MicroGState
import fr.lulu.unison.youtube.Quality
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Night = listOf(Color(0xFF2B1650), Color(0xFF0B0912), Color(0xFF5A2A86))

/** Largeur maximale du contenu : sur tablette, il reste groupé au centre. */
private val ContentWidth = 520.dp

/** La présentation de l'app, par-dessus tout le reste : bienvenue, profil, artistes, premier mix. */
@Composable
fun OnboardingScreen(flow: OnboardingFlow, onb: OnboardingViewModel, vm: AppViewModel) {
    val step by onb.step.collectAsStateWithLifecycle()
    val reduce = LocalReduceMotion.current
    var account by rememberSaveable { mutableStateOf(false) }
    var from by rememberSaveable { mutableStateOf<ImportFrom?>(null) }
    val importing by vm.importState.collectAsStateWithLifecycle()
    BackHandler { if (account) account = false else onb.back() }

    // Les touches ne traversent pas jusqu'à l'accueil, dessous.
    Box(Modifier.fillMaxSize().background(Ink.Canvas).pointerInput(Unit) {}) {
        AuroraBackground(Night)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (step !in listOf(OnboardingStep.WELCOME, OnboardingStep.FOSS, OnboardingStep.UPDATES, OnboardingStep.DONE)) {
                // Dans l'étape d'une source, on revient au choix des sources.
                val inSource = step == OnboardingStep.IMPORT && from != null && importing == ImportUi.Idle
                StepBar(flow, step, if (inSource) "Retour" else "Passer") { if (inSource) from = null else onb.skip() }
            }
            AnimatedContent(
                step to account,
                Modifier.weight(1f).widthIn(max = ContentWidth).fillMaxWidth(),
                transitionSpec = {
                    val way = if (targetState.first > initialState.first || targetState.second) 1 else -1
                    if (reduce) EnterTransition.None togetherWith ExitTransition.None
                    else (fadeIn(tween(Motion.Slow)) + slideInHorizontally(tween(Motion.Slow, easing = Motion.Ease)) { way * it / 5 }) togetherWith
                        (fadeOut(tween(Motion.Fast)) + slideOutHorizontally(tween(Motion.Page)) { -way * it / 8 })
                },
                label = "étape",
            ) { (shown, signingIn) ->
                when (shown) {
                    OnboardingStep.WELCOME -> if (signingIn) AccountStep(vm, onBack = { account = false }, onSignedIn = { account = false; onb.signedIn() })
                    else WelcomeStep(vm, flow.returning, onStart = onb::next, onAccount = { account = true })
                    OnboardingStep.FOSS -> FossStep(onb::next)
                    OnboardingStep.UPDATES -> UpdatesStep(vm, onb::next)
                    OnboardingStep.PROFILE -> ProfileStep(vm, onb::next)
                    OnboardingStep.PLAYER -> PlayerStep(vm, onb, last = flow.steps(BuildConfig.FOSS).last() == OnboardingStep.PLAYER)
                    OnboardingStep.IMPORT -> ImportStep(vm, from, onFrom = { from = it }, onb::next)
                    OnboardingStep.ARTISTS -> ArtistsStep(vm, onb)
                    OnboardingStep.DONE -> DoneStep(vm, onb)
                }
            }
        }
    }
}

@Composable
private fun StepBar(flow: OnboardingFlow, step: OnboardingStep, action: String, onAction: () -> Unit) {
    val steps = flow.steps(BuildConfig.FOSS)
    val index = steps.indexOf(step) + 1
    val progress by animateFloatAsState(index.toFloat() / steps.size, tween(if (LocalReduceMotion.current) 0 else Motion.Slow), label = "avancement")
    Row(
        Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(start = Space.Gutter, end = 6.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UnisonRings(Modifier.width(42.dp).aspectRatio(RINGS_RATIO))
        Box(
            Modifier.weight(1f).padding(horizontal = 14.dp).height(4.dp).clip(Radius.Pill).background(Ink.FillStrong)
                .semantics { contentDescription = "Étape $index sur ${steps.size}" },
        ) { Box(Modifier.fillMaxWidth(progress).height(4.dp).clip(Radius.Pill).background(Ink.Accent)) }
        TextButton(action, onAction)
    }
}

@Composable
internal fun TextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.height(48.dp).clip(Radius.Control).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Type.Label, color = Ink.Secondary)
    }
}

@Composable
private fun Heading(title: String, detail: String, centered: Boolean = false) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    Text(title, style = Type.Hero, color = Ink.Primary, textAlign = align, modifier = Modifier.fillMaxWidth())
    Text(detail, style = Type.Row, color = Ink.Secondary, textAlign = align, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
}

private const val SETTLE_FRAMES = 6
private const val SETTLE_MAX_MS = 1_500L

/** Horloge d'une animation d'entrée, de 0 à 1 ; déjà au bout si on revient sur l'écran ou sans animations. */
@Composable
private fun rememberEntrance(durationMs: Int): Animatable<Float, *> {
    val reduce = LocalReduceMotion.current
    var played by rememberSaveable { mutableStateOf(false) }
    val clock = remember { Animatable(if (reduce || played) 1f else 0f) }
    LaunchedEffect(Unit) {
        played = true
        // Les premières images de l'app sont lentes à dessiner : on attend qu'elles s'enchaînent, sinon le début sauterait.
        if (clock.value < 1f) withTimeoutOrNull(SETTLE_MAX_MS) {
            var smooth = 0
            var last = withFrameMillis { it }
            while (smooth < SETTLE_FRAMES) {
                val now = withFrameMillis { it }
                smooth = if (now - last < 50) smooth + 1 else 0
                last = now
            }
        }
        if (clock.value < 1f) clock.animateTo(1f, tween(durationMs, easing = LinearEasing))
    }
    return clock
}

/** Monte et apparaît entre [from] et [to] de l'horloge. */
private fun Modifier.rise(clock: () -> Float, from: Float, to: Float) = graphicsLayer {
    val p = Motion.Ease.transform(stage(clock(), from, to))
    alpha = p
    translationY = (1f - p) * 24.dp.toPx()
}

// --- Bienvenue ---

@Composable
private fun WelcomeStep(vm: AppViewModel, returning: Boolean, onStart: () -> Unit, onAccount: () -> Unit) {
    val session by vm.account.session.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val clock = rememberEntrance(RINGS_MS)
    val scope = rememberCoroutineScope()
    // Un toucher termine l'animation.
    Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { awaitPointerEvent(); scope.launch { clock.snapTo(1f) } } }) {
        Sparkles(count = 18)
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
                UnisonRings(Modifier.width(230.dp).aspectRatio(RINGS_RATIO)) { clock.value }
                Spacer(Modifier.height(36.dp))
                Column(Modifier.rise({ clock.value }, 0.45f, 0.75f)) {
                    if (returning) Heading(Onboarding.backTitle(profile?.name.orEmpty(), Build.MODEL), "Du nouveau : choisis l'allure de ton lecteur.", centered = true)
                    else Heading("Bienvenue sur Unison", "Ta musique, seul ou à plusieurs.", centered = true)
                }
            }
            Column(Modifier.rise({ clock.value }, 0.62f, 0.95f).padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                PrimaryButton("Commencer", onStart, Modifier.fillMaxWidth())
                if (!BuildConfig.FOSS && session == null && !returning) TextButton("J'ai déjà un compte Unison", onAccount, Modifier.padding(top = 4.dp)) else Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun AccountStep(vm: AppViewModel, onBack: () -> Unit, onSignedIn: () -> Unit) {
    val session by vm.account.session.collectAsStateWithLifecycle()
    LaunchedEffect(session != null) { if (session != null) onSignedIn() }
    Column(Modifier.fillMaxSize()) {
        TopBar("Compte Unison", onBack = onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.Gutter).padding(bottom = 24.dp)) { UnisonAccountPanel(vm) }
    }
}

// --- Version FOSS ---

@Composable
private fun FossStep(onNext: () -> Unit) {
    val browser = LocalUriHandler.current
    Column(Modifier.fillMaxSize().padding(horizontal = Space.Gutter)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(32.dp))
            Heading("Tu as la version FOSS", "Sans aucune bibliothèque propriétaire.")
            Spacer(Modifier.height(20.dp))
            FossPoint("Pas de compte, pas de serveur Unison", "Ta bibliothèque reste sur ton téléphone. La musique, les paroles et les imports passent par des services en ligne.")
            FossPoint("Pas de Nearby", "La synchro avec Nearby ne fonctionnera pas.")
            FossPoint("Pas de compte Unison", "La synchro entre appareils n'est pas disponible, et la sauvegarde de ta bibliothèque avec un compte Unison ne fonctionnera pas non plus.")
        }
        Text(
            "Tu as besoin de ces fonctionnalités ? Sinon, passe à la suite.", style = Type.Body, color = Ink.Secondary,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        )
        GlassButton("Télécharger la version GitHub", { runCatching { browser.openUri(GITHUB_RELEASES) } }, Modifier.fillMaxWidth())
        PrimaryButton("Passer à la suite", onNext, Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

@Composable
private fun FossPoint(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(Radius.Panel).background(Ink.FillHover).padding(16.dp)) {
        Text(title, style = Type.Heading, color = Ink.Primary)
        Text(detail, style = Type.Body, color = Ink.Secondary)
    }
}

/** L'accord demandé par F-Droid : rien n'est coché d'avance, et refuser se fait aussi facilement qu'accepter. */
@Composable
private fun UpdatesStep(vm: AppViewModel, onNext: () -> Unit) {
    val choose = { on: Boolean -> vm.setAutoUpdate(on); onNext() }
    Column(Modifier.fillMaxSize().padding(horizontal = Space.Gutter)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(32.dp))
            Heading("Mises à jour automatiques ?", "Unison peut chercher les nouvelles versions sur GitHub et te proposer de les installer.")
            Spacer(Modifier.height(20.dp))
            FossPoint("À savoir", "Ces mises à jour ne passent pas par les vérifications de F-Droid. Tu pourras changer d'avis dans les réglages, page À propos.")
        }
        GlassButton("Activer", { choose(true) }, Modifier.fillMaxWidth())
        GlassButton("Ne pas activer", { choose(false) }, Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

// --- Profil ---

@Composable
private fun ProfileStep(vm: AppViewModel, onNext: () -> Unit) {
    val profile by vm.profile.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val p = profile ?: return
    var name by rememberSaveable { mutableStateOf(p.name) }
    var color by rememberSaveable { mutableIntStateOf(p.color) }
    val done = { vm.saveProfile(name.ifBlank { p.name }, color); onNext() }
    Column(Modifier.fillMaxSize().padding(horizontal = Space.Gutter)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(12.dp))
            Avatar(name, color, size = 92.dp)
            Spacer(Modifier.height(16.dp))
            Heading("C'est toi ?", "Tes amis verront ce nom en écoutant avec toi.", centered = true)
            FieldLabel("Ton nom")
            InputField(name, { name = it.take(24) }, "Nom affiché", R.drawable.ic_user_line, ImeAction.Done, onSubmit = done)
            FieldLabel("Ta couleur")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AvatarColors.forEachIndexed { i, c ->
                    Box(
                        Modifier.weight(1f, fill = false).padding(2.dp).size(36.dp).clip(CircleShape).background(Color(c))
                            .then(if (c == color) Modifier.border(3.dp, Ink.Canvas, CircleShape).border(1.5.dp, Color.White, CircleShape) else Modifier)
                            .semantics { role = Role.RadioButton; selected = c == color; contentDescription = "Couleur ${i + 1}" }
                            .pressable { color = c },
                    )
                }
            }
            FieldLabel("Qualité du son")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Quality.entries.forEach { q -> Chip(q.label, settings.quality == q, onClick = { vm.setQuality(q) }) }
            }
            Spacer(Modifier.height(16.dp))
        }
        PrimaryButton("Continuer", done, Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

// --- Lecteur ---

/** Pochette plein écran ou centrée. « Passer » garde le réglage actuel. */
@Composable
private fun PlayerStep(vm: AppViewModel, onb: OnboardingViewModel, last: Boolean) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val picked by onb.fullCover.collectAsStateWithLifecycle()
    val full = picked ?: settings.fullCover
    Column(Modifier.fillMaxSize().padding(horizontal = Space.Gutter)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Heading("Ton lecteur", "Comment veux-tu voir les pochettes ?")
            PlayerCoverChoice(full, onPick = onb::pickCover, Modifier.padding(top = 24.dp))
            Text(
                "Tu pourras changer d'avis dans les réglages, page Apparence.", style = Type.Body, color = Ink.Tertiary,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
        PrimaryButton(if (last) "C'est parti" else "Continuer", { vm.setFullCover(full); onb.next() }, Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

@Composable
private fun FieldLabel(text: String) =
    Text(text, style = Type.Label, color = Ink.Secondary, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 24.dp, bottom = 10.dp))

// --- Import ---

private enum class ImportFrom { YOUTUBE, LINK, FILE }

/** Reprendre ses playlists : une source, puis l'écran d'import habituel. Rien n'oblige à attendre la fin. */
@Composable
private fun ImportStep(vm: AppViewModel, from: ImportFrom?, onFrom: (ImportFrom?) -> Unit, onNext: () -> Unit) {
    val state by vm.importState.collectAsStateWithLifecycle()
    val running = state is ImportUi.Fetching || state is ImportUi.Running
    // Retour : d'abord quitter ce qui est commencé, puis la source, puis l'écran. Un import lancé n'est pas arrêté.
    BackHandler(!running && state != ImportUi.Reading && (state != ImportUi.Idle || from != null)) {
        when (state) {
            ImportUi.Idle -> onFrom(null)
            is ImportUi.Ready -> vm.cancelImport()
            is ImportUi.Interrupted -> onNext()
            else -> vm.dismissImport()
        }
    }
    CompositionLocalProvider(LocalBottomInset provides 0.dp) {
        Column(Modifier.fillMaxSize()) {
            ImportFlow(vm, onDone = { onFrom(null); onNext() }, Modifier.weight(1f)) { pickFile ->
                when (from) {
                    null -> Sources(onPick = onFrom, onNext)
                    ImportFrom.YOUTUBE -> YouTubeStep(vm, onUseLink = { onFrom(ImportFrom.LINK) })
                    ImportFrom.LINK -> LinkStep(vm)
                    ImportFrom.FILE -> SourceStep(
                        "Importer un fichier", "Pour Spotify, Apple Music et les autres.",
                        buttons = { PrimaryButton("Choisir le fichier", pickFile, Modifier.fillMaxWidth()) },
                    ) {
                        ConnectStep(1, "Exporter ta bibliothèque", "Avec TuneMyMusic, Exportify ou Soundiiz", done = false, now = true)
                        ConnectStep(2, "Choisir le fichier CSV", "Favoris, playlists et artistes sont repris", done = false, now = true)
                    }
                }
            }
            if (running) PrimaryButton("Continuer pendant l'import", onNext, Modifier.fillMaxWidth().padding(horizontal = Space.Gutter, vertical = 12.dp))
        }
    }
}

@Composable
private fun Sources(onPick: (ImportFrom) -> Unit, onNext: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = Space.Gutter)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Heading("Tu as déjà des playlists ?", "Unison les reprend, et tu choisis lesquelles.")
            Spacer(Modifier.height(20.dp))
            SourceCard(R.drawable.ic_music_line, Color(0xFFE5344A), "YouTube Music", "Playlists et titres aimés de ton compte") { onPick(ImportFrom.YOUTUBE) }
            SourceCard(R.drawable.ic_link_line, Color(0xFF7A4BE0), "Un lien", "Playlist YouTube Music ou Deezer") { onPick(ImportFrom.LINK) }
            SourceCard(R.drawable.ic_import_line, Color(0xFF2F7FD8), "Un fichier CSV", "Spotify, Apple Music et les autres") { onPick(ImportFrom.FILE) }
        }
        GlassButton("Continuer sans importer", onNext, Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

@Composable
private fun SourceCard(icon: Int, tint: Color, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).pressable(scale = 0.98f, onClick = onClick).clip(Radius.Panel).background(Ink.FillHover).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(Radius.Item).background(tint), contentAlignment = Alignment.Center) { Glyph(icon, tint = Color.White, size = 24.dp) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = Type.Heading, color = Ink.Primary)
            Text(detail, style = Type.Body, color = Ink.Secondary)
        }
        Glyph(R.drawable.ic_right_line, tint = Ink.Tertiary, size = 20.dp)
    }
}

@Composable
private fun YouTubeStep(vm: AppViewModel, onUseLink: () -> Unit) {
    val login by vm.youtubeLogin.collectAsStateWithLifecycle()
    val microG by vm.microG.state.collectAsStateWithLifecycle()
    ImportOnceSignedIn(vm)
    SourceStep(
        "Connecter YouTube Music",
        when {
            login != null -> "Ton compte est connecté. Choisis ce que tu veux importer."
            microG == MicroGState.Installed -> "microG RE est prêt. Il ne reste que ton compte."
            else -> "Il te manque une petite app gratuite, microG RE. Elle gère la connexion à Google."
        },
        buttons = {
            if (login != null) PrimaryButton("Choisir mes playlists", vm::openYouTubeImport, Modifier.fillMaxWidth())
            else ConnectButtons(vm, onUseLink)
        },
    ) { ConnectSteps(vm, thenPlaylists = true) }
}

@Composable
private fun LinkStep(vm: AppViewModel) {
    var link by rememberSaveable { mutableStateOf("") }
    val submit = { if (link.isNotBlank()) vm.openImportLink(link) }
    SourceStep(
        "Colle ton lien", "Une playlist publique YouTube Music ou Deezer, ou un profil Deezer public.",
        buttons = { PrimaryButton("Continuer", submit, Modifier.fillMaxWidth(), enabled = link.isNotBlank()) },
    ) { InputField(link, { link = it.take(500) }, "Colle le lien ici", R.drawable.ic_link_line, ImeAction.Go, submit) }
}

/** L'étape d'une source : son contenu défile, ses boutons restent en bas. */
@Composable
private fun SourceStep(title: String, detail: String, buttons: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = Space.Gutter)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Heading(title, detail)
            Spacer(Modifier.height(18.dp))
            content()
        }
        Column(Modifier.padding(vertical = 12.dp)) { buttons() }
    }
}

/** L'import continue pendant qu'on choisit ses artistes. */
@Composable
private fun ImportLine(state: ImportUi) {
    val (text, fraction) = when (state) {
        is ImportUi.Fetching -> "Import en cours · ${state.done} playlist${if (state.done > 1) "s" else ""} sur ${state.total}" to state.done.toFloat() / state.total.coerceAtLeast(1)
        is ImportUi.Running -> "Import en cours · ${state.done} titres sur ${state.total}" to state.done.toFloat() / state.total.coerceAtLeast(1)
        else -> return
    }
    Text(text, style = Type.Caption, color = Ink.Secondary, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    Box(Modifier.fillMaxWidth().height(3.dp).clip(Radius.Pill).background(Ink.FillStrong)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(3.dp).clip(Radius.Pill).background(Ink.Accent))
    }
}

// --- Artistes ---

@Composable
private fun ArtistsStep(vm: AppViewModel, onb: OnboardingViewModel) {
    val importing by vm.importState.collectAsStateWithLifecycle()
    val loading by onb.loading.collectAsStateWithLifecycle()
    val grid by onb.grid.collectAsStateWithLifecycle()
    val picks by onb.picks.collectAsStateWithLifecycle()
    val followed by onb.followed.collectAsStateWithLifecycle()
    val results by onb.results.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) { onb.search(query) }
    val chosen = remember(picks) { picks.mapTo(HashSet()) { it.browseId } }
    val missing = Onboarding.ENOUGH_ARTISTS - (followed + chosen).size

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = Space.Gutter)) {
            Heading(
                "Qui écoutes-tu ?",
                when {
                    missing <= 0 -> "Parfait. Plus il y en a, mieux c'est."
                    picks.isEmpty() -> "Choisis au moins $missing artiste${if (missing > 1) "s" else ""} pour préparer ton accueil."
                    else -> "Encore $missing pour bien démarrer."
                },
            )
            InputField(query, { query = it.take(80) }, "Chercher un artiste", R.drawable.ic_search_line, ImeAction.Search, onSubmit = {}, modifier = Modifier.padding(top = 14.dp))
            ImportLine(importing)
        }
        Box(Modifier.weight(1f)) {
            val found = results
            when {
                query.isNotBlank() && found is Load.Failed -> Notice("Recherche impossible", detail = found.message, icon = R.drawable.ic_wifi_line, action = "Réessayer", onAction = { onb.search(query) })
                query.isNotBlank() && found is Load.Ready ->
                    if (found.value.isEmpty()) Notice("Aucun artiste trouvé", detail = "Vérifie l'orthographe du nom.", icon = R.drawable.ic_search_line)
                    else ArtistGrid(found.value, chosen) { onb.toggle(it); query = "" }
                query.isNotBlank() -> CenterBox(Modifier.fillMaxSize()) { Spinner() }
                grid.isNotEmpty() -> ArtistGrid(grid, chosen, onb::toggle)
                loading -> CenterBox(Modifier.fillMaxSize()) { Spinner() }
                else -> Notice(
                    "Artistes indisponibles", detail = "Vérifie ta connexion, ou passe : tu pourras les choisir plus tard depuis l'accueil.",
                    icon = R.drawable.ic_wifi_line, action = "Réessayer", onAction = onb::loadArtists,
                )
            }
        }
        val button = Modifier.fillMaxWidth().padding(horizontal = Space.Gutter, vertical = 12.dp)
        if (picks.isEmpty()) GlassButton("Continuer sans choisir", onb::next, button) else PrimaryButton("Continuer (${picks.size})", onb::next, button)
    }
}

@Composable
private fun ArtistGrid(artists: List<ArtistItem>, chosen: Set<String>, onToggle: (ArtistItem) -> Unit) {
    LazyVerticalGrid(
        GridCells.Fixed(3), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Space.Gutter, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(artists, key = { it.browseId }) { a ->
            Box(Modifier.animateItem(), contentAlignment = Alignment.TopCenter) { ArtistChoice(a, a.browseId in chosen, onToggle = { onToggle(a) }) }
        }
    }
}

/** Artiste à choisir : une coche quand il est retenu. */
@Composable
private fun ArtistChoice(artist: ArtistItem, chosen: Boolean, onToggle: () -> Unit, size: Dp = 96.dp) {
    Column(
        Modifier.width(size).semantics(mergeDescendants = true) { role = Role.Checkbox; selected = chosen }.pressable(onClick = onToggle),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Cover(artist.thumbnail, size, shape = CircleShape)
            if (chosen) Box(
                Modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).border(2.5.dp, Ink.Accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Glyph(R.drawable.ic_check_line, tint = Color.White, size = 34.dp) }
        }
        Text(
            artist.title, style = Type.Label, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
        )
    }
}

// --- Fin ---

/** Temps laissé au premier mix : au-delà, il finira de se préparer sur l'accueil. */
private const val MIX_WAIT_MS = 12_000L

@Composable
private fun DoneStep(vm: AppViewModel, onb: OnboardingViewModel) {
    val picks by onb.picks.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val found by vm.recommendations.collectAsStateWithLifecycle()
    val clock = rememberEntrance(RINGS_MS)
    var waiting by rememberSaveable { mutableStateOf(picks.isNotEmpty()) }
    LaunchedEffect(Unit) { delay(MIX_WAIT_MS); waiting = false }
    val mix = found.mixes.firstOrNull()?.takeIf { picks.isNotEmpty() }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            Orbit(picks.take(8)) { clock.value }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.rise({ clock.value }, 0.45f, 0.75f)) {
                Heading(
                    Onboarding.doneTitle(profile?.name.orEmpty(), Build.MODEL),
                    when {
                        picks.isEmpty() -> "Ton accueil se remplira au fil de tes écoutes."
                        mix != null -> "Ton premier mix part " + picks.take(2).joinToString(" et ") { Recommend.of(it.title) } + "."
                        waiting -> "On prépare ton premier mix…"
                        else -> "Tes mixes arrivent sur l'accueil dans un instant."
                    },
                    centered = true,
                )
            }
        }
        Column(Modifier.rise({ clock.value }, 0.62f, 0.95f).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                mix != null -> PrimaryButton("Écouter mon mix", { vm.playHomeMix(mix); onb.close() }, Modifier.fillMaxWidth(), icon = R.drawable.ic_play_fill)
                waiting -> Spinner()
            }
            Spacer(Modifier.height(10.dp))
            if (mix == null && !waiting) PrimaryButton("Voir l'accueil", onb::close, Modifier.fillMaxWidth())
            else GlassButton("Voir l'accueil", onb::close, Modifier.fillMaxWidth())
        }
    }
}

/** Les anneaux, entourés des artistes choisis qui tournent lentement. */
@Composable
private fun Orbit(artists: List<ArtistItem>, clock: () -> Float) {
    val turn = if (LocalReduceMotion.current) 0f else rememberInfiniteTransition(label = "orbite")
        .animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(60_000, easing = LinearEasing)), label = "tour").value
    BoxWithConstraints(Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
        val radius = maxWidth / 2 - 34.dp
        UnisonRings(Modifier.width(maxWidth * 0.5f).aspectRatio(RINGS_RATIO), clock)
        artists.forEachIndexed { i, a ->
            Box(
                Modifier.graphicsLayer {
                    val angle = turn + (i.toFloat() / artists.size * 2 * PI - PI / 2).toFloat()
                    val p = Motion.Ease.transform(stage(clock(), 0.4f + i * 0.04f, 0.65f + i * 0.04f))
                    alpha = p
                    scaleX = 0.4f + 0.6f * p; scaleY = scaleX
                    translationX = cos(angle) * radius.toPx() * p
                    translationY = sin(angle) * radius.toPx() * p
                },
            ) { Cover(a.thumbnail, 64.dp, shape = CircleShape) }
        }
    }
}
