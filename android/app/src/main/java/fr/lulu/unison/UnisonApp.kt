package fr.lulu.unison

import android.app.Application
import android.app.LocaleManager
import android.content.res.Configuration
import android.util.Log
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import fr.lulu.unison.data.Prefs
import fr.lulu.unison.data.Settings
import androidx.media3.database.StandaloneDatabaseProvider
import fr.lulu.unison.artists.Subscriptions
import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.importer.DeezerLists
import fr.lulu.unison.importer.Importer
import fr.lulu.unison.library.Library
import fr.lulu.unison.library.LocalMusic
import fr.lulu.unison.library.MediaStoreAudio
import fr.lulu.unison.youtube.SearchFilter
import fr.lulu.unison.youtube.SongItem
import fr.lulu.unison.library.NowPlayingContext
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.offline.Connectivity
import fr.lulu.unison.offline.Downloads
import fr.lulu.unison.lyrics.LyricsRepository
import fr.lulu.unison.playback.AutoQueue
import fr.lulu.unison.playback.ListenCounter
import fr.lulu.unison.playback.PlaybackController
import fr.lulu.unison.session.SessionManager
import fr.lulu.unison.source.ImportedSource
import fr.lulu.unison.source.ResolverSettings
import fr.lulu.unison.source.SourceHub
import fr.lulu.unison.source.SourcePolicy
import fr.lulu.unison.source.SourceRepository
import fr.lulu.unison.source.StreamGuard
import fr.lulu.unison.source.SourceResolver
import fr.lulu.unison.source.YouTubeSource
import fr.lulu.unison.ui.kawarp.KawarpBlur
import fr.lulu.unison.account.Account
import fr.lulu.unison.account.DeviceSyncStore
import fr.lulu.unison.account.LibrarySync
import fr.lulu.unison.account.Remote
import fr.lulu.unison.library.LocalTrackId
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.session.RemoteSession
import fr.lulu.unison.account.Resume
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.update.ApkInstaller
import fr.lulu.unison.update.UpdateManager
import fr.lulu.unison.youtube.MicroGInstaller
import fr.lulu.unison.widget.Widgets
import fr.lulu.unison.wrapped.WrappedLog
import fr.lulu.unison.youtube.HomeCache
import fr.lulu.unison.library.ArtistFeedCache
import fr.lulu.unison.library.ExploreCache
import fr.lulu.unison.library.RecommendCache
import fr.lulu.unison.library.ShownLog
import fr.lulu.unison.library.SmartPlaylistStore
import fr.lulu.unison.youtube.MusicCatalog
import fr.lulu.unison.youtube.YouTubeCatalog
import fr.lulu.unison.youtube.YouTubeAccountStore
import fr.lulu.unison.youtube.YouTubeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.StateFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

