package fr.lulu.unison.ui.screens

import android.app.LocaleManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.LocaleList
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import fr.lulu.unison.i18n.AppLanguage
import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import fr.lulu.unison.update.GITHUB_RELEASES
import fr.lulu.unison.ui.components.Glyph
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.R
import fr.lulu.unison.wrapped.WrappedPeriod
import fr.lulu.unison.wrapped.WrappedStats
import fr.lulu.unison.data.AvatarColors
import fr.lulu.unison.onboarding.OnboardingFlow
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.components.Avatar
import fr.lulu.unison.ui.components.Chip
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.update.Release
import fr.lulu.unison.update.UpdateState
import fr.lulu.unison.youtube.Quality
import fr.lulu.unison.library.AudioFolder
import fr.lulu.unison.library.LocalMusic
import fr.lulu.unison.widget.ListsWidget
import fr.lulu.unison.widget.PlayerWidget
import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch


/** Pages des réglages : l'accueil les range par thème, chacune s'ouvre à part. */
enum class SettingsPage(val route: String, @param:StringRes private val titleRes: Int) {
    Profile("profil", R.string.profile),
    Unison("unison", R.string.unison_account),
    Playback("lecture", R.string.playback),
    Sources("sources", R.string.audio_sources),
    Account("compte", R.string.youtube_account),
    Storage("stockage", R.string.downloads_and_storage),
    LocalFiles("fichiers", R.string.files_on_this_phone),
    Appearance("apparence", R.string.appearance),
    Language("langue", R.string.language),
    About("a-propos", R.string.about),
    Developer("developpeur", R.string.developer),
    ;

    val title: String get() = tr(titleRes)

    companion object {
        fun of(route: String?) = entries.firstOrNull { it.route == route }
    }
}

