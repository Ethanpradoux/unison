package fr.lulu.unison.ui.screens

import androidx.compose.ui.res.stringResource
import fr.lulu.unison.BuildConfig
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.accounts.Account
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.YouTubeSignIn
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.MicroG
import fr.lulu.unison.youtube.MicroGRelease
import fr.lulu.unison.youtube.MicroGState
import kotlinx.coroutines.delay

/** La connexion au compte YouTube par microG : à poser une fois dans l'écran, la valeur rendue la lance. */
@Composable
fun rememberYouTubeSignIn(vm: AppViewModel): () -> Unit {
    val context = LocalContext.current
    val signIn by vm.youtubeSignIn.collectAsStateWithLifecycle()
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data ?: return@rememberLauncherForActivityResult
        val name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: return@rememberLauncherForActivityResult
        val type = data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE) ?: MicroG.ACCOUNT_TYPE
        context.findActivity()?.let { vm.startYouTubeSignIn(it, Account(name, type)) }
    }
    (signIn as? YouTubeSignIn.OpenSession)?.let { open ->
        SessionOpener(open.url) { cookie -> vm.finishYouTubeSignIn(open.account, cookie) }
    }
    return { runCatching { chooser.launch(MicroG.chooseAccountIntent()) } }
}

/** Réglages : le compte YouTube, connecté par microG RE, pour les titres réservés aux adultes et ses playlists. */
@Composable
fun YouTubeAccountPanel(vm: AppViewModel) {
    val nav = LocalNav.current
    val login by vm.youtubeLogin.collectAsStateWithLifecycle()
    val signIn by vm.youtubeSignIn.collectAsStateWithLifecycle()
    val offer by vm.offerYouTubeImport.collectAsStateWithLifecycle()
    val microG by vm.microG.state.collectAsStateWithLifecycle()
    val connect = rememberYouTubeSignIn(vm)
    val import = { vm.openYouTubeImport(); nav.import() }

    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        val current = login
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(current?.account ?: stringResource(R.string.your_playlists_and_age_restricted), style = Type.Row, color = Ink.Primary)
                Text(
                    when {
                        current != null -> stringResource(R.string.connected_used_for_tracks_youtube)
                        else -> stringResource(R.string.import_your_playlists_and_listen_to)
                    },
                    style = Type.Caption, color = Ink.Tertiary,
                )
            }
            if (signIn != YouTubeSignIn.Idle) {
                Spacer(Modifier.width(12.dp))
                Spinner(size = 22.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        when {
            current != null -> {
                PrimaryButton(stringResource(R.string.import_my_playlists), import, Modifier.fillMaxWidth(), icon = R.drawable.ic_import_line)
                Spacer(Modifier.height(10.dp))
                GlassButton(stringResource(R.string.disconnect), vm::signOutYouTube, Modifier.fillMaxWidth())
            }
            microG != MicroGState.Installed -> YouTubeConnect(vm, thenPlaylists = false)
            else -> GlassButton(stringResource(R.string.sign_in_with_microg), connect, Modifier.fillMaxWidth(), enabled = signIn == YouTubeSignIn.Idle)
        }
    }

    if (offer) Sheet(vm::declineYouTubeImport) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.account_connected), style = Type.Heading, color = Ink.Primary)
            Text(
                stringResource(R.string.do_you_want_to_import_your_youtube),
                style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
            )
            PrimaryButton(stringResource(R.string.choose_my_playlists), import, Modifier.fillMaxWidth(), icon = R.drawable.ic_import_line)
            Spacer(Modifier.height(10.dp))
            GlassButton(stringResource(R.string.later), vm::declineYouTubeImport, Modifier.fillMaxWidth())
        }
    }
}

/** Connecter YouTube, dans une carte : les étapes, puis le bouton de celle en cours. */
@Composable
internal fun YouTubeConnect(vm: AppViewModel, thenPlaylists: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        ConnectSteps(vm, thenPlaylists)
        Spacer(Modifier.height(10.dp))
        ConnectButtons(vm)
    }
}

/** Installer microG RE s'il manque, choisir son compte Google, puis ([thenPlaylists]) ses playlists. */
@Composable
internal fun ConnectSteps(vm: AppViewModel, thenPlaylists: Boolean) {
    val state by vm.microG.state.collectAsStateWithLifecycle()
    val size by vm.microG.sizeBytes.collectAsStateWithLifecycle()
    val login by vm.youtubeLogin.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (!BuildConfig.FOSS) vm.microG.lookUp() }
    // Au retour sur l'écran : microG a pu être installé entre-temps, hors d'Unison en version FOSS.
    LifecycleResumeEffect(Unit) { vm.microG.refresh(); onPauseOrDispose { } }
    val ready = state == MicroGState.Installed
    val signedIn = login != null
    Column(Modifier.fillMaxWidth()) {
        ConnectStep(
            1, stringResource(R.string.install_microg_re),
            when (val s = state) {
                MicroGState.Absent -> size?.let { stringResource(R.string.mb_from_its_official_page, it / 1_000_000) } ?: stringResource(R.string.from_its_official_page)
                is MicroGState.Downloading -> stringResource(R.string.downloading_and_verifying)
                MicroGState.NeedsPermission -> stringResource(R.string.android_first_asks_you_to_allow_unison)
                MicroGState.Installing -> stringResource(R.string.confirm_the_installation_when_android)
                MicroGState.Installed -> stringResource(R.string.installed)
                is MicroGState.Failed -> s.message
            },
            done = ready || signedIn, now = !ready && !signedIn, progress = (state as? MicroGState.Downloading)?.progress,
        )
        ConnectStep(2, stringResource(R.string.choose_your_google_account), login?.account ?: stringResource(R.string.unison_never_sees_your_password), done = signedIn, now = ready && !signedIn)
        if (thenPlaylists) ConnectStep(3, stringResource(R.string.choose_your_playlists), stringResource(R.string.nothing_is_imported_without_your), done = false, now = signedIn)
    }
}