class AppGraph(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    /**
     * Langue du téléphone, sans le choix de langue fait pour l'app : c'est elle qui règle la région et la langue de
     * YouTube Music. Passer l'app en anglais ne change donc pas la musique proposée.
     */
    private val musicLocale: Locale =
        app.getSystemService(LocaleManager::class.java).systemLocales.let { if (it.isEmpty) Locale.getDefault() else it[0] }
    val prefs = Prefs(app)
    /** Compte Unison, pour retrouver sa bibliothèque d'un appareil à l'autre. */
    val account = Account(File(app.noBackupFilesDir, "account.json"), http, enabled = !BuildConfig.FOSS)
    val settings: StateFlow<Settings> = prefs.settings.stateIn(scope, SharingStarted.Eagerly, Settings())
    /** Compte YouTube connecté par microG, pour les titres réservés aux adultes et l'import de ses playlists. Hors des sauvegardes. */
    val youtubeAccount = YouTubeAccountStore(File(app.noBackupFilesDir, "youtube-account.json"))
    val youtube = YouTubeEngine(
        okHttp = http,
        region = musicLocale.country.ifBlank { "FR" },
        language = musicLocale.language.ifBlank { "fr" },
        quality = { settings.value.quality },
        cacheDir = File(app.cacheDir, "innertube"),
        signedInCookie = { youtubeAccount.login.value?.cookie },
    )
    val catalog: MusicCatalog = YouTubeCatalog(youtube)
    val homeCache = HomeCache(File(app.cacheDir, "home.json"))
    val recommendCache = RecommendCache(File(app.cacheDir, "recommend.json"))
    val exploreCache = ExploreCache(File(app.cacheDir, "explore.json"))
    val artistFeedCache = ArtistFeedCache(File(app.cacheDir, "artists.json"))
    /** Suggestions déjà montrées, pour les renouveler. */
    val shownLog = ShownLog(File(app.noBackupFilesDir, "shown.json"))
    /** Sources importées par l'utilisateur (aucune par défaut). */
    val sources = SourceRepository(File(app.filesDir, "sources.json"))
    /** Garde des flux des sources importées, posée sur le client HTTP du lecteur et des téléchargements. */
    private val streamGuard = StreamGuard()
    private val sourcePolicy = SourcePolicy(debugLocal = BuildConfig.DEBUG)
    private val userAgent = "Unison/${BuildConfig.VERSION_NAME}"
    val sourceHub = SourceHub(sources, sourcePolicy, http, streamGuard, userAgent)
    private val mediaHttp: OkHttpClient = http.newBuilder().addNetworkInterceptor(streamGuard.interceptor).build()
    /** La musique des dossiers du téléphone choisis par l'utilisateur. */
    val localMusic = LocalMusic(File(app.filesDir, "local"), MediaStoreAudio(app))
    private val localChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Résolution des flux : les sources activées dans les réglages, dans leur ordre, puis YouTube Music. */
    val resolver = SourceResolver(
        youtube = YouTubeSource(youtube, catalog),
        imported = { id -> sourceHub.source(id)?.takeIf { sources.get(id)?.enabled == true }?.let { ImportedSource(it, it.config.allowDownloads) } },
        settings = {
            val s = settings.value
            // Tant que l'ancien choix d'une seule source n'est pas repris, il s'applique tel quel.
            ResolverSettings(s.activeSource?.let(::listOf) ?: sources.sources.value.filter { it.enabled }.map { it.id }, s.fallbackToYouTube)
        },
        shared = { sessions.snapshot.value.shared },
        localUri = localMusic::uri,
    )
    val library = Library(app)
    /** Chaque écoute, datée : la matière des Wrapped (mensuels et annuel). */
    val wrapped = WrappedLog(app, prefs.deviceId)
    /** Historique, favoris et playlists synchronisés avec le compte. */
    val librarySync = LibrarySync(File(app.noBackupFilesDir, "account-sync.json"), account, DeviceSyncStore(library, wrapped), http, prefs.deviceId)
    /** Les autres appareils du compte, à voir et à piloter en direct. */
    val remote = Remote(account, http, prefs.deviceId, Resume.deviceName)
    /**
     * Le lecteur de ce téléphone, tel que le contrôle à distance le manie. À plusieurs ou en blind test, il ne se
     * montre pas : la musique n'est pas seulement la sienne.
     */
    val remotePlayer: Remote.Player = object : Remote.Player {
        // Invité d'une session, à plusieurs, en blind test, ou en train de ne faire que relayer un autre appareil
        // (listenHere faux) : ce téléphone ne pilote pas vraiment sa lecture locale, rien de tout ça ne lui appartient.
        override fun mine() = sessions.local.snapshot.value.let { s ->
            SessionManager.playsLocally(s.shared, s.blind != null, sessions.guest.value != null, sessions.listenHere.value, sessions.controlling)
        }

        override fun playing(): Resume.Playing? {
            if (!mine()) return null
            val s = sessions.local.snapshot.value
            val item = s.anchor.item ?: return null
            return Resume.Playing(item.track, s.anchor.positionAt(System.currentTimeMillis()).coerceAtLeast(0), s.anchor.playing)
        }

        override fun snapshot() = if (!mine()) null else sessions.local.snapshot.value.let { s ->
            s.copy(anchor = s.anchor.copy(positionMs = s.anchor.positionAt(System.currentTimeMillis()).coerceAtLeast(0), hostTimeMs = 0))
        }

        override fun perform(action: Remote.Action) = apply(
            when (action) {
                Remote.Action.Play -> Cmd.Resume
                Remote.Action.Pause -> Cmd.Pause
                Remote.Action.Next -> Cmd.Skip
                Remote.Action.Previous -> Cmd.Previous
                is Remote.Action.Seek -> Cmd.Seek(action.positionMs)
            }
        )

        // Le canal tourne hors du fil principal ; le lecteur, lui, se commande depuis celui-ci.
        override fun apply(cmd: Cmd) {
            scope.launch { if (mine()) sessions.local.send(cmd) }
        }

        override fun take(snapshot: SessionSnapshot) {
            scope.launch {
                if (!mine()) return@launch
                sessions.setListenHere(true)
                sessions.local.take(snapshot)
            }
        }
    }

    /** Une demande faite pendant qu'on pilote [target] : envoyée là-bas, sauf pour un fichier de ce téléphone. */
    private fun forward(target: String, cmd: Cmd) {
        // Un fichier de ce téléphone ne peut pas se jouer sur l'autre appareil : on ne l'ajoute pas à sa file.
        when (cmd) {
            is Cmd.AddTrack -> if (LocalTrackId.isLocal(cmd.track.id)) return
            is Cmd.AddTracks -> {
                val kept = cmd.tracks.filterNot { LocalTrackId.isLocal(it.id) }
                if (kept.isEmpty()) return
                if (kept.size != cmd.tracks.size) return remote.sendCmd(target, cmd.copy(tracks = kept))
            }
            else -> Unit
        }
        val local = cmd is Cmd.PlayTracks && cmd.tracks.getOrNull(cmd.index)?.let { LocalTrackId.isLocal(it.id) } == true
        if (!local) return remote.sendCmd(target, cmd)
        remote.release()
        sessions.stopControl()
        sessions.local.send(cmd)
    }

    /** L'app est à l'écran (au moins une activité visible). */
    val foreground: StateFlow<Boolean> = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }
        .stateIn(scope, SharingStarted.Eagerly, false)
    /** D'où vient la file en cours (playlist, album…), pour l'historique et l'accueil. */
    val nowPlaying = NowPlayingContext(File(app.noBackupFilesDir, "now-playing.json"))
    val lyrics = LyricsRepository(http, File(app.filesDir, "offline/lyrics"))
    val sessions = SessionManager(app, prefs)
    /** Base partagée par le cache de lecture et celui des téléchargements. */
    private val mediaDb = StandaloneDatabaseProvider(app)
    val connectivity = Connectivity(app)
    val downloads = Downloads(app, mediaHttp, resolver, library, lyrics, prefs, mediaDb, scope)
    val playback = PlaybackController(app, sessions, resolver, prefs, mediaHttp, mediaDb, downloads, connectivity, localMusic, streamGuard)
    private val apkInstaller = ApkInstaller(app)
    val updates = UpdateManager(app, http, apkInstaller)
    val microG = MicroGInstaller(app, http, apkInstaller)
    val subscriptions = Subscriptions(library, catalog, scope)
    val importer = Importer(app, library, catalog, scope, YouTubeCatalog(youtube, signedIn = true), DeezerLists(http), followArtists = subscriptions::importArtists)
    private val feedback = app.getSharedPreferences("recommendations", 0)
    private val hidden = kotlinx.coroutines.flow.MutableStateFlow(feedback.getStringSet("hidden", null).orEmpty().toSet())
    val hiddenRecommendations: kotlinx.coroutines.flow.StateFlow<Set<String>> = hidden

    private val hiddenArtistNames = kotlinx.coroutines.flow.MutableStateFlow(feedback.getStringSet("hiddenArtists", null).orEmpty().toSet())
    /** Artistes à ne plus recommander, par nom normalisé (voir [fr.lulu.unison.library.Recommend.artistKey]). */
    val hiddenArtists: kotlinx.coroutines.flow.StateFlow<Set<String>> = hiddenArtistNames

    fun toggleArtistRecommendation(key: String) {
        val next = if (key in hiddenArtistNames.value) hiddenArtistNames.value - key else hiddenArtistNames.value + key
        feedback.edit().putStringSet("hiddenArtists", next).apply()
        hiddenArtistNames.value = next
    }

    fun toggleRecommendation(id: String) {
        val next = if (id in hidden.value) hidden.value - id else hidden.value + id
        feedback.edit().putStringSet("hidden", next).apply()
        hidden.value = next
    }

    /** Playlists composées toutes seules d'après les écoutes. */
    val smartPlaylists = SmartPlaylistStore(library, wrapped, hiddenRecommendations, hiddenArtists)

    val widgets = Widgets(app, sessions, library, smartPlaylists, scope)

    private val autoQueue = AutoQueue(sessions.local, catalog, scope, subscriptions, { hidden.value }, { hiddenArtistNames.value }, connectivity.online) { settings.value.preferMyArtists }

    /** L'appareil visé pendant qu'on pilote, et si quelque chose empêcherait [SessionManager.control] d'agir. */
    private data class Gate(val target: String?, val blocked: Boolean)

    fun start() {
        // Fond par défaut de l'écran, calculé ici plutôt que pendant la première image.
        scope.launch(Dispatchers.Default) { KawarpBlur.placeholderBitmap }
        // Lecteur YouTube préparé en tâche de fond, après la première image : le premier titre part plus vite.
        scope.launch {
            delay(WARM_UP_DELAY_MS)
            connectivity.online.first { it }
            youtube.warmUp()
        }
        scope.launch {
            prefs.settings.first().activeSource?.let { withContext(Dispatchers.IO) { sources.adoptActive(it) }; prefs.clearActiveSource() }
        }
        downloads.start()
        scope.launch { foreground.first { it }; downloads.resumeInterrupted() }
        playback.start()
        startLocalMusic()
        autoQueue.start()
        widgets.start()
        // Compte : les autres appareils voient ce qui joue ici et peuvent le piloter. À plusieurs ou en blind test, le
        // téléphone ne se montre pas : la musique n'est pas seulement la sienne.
        // Le canal n'est ouvert que si l'app est à l'écran ou joue : en arrière-plan sans musique, rien ne tourne.
        // Il l'est aussi tant qu'on pilote un appareil : la notification, écran verrouillé, doit le suivre et lui obéir.
        val remoteActive = combine(foreground, sessions.local.snapshot.map { it.anchor.playing }, remote.target) { shown, playing, target -> shown || playing || target != null }
            .stateIn(scope, SharingStarted.Eagerly, false)
        scope.launch(Dispatchers.Default) { remote.run(remotePlayer, remoteActive) }
        // Pendant qu'on en pilote un, l'app entière montre sa file au lieu de la nôtre. sessions.control() refuse
        // silencieusement tant qu'on est invité d'une session, à plusieurs, ou qu'une invitation est en cours : on
        // réagit donc aussi à ces changements, pas seulement à remote.target, pour reprendre la main dès qu'ils
        // se dissipent (sinon le choix affiché resterait figé sans jamais vraiment s'appliquer).
        scope.launch {
            combine(
                remote.target,
                sessions.guest,
                sessions.joinInfo,
                sessions.local.snapshot.map { it.shared }.distinctUntilChanged(),
            ) { target, guest, joinInfo, shared -> Gate(target, SessionManager.blocksControl(guest != null, shared, joinInfo != null)) }
                .distinctUntilChanged()
                .collect { (target, _) ->
                    if (target == null) sessions.stopControl()
                    else sessions.control(RemoteSession(sessions.local.me, remote.mirror) { cmd -> forward(target, cmd) })
                }
        }
        // Compte : on dit ce qu'on écoute ici, pour pouvoir le reprendre sur un autre appareil.
        scope.launch {
            var publisher = Resume.Publisher()
            var shown = foreground.value
            // Un envoi a échoué (hors ligne) : on continue de réessayer, même en arrière-plan.
            var unsent = false
            while (true) {
                // Sans compte, ou en arrière-plan sans musique (l'endroit exact est déjà parti en quittant l'écran), rien
                // à dire : on attend au lieu de se réveiller chaque seconde.
                if (account.session.value == null) { publisher = Resume.Publisher(); account.session.first { it != null } }
                if (!shown && !unsent && !foreground.value && !sessions.snapshot.value.anchor.playing) {
                    combine(foreground, sessions.snapshot.map { it.anchor.playing }) { a, b -> a || b }.first { it }
                }
                delay(SHARE_PLAYBACK_TICK_MS)
                if (account.session.value == null) continue
                // L'app quitte l'écran : l'endroit exact est laissé sur le compte, pour le reprendre ailleurs.
                val leaving = shown && !foreground.value
                shown = foreground.value
                val s = sessions.snapshot.value
                val item = s.anchor.item ?: continue
                // À plusieurs ou en blind test, ce n'est pas sa propre écoute.
                if (s.shared || s.blind != null || !sessions.listenHere.value) continue
                val playing = Resume.Playing(item.track, s.anchor.positionAt(sessions.hostNow()).coerceAtLeast(0), s.anchor.playing)
                val at = System.currentTimeMillis()
                if (leaving || publisher.due(playing, at)) {
                    unsent = !librarySync.publishPlayback(playing, Resume.deviceName)
                    if (!unsent) publisher.sent(playing, at)
                }
            }
        }
        // Compte : un favori, une playlist ou une écoute part quelques secondes après, sans attendre la prochaine synchro.
        scope.launch {
            combine(library.favoriteIds, library.playlists, wrapped.firstPlay) { _, _, _ -> }
                .drop(1)
                .debounce(SYNC_AFTER_CHANGE_MS)
                .collect { librarySync.run() }
        }
        // Compte : ce qu'on envoie est annoncé aux autres appareils, et ce qu'ils annoncent est récupéré aussitôt.
        librarySync.onSent = remote::announceChanged
        scope.launch { remote.changed.collect { librarySync.run() } }
        // Compte : synchro dès la connexion, puis régulièrement tant que l'app tourne.
        scope.launch {
            account.session.map { it?.userId }.distinctUntilChanged().collectLatest { user ->
                while (user != null) {
                    librarySync.run()
                    delay(SYNC_EVERY_MS)
                }
            }
        }
        // Historique, comptes et Wrapped : ce qui a réellement joué sur ce téléphone (voir [ListenCounter]).
        scope.launch {
            val counter = ListenCounter()
            combine(
                sessions.snapshot.map { it.anchor.item }.distinctUntilChangedBy { it?.uid },
                sessions.listenHere,
                playback.state.map { it.loadedUid.takeIf { _ -> it.playing } }.distinctUntilChanged(),
            ) { item, here, playingUid -> Triple(item, here, playingUid) }.collectLatest { (item, here, playingUid) ->
                // Un titre de blind test n'est pas une écoute : il n'entre ni dans l'historique ni dans le Wrapped.
                val counted = item?.takeIf { it.addedBy != fr.lulu.unison.session.BlindLogic.BLIND_ADDER }
                var last = SystemClock.elapsedRealtime()
                suspend fun tick(playedMs: Long) {
                    val events = counter.update(counted, here, playedMs, playback.positionMs(), playback.durationMs(), System.currentTimeMillis())
                    // Jusqu'au bout même si on change de titre.
                    if (events.isNotEmpty()) withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { events.forEach { record(it) } }
                }
                tick(0)
                while (counted != null && playingUid == counted.uid) {
                    delay(LISTEN_TICK_MS)
                    val now = SystemClock.elapsedRealtime()
                    tick(now - last)
                    last = now
                }
            }
        }
    }

    private suspend fun record(event: ListenCounter.Event) {
        when (event) {
            is ListenCounter.Event.Heard -> {
                val radio = event.item.addedBy == QueueItem.AUTO
                // Rattaché à la playlist ou à l'album d'où la file a été lancée ; la radio n'est rattachée à rien.
                library.recordPlay(event.item.track, if (radio) null else nowPlaying.contextOf(event.item.track.id), radio)
            }
            is ListenCounter.Event.Listened -> {
                library.recordListen(event.item.track.id, event.item.addedBy == QueueItem.AUTO)
                runCatching { wrapped.record(event.track, event.startedAt) }
            }
            is ListenCounter.Event.Skipped -> library.recordSkip(event.item.track.id)
        }
    }

    /** Relit les dossiers de « Mes fichiers » (autorisation accordée, fichiers ajoutés…). */
    fun rescanLocal() { localChanged.tryEmit(Unit) }

    private fun startLocalMusic() {
        // Android prévient quand un fichier audio apparaît, change ou disparaît.
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { localChanged.tryEmit(Unit) }
        }
        runCatching { app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer) }
        // Les réglages lus sur le disque (pas la valeur par défaut d'avant lecture, qui viderait la liste).
        val folders = prefs.settings.map { LocalMusic.simplify(it.localFolders) }.distinctUntilChanged()
        scope.launch {
            var chosen: Set<String>? = null
            merge(folders.map { chosen = it }, localChanged.debounce(LOCAL_RESCAN_DEBOUNCE_MS)).collectLatest {
                val c = chosen ?: return@collectLatest
                runCatching { localMusic.scan(c) }.onFailure { Log.w("Unison", "scan des fichiers", it) }
                enrichLocal()
            }
        }
        // Réseau retrouvé, ou complément réactivé : on reprend ce qui manque.
        scope.launch { connectivity.online.drop(1).filter { it }.collect { enrichLocal() } }
        scope.launch { prefs.settings.map { it.enrichLocal }.distinctUntilChanged().drop(1).filter { it }.collect { enrichLocal() } }
    }

    private val enriching = kotlinx.coroutines.sync.Mutex()

    /** Complète la pochette, l'artiste ou l'album qui manquent aux fichiers, d'après YouTube Music. */
    private suspend fun enrichLocal() {
        if (!settings.value.enrichLocal || !connectivity.online.value || !enriching.tryLock()) return
        try {
            val updated = withContext(Dispatchers.IO) {
                localMusic.enrich { q -> catalog.search(q, SearchFilter.SONGS).filterIsInstance<SongItem>().map { it.track }.take(5) }
            }
            if (updated.isNotEmpty()) withContext(Dispatchers.IO) { updated.forEach { library.refreshTrack(it) } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Unison", "complément des fichiers", e)
        } finally {
            enriching.unlock()
        }
    }

    private companion object {
        const val LOCAL_RESCAN_DEBOUNCE_MS = 2_000L
        private const val SYNC_AFTER_CHANGE_MS = 2_000L
        private const val SHARE_PLAYBACK_TICK_MS = 1_000L
        private const val SYNC_EVERY_MS = 5 * 60_000L
        /** Relevé du temps joué, pendant la lecture seulement. */
        const val LISTEN_TICK_MS = 500L
        const val WARM_UP_DELAY_MS = 1_500L
    }
}

class UnisonApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        Texts.start(this)
        graph = AppGraph(this)
        graph.start()
    }

    /** La langue a changé, dans l'app ou dans les réglages d'Android : ce qui est déjà composé se refait. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Texts.refresh()
    }

    /**
     * Chargeur d'images de toute l'app : les pochettes apparaissent en fondu (pas pour une image déjà en
     * mémoire), et passent par le même client HTTP que le reste.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .crossfade(COVER_FADE_MS)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { graph.http })) }
        .build()

    private companion object {
        const val COVER_FADE_MS = 180
    }
}