/** Accueil des réglages : le profil, puis les thèmes, chacun avec un résumé de ce qui est choisi. */
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val profile by vm.profile.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val login by vm.youtubeLogin.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()
    val devMode by vm.devMode.collectAsStateWithLifecycle()
    val account by vm.account.session.collectAsStateWithLifecycle()
    val wrapped by vm.wrappedHome.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(stringResource(R.string.settings), onBack = nav.back)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.Gutter).padding(bottom = LocalBottomInset.current + 24.dp)) {
            val p = profile
            if (BuildConfig.FOSS) FossCard()
            Row(
                Modifier.fillMaxWidth().clip(Radius.Panel).background(Ink.Fill).border(0.5.dp, Ink.Hairline, Radius.Panel)
                    .pressable(scale = 0.985f) { nav.settingsPage(SettingsPage.Profile.route) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(p?.name.orEmpty(), p?.color ?: AvatarColors[5], size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p?.name.orEmpty(), style = Type.Title, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.your_name_and_color_when_listening), style = Type.Caption, color = Ink.Tertiary)
                }
                Glyph(R.drawable.ic_right_line, tint = Ink.Tertiary, size = 18.dp)
            }

            Label(stringResource(R.string.listening))
            GlassPanel(Modifier.fillMaxWidth()) {
                PageRow(SettingsPage.Playback, R.drawable.ic_headphone_line, listOfNotNull(
                    stringResource(R.string.quality, settings.quality.label.lowercase()),
                    stringResource(R.string.normalized_volume).takeIf { settings.normalizeVolume },
                    stringResource(R.string.boosted_bass).takeIf { settings.bassBoostOn },
                ).joinToString(" · "))
                RowDivider()
                PageRow(SettingsPage.Sources, R.drawable.ic_music_line,
                    (sources.filter { it.enabled }.map { it.name } + "YouTube Music").joinToString(stringResource(R.string.then)))
                RowDivider()
                PageRow(SettingsPage.Account, R.drawable.ic_user_line, login?.account ?: stringResource(R.string.not_connected_playlists_and_age))
            }

            Label(stringResource(R.string.tab_library))
            GlassPanel(Modifier.fillMaxWidth()) {
                if (!BuildConfig.FOSS) {
                    PageRow(SettingsPage.Unison, R.drawable.ic_user_line, account?.email ?: stringResource(R.string.not_connected))
                    RowDivider()
                }
                PageRow(SettingsPage.Storage, R.drawable.ic_download_line, listOf(
                    if (settings.downloadWifiOnly) stringResource(R.string.wi_fi_only) else stringResource(R.string.wi_fi_and_mobile_data),
                    stringResource(R.string.cache, cacheLabel(settings.cacheMb)),
                ).joinToString(" · "))
                RowDivider()
                PageRow(SettingsPage.LocalFiles, R.drawable.ic_phone_line,
                    LocalMusic.included(settings.localFolders).takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.trimEnd('/').substringAfterLast('/') }
                        ?: stringResource(R.string.your_music_from_the_phones_folders))
                RowDivider()
                LinkRow(R.drawable.ic_import_line, stringResource(R.string.import_action), stringResource(R.string.from_youtube_music_deezer_or_a_csv), nav.import)
                RowDivider()
                LinkRow(R.drawable.ic_sparkles_line, stringResource(R.string.my_wrapped_page), wrapped.unseen?.period.let {
                    when {
                        it == null -> stringResource(R.string.your_music_month_by_month)
                        it.isYear -> stringResource(R.string.your_is_ready, it.year)
                        else -> stringResource(R.string.your_in_music_is_ready, it.short)
                    }
                }, nav.wrapped)
            }

            Label(stringResource(R.string.app))
            GlassPanel(Modifier.fillMaxWidth()) {
                PageRow(SettingsPage.Appearance, R.drawable.ic_sparkles_line, listOf(
                    if (settings.fullCover) stringResource(R.string.full_screen_cover) else stringResource(R.string.centered_cover),
                    if (settings.animatedBackground) stringResource(R.string.animated_background) else stringResource(R.string.static_background),
                    if (settings.reduceMotion) stringResource(R.string.reduced_animations) else stringResource(R.string.full_animations),
                ).joinToString(" · "))
                RowDivider()
                PageRow(SettingsPage.Language, R.drawable.ic_language_line, stringResource(AppLanguage.current().label))
                RowDivider()
                PageRow(SettingsPage.About, R.drawable.ic_info_line, if (update is UpdateState.Available) stringResource(R.string.version_update_available, BuildConfig.VERSION_NAME)
                    else stringResource(R.string.app_version, BuildConfig.VERSION_NAME))
                if (devMode) {
                    RowDivider()
                    PageRow(SettingsPage.Developer, R.drawable.ic_info_line, stringResource(R.string.testing_tools))
                }
            }

            Text(
                stringResource(R.string.not_affiliated),
                style = Type.Caption, color = Ink.Tertiary, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
            )
        }
    }
}

/** Rappelle, en tête des réglages, que la version FOSS n'a pas tout. */
@Composable
private fun FossCard() {
    val browser = LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(Radius.Panel).background(Ink.Fill).border(0.5.dp, Ink.Accent, Radius.Panel).padding(16.dp),
    ) {
        Text(stringResource(R.string.foss_version), style = Type.Title, color = Ink.Primary)
        Text(stringResource(R.string.for_all_the_features_we_recommend_the), style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        GlassButton(stringResource(R.string.view_on_github), { runCatching { browser.openUri(GITHUB_RELEASES) } }, Modifier.fillMaxWidth())
    }
}

/** Une page des réglages, ouverte depuis l'accueil des réglages. */
@Composable
fun SettingsPageScreen(page: SettingsPage, vm: AppViewModel) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(page.title, onBack = nav.back)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.Gutter).padding(top = 8.dp, bottom = LocalBottomInset.current + 24.dp)) {
            when (page) {
                SettingsPage.Profile -> ProfilePage(vm)
                SettingsPage.Unison -> UnisonAccountPanel(vm)
                SettingsPage.Playback -> PlaybackPage(vm)
                SettingsPage.Sources -> SourcesPanel(vm)
                SettingsPage.Account -> YouTubeAccountPanel(vm)
                SettingsPage.Storage -> StoragePage(vm)
                SettingsPage.LocalFiles -> LocalFilesPage(vm)
                SettingsPage.Appearance -> AppearancePage(vm)
                SettingsPage.Language -> LanguagePage()
                SettingsPage.About -> AboutPage(vm)
                SettingsPage.Developer -> DeveloperPage(vm)
            }
        }
    }
}