/** Le bouton de l'étape en cours. [onUseLink] : importer un lien à la place, sans microG. */
@Composable
internal fun ConnectButtons(vm: AppViewModel, onUseLink: (() -> Unit)? = null) {
    val state by vm.microG.state.collectAsStateWithLifecycle()
    val signIn by vm.youtubeSignIn.collectAsStateWithLifecycle()
    val connect = rememberYouTubeSignIn(vm)
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val wide = Modifier.fillMaxWidth()
    Column(wide) {
        when (state) {
            MicroGState.Absent ->
                if (BuildConfig.FOSS) PrimaryButton(stringResource(R.string.open_the_microg_page), { runCatching { browser.openUri(MicroGRelease.PAGE) } }, wide)
                else PrimaryButton(stringResource(R.string.install_microg_re), vm.microG::install, wide)
            is MicroGState.Downloading -> GlassButton(stringResource(R.string.cancel), vm.microG::cancel, wide)
            MicroGState.NeedsPermission -> PrimaryButton(stringResource(R.string.allow), { context.startActivity(vm.microG.permissionIntent()) }, wide)
            MicroGState.Installing -> GlassButton(stringResource(R.string.installing), {}, wide, enabled = false)
            MicroGState.Installed ->
                if (signIn != YouTubeSignIn.Idle) GlassButton(stringResource(R.string.signing_in), {}, wide, enabled = false)
                else PrimaryButton(stringResource(R.string.choose_my_account), connect, wide)
            is MicroGState.Failed -> {
                PrimaryButton(stringResource(R.string.try_again), vm.microG::install, wide)
                Spacer(Modifier.height(10.dp))
                GlassButton(stringResource(R.string.open_the_microg_page), { runCatching { browser.openUri(MicroGRelease.PAGE) } }, wide)
            }
        }
        if (onUseLink != null && state != MicroGState.Installed) TextButton(stringResource(R.string.use_a_link_instead), onUseLink, wide.padding(top = 4.dp))
    }
}

/** Une étape numérotée : cochée quand elle est faite, en blanc quand c'est son tour, estompée avant. */
@Composable
internal fun ConnectStep(number: Int, title: String, detail: String, done: Boolean, now: Boolean, progress: Float? = null) {
    Row(Modifier.fillMaxWidth().alpha(if (done || now) 1f else 0.55f).padding(vertical = 12.dp)) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(if (done) Ink.Accent else if (now) Color.White else Ink.FillStrong),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Glyph(R.drawable.ic_check_line, tint = Color.Black, size = 20.dp)
            else Text("$number", style = Type.Label, color = if (now) Color.Black else Ink.Primary)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = Type.Heading, color = Ink.Primary)
            Text(detail, style = Type.Body, color = Ink.Secondary)
            if (progress != null) Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(Radius.Pill).background(Ink.FillStrong)) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0.02f, 1f)).height(6.dp).clip(Radius.Pill).background(Ink.Accent))
            }
        }
    }
}

/**
 * Ouvre l'adresse de connexion donnée par microG dans une page invisible : Google la redirige vers
 * music.youtube.com, qui y dépose les cookies de session. On les garde dès qu'ils sont là ; null si rien
 * n'arrive à temps.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SessionOpener(url: String, onDone: (String?) -> Unit) {
    val done by rememberUpdatedState(onDone)
    val cookies = CookieManager.getInstance()
    LaunchedEffect(url) {
        val deadline = System.currentTimeMillis() + SESSION_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(400)
            val cookie = cookies.getCookie("https://music.youtube.com")
            if (MicroG.isSignedIn(cookie)) {
                // Le temps que les derniers cookies de la redirection soient écrits.
                delay(800)
                cookies.flush()
                return@LaunchedEffect done(cookies.getCookie("https://music.youtube.com"))
            }
        }
        done(null)
    }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = WebViewClient()
                cookies.setAcceptCookie(true)
                cookies.setAcceptThirdPartyCookies(this, true)
                // Partir d'une page vierge : pas de reste d'un ancien compte.
                cookies.removeAllCookies { loadUrl(url) }
            }
        },
        onRelease = { it.stopLoading(); it.destroy() },
        modifier = Modifier.size(1.dp).alpha(0f),
    )
}

private const val SESSION_TIMEOUT_MS = 45_000L

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