@Composable
private fun ProfilePage(vm: AppViewModel) {
    val profile by vm.profile.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf(false) }
    val p = profile
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(p?.name.orEmpty(), p?.color ?: AvatarColors[5], size = 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(p?.name.orEmpty(), style = Type.Title, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.this_is_the_name_others_see_when), style = Type.Caption, color = Ink.Tertiary)
            }
            GlassButton(stringResource(R.string.edit), { renaming = true })
        }
    }
    Label(stringResource(R.string.color))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AvatarColors.forEach { c ->
                val selected = p?.color == c
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                        .then(if (selected) Modifier.border(2.5.dp, Color.White, CircleShape) else Modifier)
                        .pressable { p?.let { vm.saveProfile(it.name, c) } },
                )
            }
        }
    }
    if (renaming) TextPrompt(stringResource(R.string.your_name), stringResource(R.string.display_name), initial = p?.name.orEmpty(), confirm = stringResource(R.string.save), onDismiss = { renaming = false }) { name ->
        renaming = false
        vm.saveProfile(name.take(24), p?.color ?: AvatarColors[5])
    }
}

@Composable
private fun PlaybackPage(vm: AppViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Label(stringResource(R.string.sound), top = 4.dp)
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Text(stringResource(R.string.audio_quality), style = Type.Row, color = Ink.Primary)
        Text(stringResource(R.string.data_saver_uses_about_three_times_less), style = Type.Caption, color = Ink.Tertiary)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Quality.entries.forEach { q -> Chip(q.label, settings.quality == q, onClick = { vm.setQuality(q) }) }
        }
        Divider()
        SwitchRow(stringResource(R.string.normalize_volume), stringResource(R.string.brings_tracks_that_are_too_loud_down), settings.normalizeVolume) { vm.setNormalize(!settings.normalizeVolume) }
        Divider()
        SwitchRow(stringResource(R.string.bass_booster), stringResource(R.string.boosts_the_bass_on_this_phone_without), settings.bassBoostOn) {
            vm.setBassBoost(!settings.bassBoostOn)
        }
        if (settings.bassBoostOn) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { level -> Chip("$level", settings.bassLevel == level, onClick = { vm.setBassLevel(level) }) }
            }
        }
    }
    Label(stringResource(R.string.radio))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        SwitchRow(stringResource(R.string.favor_my_artists), stringResource(R.string.auto_radio_slips_in_about_one_track), settings.preferMyArtists) { vm.setPreferMyArtists(!settings.preferMyArtists) }
    }
}

@Composable
private fun StoragePage(vm: AppViewModel) {
    val nav = LocalNav.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    Label(stringResource(R.string.download_channel), top = 4.dp)
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        SwitchRow(stringResource(R.string.wi_fi_only), stringResource(R.string.downloads_wait_for_a_wi_fi_network), settings.downloadWifiOnly) {
            vm.setDownloadWifiOnly(!settings.downloadWifiOnly)
        }
        Divider()
        GlassButton(stringResource(R.string.manage_downloads), nav.downloads, Modifier.fillMaxWidth(), icon = R.drawable.ic_download_line)
    }
    Label(stringResource(R.string.playback_cache))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Text(stringResource(R.string.tracks_kept_on_the_phone), style = Type.Row, color = Ink.Primary)
        Text(stringResource(R.string.a_track_youve_already_listened_to_plays), style = Type.Caption, color = Ink.Tertiary)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(256, 512, 1024, 2048).forEach { mb -> Chip(cacheLabel(mb), settings.cacheMb == mb, onClick = { vm.setCacheMb(mb) }) }
        }
    }
}

/** Les dossiers du téléphone dont la musique apparaît dans « Mes fichiers », et le complément en ligne. */
@Composable
private fun LocalFilesPage(vm: AppViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val tracks by vm.localTracks.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(vm.localAllowed()) }
    var refused by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        refused = !it
        if (it) vm.rescanLocal()
    }
    // Retour des réglages d'Android, où l'autorisation a pu être donnée.
    LifecycleResumeEffect(Unit) {
        val now = vm.localAllowed()
        if (now && !allowed) vm.rescanLocal()
        allowed = now
        onPauseOrDispose { }
    }
    var folders by remember { mutableStateOf<List<AudioFolder>?>(null) }
    LaunchedEffect(allowed) { if (allowed) folders = vm.audioFolders() }
    var at by rememberSaveable { mutableStateOf("") }

    if (!allowed) {
        GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
            Text(stringResource(R.string.access_to_your_music), style = Type.Row, color = Ink.Primary)
            Text(
                stringResource(R.string.unison_reads_the_audio_files_in_the),
                style = Type.Caption, color = Ink.Tertiary,
            )
            Spacer(Modifier.height(14.dp))
            if (refused) PrimaryButton(stringResource(R.string.open_android_settings), onClick = {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.fromParts("package", context.packageName, null)),
                )
            }, modifier = Modifier.fillMaxWidth())
            else PrimaryButton(stringResource(R.string.allow), onClick = { launcher.launch(Manifest.permission.READ_MEDIA_AUDIO) }, modifier = Modifier.fillMaxWidth())
        }
        return
    }

    BackHandler(at.isNotEmpty()) { at = LocalMusic.parentOf(at) }
    val all = folders
    val chosen = settings.localFolders
    Label(if (at.isEmpty()) stringResource(R.string.folders) else at.trimEnd('/'), top = 4.dp)
    GlassPanel(Modifier.fillMaxWidth()) {
        if (at.isNotEmpty()) {
            LinkRow(R.drawable.ic_left_line, stringResource(R.string.back), LocalMusic.parentOf(at).trimEnd('/').ifEmpty { stringResource(R.string.all_folders) }) { at = LocalMusic.parentOf(at) }
            RowDivider()
        }
        when {
            all == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner() }
            all.isEmpty() -> Text(
                stringResource(R.string.no_music_found_on_this_phone), style = Type.Caption, color = Ink.Tertiary,
                modifier = Modifier.padding(16.dp),
            )
            else -> {
                val children = all.filter { LocalMusic.parentOf(it.path) == at }
                children.forEachIndexed { i, f ->
                    if (i > 0) RowDivider()
                    val inside = all.any { LocalMusic.parentOf(it.path) == f.path }
                    FolderRow(
                        f, checked = LocalMusic.isChosen(chosen, f.path),
                        partial = LocalMusic.isPartial(chosen, f.path),
                        onToggle = { vm.setLocalFolders(LocalMusic.toggle(chosen, f.path)) },
                        onOpen = if (inside) ({ at = f.path }) else null,
                    )
                }
            }
        }
    }
    Text(
        if (chosen.isEmpty()) stringResource(R.string.check_the_folders_where_your_music_is)
        else trn(R.plurals.n_tracks_in_my_files_files_added_later, tracks.size),
        style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
    )
    Label(stringResource(R.string.missing_info))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        SwitchRow(
            stringResource(R.string.complete_with_youtube_music),
            stringResource(R.string.adds_the_cover_artist_or_album_a),
            settings.enrichLocal,
        ) { vm.setEnrichLocal(!settings.enrichLocal) }
    }
}

/** Un dossier : la case coche le dossier entier ; la flèche ouvre ses sous-dossiers. */
@Composable
private fun FolderRow(folder: AudioFolder, checked: Boolean, partial: Boolean, onToggle: () -> Unit, onOpen: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().pressable(scale = 0.985f, onClick = onOpen ?: onToggle).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(26.dp).clip(Radius.Control)
                .background(if (checked) Ink.Accent else Ink.FillStrong)
                .then(if (partial) Modifier.border(1.5.dp, Ink.Accent, Radius.Control) else Modifier)
                .pressable(scale = 0.9f, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Glyph(R.drawable.ic_check_line, tint = Color.White, size = 18.dp)
            else if (partial) Box(Modifier.size(width = 10.dp, height = 2.dp).background(Ink.Accent))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(folder.name, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(trn(R.plurals.n_files, folder.count), style = Type.Caption, color = Ink.Tertiary, maxLines = 1)
        }
        if (onOpen != null) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Glyph(R.drawable.ic_right_line, tint = Ink.Tertiary, size = 18.dp)
        }
    }
}

@Composable
private fun AppearancePage(vm: AppViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Label(stringResource(R.string.player_cover), top = 4.dp)
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        PlayerCoverChoice(settings.fullCover, onPick = { vm.setFullCover(it) }, Modifier.align(Alignment.CenterHorizontally))
        Text(stringResource(R.string.a_cover_too_small_to_fill_the), style = Type.Caption, color = Ink.Tertiary)
    }
    Label(stringResource(R.string.animations))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        SwitchRow(stringResource(R.string.animated_background), stringResource(R.string.the_background_made_from_the_cover), settings.animatedBackground) {
            vm.setAnimatedBackground(!settings.animatedBackground)
        }
        Divider()
        SwitchRow(stringResource(R.string.reduce_animations), stringResource(R.string.the_cover_player_progress_bar_lyrics), settings.reduceMotion) {
            vm.setReduceMotion(!settings.reduceMotion)
        }
    }
    Label(stringResource(R.string.widgets))
    val context = LocalContext.current
    val cantPin = stringResource(R.string.widget_cant_pin)
    // Le lanceur montre l'aperçu et demande confirmation ; certains ne savent pas le faire.
    fun pin(widget: Class<*>) {
        val manager = context.getSystemService(AppWidgetManager::class.java)
        val asked = manager?.isRequestPinAppWidgetSupported == true && manager.requestPinAppWidget(ComponentName(context, widget), null, null)
        if (!asked) vm.toast(cantPin)
    }
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 4.dp)) {
        LinkRow(R.drawable.ic_music_line, stringResource(R.string.widget_player), stringResource(R.string.widget_player_detail)) { pin(PlayerWidget::class.java) }
        RowDivider()
        LinkRow(R.drawable.ic_library_line, stringResource(R.string.widget_lists), stringResource(R.string.widget_lists_detail)) { pin(ListsWidget::class.java) }
    }
}

/** Langue de l'app : celle du téléphone, ou un choix fait ici (le même que dans les réglages d'Android). */
@Composable
private fun LanguagePage() {
    val context = LocalContext.current
    val chosen = AppLanguage.current()
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 8.dp)) {
        Column(Modifier.selectableGroup()) {
            AppLanguage.entries.forEach { language ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .semantics(mergeDescendants = true) { role = Role.RadioButton; selected = language == chosen }
                        .pressable(scale = 0.99f) { context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag) }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(language.label), style = Type.Row, color = Ink.Primary, modifier = Modifier.weight(1f))
                    if (language == chosen) Glyph(R.drawable.ic_check_line, tint = Ink.Accent, size = 20.dp)
                }
            }
        }
    }
    Text(
        stringResource(R.string.with_no_choice_made_the_app_follows),
        style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 14.dp),
    )
}

@Composable
private fun AboutPage(vm: AppViewModel) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val update by vm.updateState.collectAsStateWithLifecycle()
    val devMode by vm.devMode.collectAsStateWithLifecycle()
    val autoUpdate by vm.autoUpdate.collectAsStateWithLifecycle()
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Unison ${BuildConfig.VERSION_NAME}", style = Type.Row, color = Ink.Primary,
                    modifier = Modifier.pressable(scale = 1f) {
                        val now = System.currentTimeMillis()
                        taps = if (now - lastTap > DEV_TAP_WINDOW_MS) 1 else taps + 1
                        lastTap = now
                        when {
                            devMode -> vm.toast(tr(R.string.the_developer_menu_is_already_on))
                            taps >= DEV_TAPS -> { vm.setDevMode(true); vm.toast(tr(R.string.developer_menu_turned_on)); taps = 0 }
                            taps >= DEV_TAPS - 3 -> vm.toast(trn(R.plurals.n_more_taps_to_turn_on_the_developer, DEV_TAPS - taps))
                        }
                    },
                )
                Text(
                    when (update) {
                        UpdateState.Checking -> stringResource(R.string.checking_for_updates)
                        UpdateState.UpToDate -> stringResource(R.string.you_have_the_latest_version)
                        is UpdateState.Available -> stringResource(R.string.a_new_version_is_available)
                        else -> if (BuildConfig.FOSS && !autoUpdate) stringResource(R.string.updates_through_f_droid) else stringResource(R.string.updates_from_github)
                    },
                    style = Type.Caption, color = Ink.Tertiary,
                )
            }
            if (!BuildConfig.FOSS || autoUpdate) GlassButton(stringResource(R.string.check), { vm.updates.check(manual = true) }, enabled = update !is UpdateState.Checking)
        }
        Divider()
        if (BuildConfig.FOSS) {
            SwitchRow(stringResource(R.string.automatic_updates), stringResource(R.string.from_github_they_dont_go_through_f), autoUpdate) { vm.setAutoUpdate(!autoUpdate) }
            Divider()
        }
        GlassButton(stringResource(R.string.send_unison_to_a_friend), { vm.shareApp(context) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_share_line)
        Spacer(Modifier.height(10.dp))
        GlassButton(stringResource(R.string.replay_the_introduction), { nav.onboarding(OnboardingFlow.FULL) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_sparkles_line)
    }
    Text(
        stringResource(R.string.not_affiliated_and_credits),
        style = Type.Caption, color = Ink.Tertiary, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
    )
}

private const val DEV_TAPS = 7
private const val DEV_TAP_WINDOW_MS = 1_500L

@Composable
private fun DeveloperPage(vm: AppViewModel) {
    val nav = LocalNav.current
    val noMin by vm.devWrappedNoMin.collectAsStateWithLifecycle()
    val home by vm.wrappedHome.collectAsStateWithLifecycle()
    Label(stringResource(R.string.wrapped))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        val now = remember { java.time.LocalDate.now() }
        val month = WrappedPeriod(now.year, now.monthValue)
        GlassButton(stringResource(R.string.open_the_wrapped_for, month.label), { nav.wrappedStory(month.key) }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        GlassButton(stringResource(R.string.open_the_wrapped, now.year), { nav.wrappedStory(WrappedPeriod(now.year).key) }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        GlassButton(stringResource(R.string.mark_wrapped_as_unread), { vm.resetWrappedSeen(); vm.toast(tr(R.string.wrapped_marked_as_unread_again)) }, Modifier.fillMaxWidth())
        Divider()
        SwitchRow(stringResource(R.string.ignore_the_minimum_number_of_plays), stringResource(R.string.a_wrapped_opens_from_a_single_play, WrappedStats.MIN_PLAYS), noMin) { vm.setDevWrappedNoMin(!noMin) }
        Text(stringResource(R.string.plays_recorded_periods, home.entries.sumOf { it.plays }, home.entries.size), style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 8.dp))
    }
    Label(stringResource(R.string.menu))
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        GlassButton(stringResource(R.string.hide_the_developer_menu), { vm.setDevMode(false); nav.back() }, Modifier.fillMaxWidth(), tint = Ink.Danger)
    }
}

private fun cacheLabel(mb: Int) = if (mb >= 1024) tr(R.string.size_gb, mb / 1024) else tr(R.string.size_mb, mb)

/** Ligne de l'accueil des réglages : icône, titre, résumé de ce qui est choisi, chevron. */
@Composable
private fun PageRow(page: SettingsPage, @DrawableRes icon: Int, summary: String) {
    val nav = LocalNav.current
    LinkRow(icon, page.title, summary) { nav.settingsPage(page.route) }
}

@Composable
private fun LinkRow(@DrawableRes icon: Int, title: String, summary: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(scale = 0.985f, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(Radius.Control).background(Ink.FillStrong), contentAlignment = Alignment.Center) {
            Glyph(icon, tint = Ink.Primary, size = 20.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Row, color = Ink.Primary, maxLines = 1)
            Text(summary, style = Type.Caption, color = Ink.Tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Glyph(R.drawable.ic_right_line, tint = Ink.Tertiary, size = 18.dp)
    }
}

/** Séparation entre deux lignes, alignée sur le texte (après l'icône). */
@Composable
private fun RowDivider() = Box(Modifier.padding(start = 66.dp).fillMaxWidth().height(0.5.dp).background(Ink.Hairline))

@Composable
private fun Label(text: String, top: Dp = 22.dp) =
    Text(text, style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(top = top, bottom = 10.dp))

@Composable
private fun Divider() = Box(Modifier.padding(vertical = 14.dp).fillMaxWidth().height(0.5.dp).background(Ink.Hairline))

@Composable
private fun SwitchRow(title: String, detail: String, on: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().pressable(scale = 0.99f, onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = Type.Row, color = Ink.Primary)
            Text(detail, style = Type.Caption, color = Ink.Tertiary)
        }
        Toggle(on)
    }
}

/** Vrai quand l'état mérite d'afficher la carte de mise à jour. */
fun UpdateState.isActionable() = this is UpdateState.Available || this is UpdateState.Downloading ||
    this is UpdateState.NeedsPermission || this is UpdateState.Installing || this is UpdateState.Failed

@Composable
fun UpdateCard(state: UpdateState, onDownload: (Release) -> Unit, onGrantPermission: () -> Unit, onLater: () -> Unit, onCancel: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pressable(scale = 1f) {}.padding(28.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().clip(Radius.Panel).background(Ink.Panel).border(0.5.dp, Ink.Hairline, Radius.Panel).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                is UpdateState.Available -> {
                    Text(stringResource(R.string.new_version_available), style = Type.Heading, color = Ink.Primary, textAlign = TextAlign.Center)
                    Text("Unison ${state.release.version} · ${megabytes(state.release.sizeBytes)}", style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(top = 4.dp))
                    if (state.release.notes.isNotBlank()) {
                        Column(Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                            Text(cleanNotes(state.release.notes), style = Type.Body, color = Ink.Secondary)
                        }
                    }
                    Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(stringResource(R.string.later), onLater)
                        PrimaryButton(stringResource(R.string.download), { onDownload(state.release) })
                    }
                }
                is UpdateState.Downloading -> {
                    Text(stringResource(R.string.downloading), style = Type.Heading, color = Ink.Primary)
                    Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Ink.FillStrong)) {
                        Box(Modifier.fillMaxWidth(state.progress ?: 0.08f).height(6.dp).clip(RoundedCornerShape(50)).background(Color.White))
                    }
                    Text(state.progress?.let { stringResource(R.string.percent, (it * 100).toInt()) } ?: stringResource(R.string.connecting_to_github), style = Type.Caption, color = Ink.Secondary, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
                    GlassButton(stringResource(R.string.cancel), onCancel)
                }
                is UpdateState.NeedsPermission -> {
                    Text(stringResource(R.string.permission_required), style = Type.Heading, color = Ink.Primary)
                    Text(
                        stringResource(R.string.to_install_the_update_allow_unison_to),
                        style = Type.Body, color = Ink.Secondary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(stringResource(R.string.later), onLater)
                        PrimaryButton(stringResource(R.string.allow), onGrantPermission)
                    }
                }
                is UpdateState.Installing -> {
                    Text(stringResource(R.string.installing_version, state.release.version), style = Type.Heading, color = Ink.Primary, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.confirm_the_installation_if_android), style = Type.Body, color = Ink.Secondary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
                    Spinner()
                }
                is UpdateState.Failed -> {
                    Text(stringResource(R.string.update_failed), style = Type.Heading, color = Ink.Primary)
                    Text(state.message, style = Type.Body, color = Ink.Secondary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(stringResource(R.string.close), onLater)
                        state.release?.let { r -> PrimaryButton(stringResource(R.string.try_again), { onDownload(r) }) }
                    }
                }
                else -> Unit
            }
        }
    }
}

private fun megabytes(bytes: Long) = tr(R.string.size_mb, "%.1f".format(Texts.locale.value, bytes / 1_048_576.0))

/** Garde le texte lisible : retire les titres, la mise en gras et les citations Markdown. */
private fun cleanNotes(md: String) = md.lines()
    .map { it.trim().trimStart('#', '>', ' ').replace("**", "").replace("`", "") }
    .filter { it.isNotBlank() && !it.startsWith("Signature SHA") }
    .joinToString("\n")
