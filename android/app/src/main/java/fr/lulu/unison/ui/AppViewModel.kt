package fr.lulu.unison.ui

import coil3.request.SuccessResult
import coil3.request.ImageRequest
import coil3.SingletonImageLoader
import fr.lulu.unison.R
import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trackCountLabel
import fr.lulu.unison.i18n.trn
import kotlinx.coroutines.CancellationException
import fr.lulu.unison.youtube.YouTubeLogin
import fr.lulu.unison.youtube.MicroG
import android.util.Log
import android.app.Activity
import android.accounts.OperationCanceledException
import android.accounts.Account
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.UnisonApp
import fr.lulu.unison.data.Profile
import fr.lulu.unison.importer.ImportEntry
import fr.lulu.unison.importer.ImportUi
import fr.lulu.unison.importer.RemoteList
import fr.lulu.unison.artists.ArtistFeed
import fr.lulu.unison.library.DownloadRow
import fr.lulu.unison.library.ArtistRank
import fr.lulu.unison.library.HomeMix
import fr.lulu.unison.library.Pick
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.library.Recommendations
import fr.lulu.unison.library.LocalMusic
import fr.lulu.unison.library.LocalTrackId
import fr.lulu.unison.library.HomeRank
import fr.lulu.unison.library.HomeReplay
import fr.lulu.unison.library.Replay
import fr.lulu.unison.library.ArtistFeedCache
import fr.lulu.unison.library.ExploreCache
import fr.lulu.unison.apkshare.ApkSharer
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.RewindItem
import fr.lulu.unison.youtube.Explored
import fr.lulu.unison.youtube.AlbumCovers
import fr.lulu.unison.youtube.PlayerCovers
import fr.lulu.unison.youtube.YtParser
import fr.lulu.unison.library.LibraryEntry
import fr.lulu.unison.library.LibraryHit
import fr.lulu.unison.library.LibrarySource
import fr.lulu.unison.library.LibraryMix
import fr.lulu.unison.library.LibrarySearch
import fr.lulu.unison.library.SubscriptionRow
import fr.lulu.unison.library.DownloadState
import fr.lulu.unison.library.PlaylistSummary
import fr.lulu.unison.offline.DownloadStatus
import fr.lulu.unison.library.SavedRow
import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.lyrics.Lyrics
import fr.lulu.unison.model.BlindConfig
import fr.lulu.unison.model.BlindGame
import fr.lulu.unison.model.JoinInfo
import fr.lulu.unison.playback.SleepTimer
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.Track
import fr.lulu.unison.onboarding.Onboarding
import fr.lulu.unison.model.TransportKind
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.source.ManifestSource
import fr.lulu.unison.source.SourceConfig
import fr.lulu.unison.source.SourceHealth
import fr.lulu.unison.youtube.ArtistPage
import fr.lulu.unison.youtube.CollectionPage
import fr.lulu.unison.youtube.MAX_PAGES
import fr.lulu.unison.youtube.Quality
import fr.lulu.unison.youtube.plus
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.SearchFilter
import fr.lulu.unison.youtube.SongItem
import fr.lulu.unison.youtube.Section
import fr.lulu.unison.youtube.YtItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import fr.lulu.unison.wrapped.Wrapped
import fr.lulu.unison.wrapped.WrappedCard
import fr.lulu.unison.wrapped.WrappedPeriod
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Titre en cours tel que l'interface peut le montrer : jamais pendant un blind test, ce serait la réponse. */
private fun visibleItem(s: fr.lulu.unison.model.SessionSnapshot): QueueItem? = if (s.blind != null) null else s.anchor.item

/** Chargement d'une page du catalogue. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

sealed interface LyricsUi {
    data object Idle : LyricsUi
    data class Loading(val trackId: String) : LyricsUi
    data class Ready(val trackId: String, val lyrics: Lyrics) : LyricsUi
    data class Missing(val trackId: String) : LyricsUi
}

/** Étapes de l'ajout d'une source importée. */
sealed interface AddSourceUi {
    data object Idle : AddSourceUi
    data class Entering(val url: String = "", val error: String? = null) : AddSourceUi
    data class Checking(val url: String) : AddSourceUi
    data class Confirm(val url: String, val inspection: ManifestSource.Companion.Inspection) : AddSourceUi
}

/** Ce qui se passe côté « écouter ensemble ». */
sealed interface Busy {
    data object Idle : Busy
    data object Opening : Busy
    data class Joining(val hostName: String) : Busy
    data class Failed(val message: String) : Busy
}

/** Un Wrapped de la liste : sa période, son nombre d'écoutes, s'il est prêt (période finie) et s'il a déjà été ouvert. */
data class WrappedEntry(val period: WrappedPeriod, val plays: Int, val ready: Boolean, val seen: Boolean)

/** Les Wrapped qui ont de quoi raconter, les plus récents d'abord, et le dernier prêt pas encore ouvert, signalé dans les réglages. */
data class WrappedHome(val entries: List<WrappedEntry> = emptyList(), val unseen: WrappedEntry? = null)

/** Ce que l'accueil montre de la session : écoute partagée, nombre de membres, nom de l'hôte. */
data class SessionSummary(val shared: Boolean, val members: Int, val hostName: String) {
    companion object {
        fun of(s: fr.lulu.unison.model.SessionSnapshot) = SessionSummary(s.shared, s.members.size, s.hostName)
    }
}

data class SearchUi(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.SONGS,
    /** Vrai une fois la recherche lancée : on montre les résultats, plus les suggestions. */
    val submitted: Boolean = false,
    val suggestions: List<String> = emptyList(),
    val results: Load<List<YtItem>>? = null,
    /** Source importée où chercher, plutôt que dans YouTube Music. */
    val sourceId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as UnisonApp).graph
    private val sessions = graph.sessions
    private val catalog = graph.catalog
    private val library = graph.library
    val updates = graph.updates

    val snapshot = sessions.snapshot
    val joinInfo = sessions.joinInfo
    val linkStatus = sessions.status
    val listenHere = sessions.listenHere
    val player = graph.playback.state
    val driftMs = graph.playback.driftMs

    /** Minuteur de sommeil armé, ou null. Il ne sert qu'en écoute seul. */
    val sleepTimer = graph.playback.sleep.state
    fun sleepTimerRemainingMs(): Long? = graph.playback.sleep.remainingMs()
    fun startSleepTimer(minutes: Int) {
        graph.playback.sleep.startIn(minutes)
        val shown = minutes.coerceIn(1, SleepTimer.MAX_MIN)
        toast(tr(R.string.music_will_stop_in, when {
            shown < 60 -> tr(R.string.duration_minutes, shown)
            shown % 60 == 0 -> trn(R.plurals.n_hours, shown / 60)
            else -> tr(R.string.duration_hours_minutes, shown / 60, "%02d".format(shown % 60))
        }))
    }
    fun sleepAtTrackEnd() { graph.playback.sleep.startAtTrackEnd(); toast(tr(R.string.music_will_stop_at_the_end_of)) }
    fun cancelSleepTimer() { graph.playback.sleep.cancel(); toast(tr(R.string.sleep_timer_off)) }

    // Morceaux du snapshot de session, pour que chaque écran ne se recompose qu'à ce qui le concerne
    // (le snapshot entier change à chaque mouvement de file, d'ancre ou de membre).
    /** Titre en cours, ou null quand rien ne joue. */
    val currentItem: StateFlow<QueueItem?> = snapshot.map { visibleItem(it) }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, visibleItem(snapshot.value))
    private val covers = AlbumCovers(
        search = { q -> withTimeoutOrNull(8_000) { catalog.search(q, SearchFilter.SONGS) }.let { it ?: error("trop long") }.filterIsInstance<SongItem>().map { it.track } },
        preload = { url ->
            val request = ImageRequest.Builder(app).data(YtParser.resize(url, PLAYER_ART_PX)).size(PLAYER_ART_PX).build()
            SingletonImageLoader.get(app).execute(request) is SuccessResult
        },
    )
    /** Images à montrer dans le lecteur : la pochette de l'album à la place de la miniature d'un clip. */
    val playerCovers: StateFlow<PlayerCovers> = covers.shown

    init {
        // Toute la rangée du lecteur : la pochette est prête quand le titre arrive. Rien pendant un blind test.
        val searches = mutableMapOf<String, Job>()
        viewModelScope.launch {
            combine(snapshot, graph.connectivity.online) { s, online ->
                ArtSlides.tracks(s) to (online && s.blind == null)
            }.distinctUntilChanged().collect { (tracks, search) ->
                // Une recherche en cours continue quand on change de titre, tant que le sien reste dans la rangée.
                val wanted = if (search) tracks.map { it.id } else emptyList()
                (searches.keys - wanted.toSet()).forEach { searches.remove(it)?.cancel() }
                if (!search) covers.settle(tracks)
                else tracks.forEach { t -> if (searches[t.id]?.isActive != true) searches[t.id] = viewModelScope.launch { covers.find(t) } }
            }
        }
    }

    val playing: StateFlow<Boolean> = snapshot.map { it.anchor.playing }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, snapshot.value.anchor.playing)
    val sessionSummary: StateFlow<SessionSummary> = snapshot.map { SessionSummary(it.shared, it.members.size, it.hostName) }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, SessionSummary.of(snapshot.value))
    val settings = graph.settings

    /** Partie de blind test en cours (ou terminée, classement à l'écran), sinon null. */
    val blind: StateFlow<BlindGame?> = snapshot.map { it.blind }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, snapshot.value.blind)

    /** L'heure de l'hôte, pour caler les comptes à rebours du jeu sur les mêmes instants chez tout le monde. */
    fun hostNow(): Long = sessions.hostNow()

    private var preparingLyrics: kotlinx.coroutines.Job? = null
    fun startBlindTest(chosen: List<Track>, config: BlindConfig) {
        preparingLyrics?.cancel()
        // Un fichier de ce téléphone ne peut pas se lire chez les autres joueurs.
        val tracks = if (sessions.snapshot.value.shared) chosen.filterNot { LocalTrackId.isLocal(it.id) } else chosen
        if (config.impostor && (sessions.snapshot.value.members.size < 3 || config.rounds < 2)) {
            toast(tr(R.string.you_need_three_players_and_at_least))
            return
        }
        if (!config.lyrics) return send(Cmd.BlindStart(tracks, config))
        val session = sessions.snapshot.value.sessionId
        toast(tr(R.string.preparing_the_lyrics))
        preparingLyrics = viewModelScope.launch {
            val questions = fr.lulu.unison.session.lyricQuestions(tracks, config) { track -> runCatching { graph.lyrics.lyricsFor(track) }.getOrNull() }
            if (sessions.snapshot.value.sessionId != session) return@launch
            if (questions.isEmpty()) toast(tr(R.string.no_usable_lyrics_in_this_selection))
            else send(Cmd.BlindStart(tracks, config, questions))
        }
    }
    fun answerBlindText(round: Int, text: String) = send(Cmd.BlindAnswer(round, -1, text))
    fun answerBlind(round: Int, choice: Int) = send(Cmd.BlindAnswer(round, choice))
    fun endBlindTest() = send(Cmd.BlindEnd)

    val updateState = updates.state
    val isHost: Boolean get() = sessions.isHost
    val myId: String get() = sessions.active.value.me.id

    val profile: StateFlow<Profile?> = graph.prefs.profile.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val favorites: StateFlow<List<Track>> = library.favorites.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val favoriteIds: StateFlow<Set<String>> = library.favoriteIds.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val history: StateFlow<List<Track>> = library.history.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val mostPlayed: StateFlow<List<Track>> = library.mostPlayed.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val playlists: StateFlow<List<PlaylistSummary>> = library.playlists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val saved: StateFlow<List<SavedRow>> = library.saved.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Playlists intelligentes qui ont assez de titres ; null au chargement. */
    val smartPlaylists: StateFlow<Map<SmartPlaylist, List<Track>>?> =
        graph.smartPlaylists.lists.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // --- Accueil : ce qu'on écoute ---

    /**
     * Endroits de la bibliothèque tels qu'ils sont maintenant (nom, nombre de titres), par clé, et l'ordre de
     * repli pour une bibliothèque qui n'a pas encore d'écoutes : favoris, plus écoutés, playlists, albums
     * enregistrés, téléchargements.
     */
    private val places: Flow<Pair<Map<String, PlayContext>, List<PlayContext>>> = combine(Texts.locale.flatMapLatest { places() }, smartPlaylists, Texts.locale) { (live, cold), smart, _ ->
        // Une playlist intelligente ne devient un raccourci qu'une fois écoutée.
        live + smart.orEmpty().map { (kind, tracks) -> PlayContext.smart(kind, tracks.firstOrNull()?.cover, trackCountLabel(tracks.size)) }.associateBy { it.key } to cold
    }

    private fun places() = combine(
        library.playlists, library.saved, library.favorites, library.mostPlayed, library.downloads,
    ) { lists, saved, favs, most, dls ->
        val done = dls.count { it.state == DownloadState.DONE }
        val cold = buildList {
            if (favs.isNotEmpty()) add(PlayContext.Favorites.copy(subtitle = trackCountLabel(favs.size)))
            if (most.size >= 5) add(PlayContext.MostPlayed.copy(subtitle = trackCountLabel(most.size)))
            lists.forEach { add(PlayContext.playlist(it.pid, it.name, it.cover, trackCountLabel(it.count))) }
            saved.forEach { add(PlayContext.collection(it.browseId, it.title, it.subtitle.ifBlank { if (it.isAlbum) tr(R.string.album) else tr(R.string.playlist) }, it.thumbnail, it.isAlbum)) }
            if (done > 0) add(PlayContext.Downloads.copy(subtitle = trackCountLabel(done)))
        }
        cold.associateBy { it.key } to cold
    }

    /** Raccourcis du haut de l'accueil : ce qu'on écoute en ce moment et souvent. Null au chargement. */
    val shortcuts: StateFlow<List<PlayContext>?> = combine(library.contexts, places, graph.subscriptions.ids) { rows, (live, cold), followed ->
        // Deux par ligne : un nombre pair de cases, sauf quand il n'y en a qu'une.
        HomeRank.shortcuts(rows, live, cold, System.currentTimeMillis(), followed).let { if (it.size > 1 && it.size % 2 == 1) it.dropLast(1) else it }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** « Réécouter » : albums, playlists et artistes écoutés, et titres lancés seuls. */
    val rewind: StateFlow<List<RewindItem>> = combine(library.contexts, places, library.historyRows, shortcuts) { rows, (live, _), history, top ->
        HomeRank.rewind(rows, live, history, exclude = top.orEmpty().mapTo(HashSet()) { it.key })
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _replay = MutableStateFlow(Replay())
    /** Ce qu'on aime déjà, à réécouter ; composé à chaque chargement de l'accueil, pas à chaque écoute. */
    val replay: StateFlow<Replay> = _replay.asStateFlow()

    private val _homeSeed = MutableStateFlow(kotlin.random.Random.nextInt())
    /** Change à chaque nouvelle composition de l'accueil. */
    val homeSeed: StateFlow<Int> = _homeSeed.asStateFlow()

    private fun loadReplay() = viewModelScope.launch {
        val rows = library.historyRows.first()
        val favorites = library.favoriteRows()
        val counts = runCatching { graph.wrapped.counts() }.getOrDefault(emptyList())
        val now = System.currentTimeMillis()
        val trusted = trustedArtists(library.allSubscriptions(), library.favorites.first(), now)
        _replay.value = withContext(Dispatchers.Default) {
            HomeReplay.build(rows, favorites, counts, trusted, hiddenRecommendations.value, hiddenArtists.value, now, _homeSeed.value)
        }
    }

    // --- Hors ligne ---

    private val downloads = graph.downloads
    /** État de chaque titre téléchargé ou en cours (repère sur les lignes de titre). */
    val downloadStatus: StateFlow<Map<String, DownloadStatus>> = downloads.status
    val downloadRows: StateFlow<List<DownloadRow>> = downloads.rows.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val downloadsPaused: StateFlow<Boolean> = downloads.paused
    val waitingForWifi: StateFlow<Boolean> = downloads.waitingForWifi
    val online: StateFlow<Boolean> = graph.connectivity.online

    /** Paroles du titre en cours, cherchées dès qu'il change. */
    val lyrics: StateFlow<LyricsUi> = snapshot.map { if (it.blind != null) null else it.anchor.item?.track }
        .distinctUntilChangedBy { it?.id }
        .transformLatest { track ->
            if (track == null) { emit(LyricsUi.Idle); return@transformLatest }
            emit(LyricsUi.Loading(track.id))
            // Sans artiste (titre d'une page d'album enregistré avant correction) : on le redemande à YouTube Music.
            val target = if (fr.lulu.unison.lyrics.LyricsQuery.artist(track).isNotBlank() || !online.value || LocalTrackId.isLocal(track.id)) track
            else withTimeoutOrNull(5_000) { runCatching { catalog.track(track.id) }.getOrNull() }
                ?.artist?.takeIf { it.isNotBlank() }?.let { track.copy(artist = it) } ?: track
            val found = runCatching { graph.lyrics.lyricsFor(target) }.getOrNull()
            emit(if (found != null) LyricsUi.Ready(track.id, found) else LyricsUi.Missing(track.id))
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LyricsUi.Idle)

    private val _message = MutableStateFlow<String?>(null)
    /** Message bref affiché en bas de l'écran. */
    val message: StateFlow<String?> = _message.asStateFlow()
    private var messageJob: Job? = null

    fun toast(text: String) {
        messageJob?.cancel()
        _message.value = text
        messageJob = viewModelScope.launch { delay(2_600); _message.value = null }
    }

    /** Le message est balayé avant la fin de son délai. */
    fun dismissMessage() {
        messageJob?.cancel()
        _message.value = null
    }

    fun onResume() {
        updates.resumeAfterPermission()
        microG.refresh()
        microG.resumeAfterPermission()
        wrappedTick.value++
        graph.smartPlaylists.refresh()
        refreshStaleHome()
        // Retour dans l'app : on récupère ce qui s'est passé sur les autres appareils.
        if (System.currentTimeMillis() - graph.librarySync.ui.value.lastAt > 30_000) viewModelScope.launch { graph.librarySync.run() }
    }

    // --- Lecture ---

    fun positionMs(): Long = graph.playback.positionMs()
    fun durationMs(): Long = graph.playback.durationMs()
    fun send(cmd: Cmd) = sessions.send(cmd)

    val undoQueue = MutableStateFlow<(() -> Boolean)?>(null)
    fun removePending(cmd: Cmd) {
        if (sessions.active.value !== sessions.local) {
            send(cmd)
            return
        }
        val undo = sessions.local.removePending(cmd) ?: return
        undoQueue.value = undo
        viewModelScope.launch {
            delay(6000)
            undoQueue.compareAndSet(undo, null)
        }
    }

    fun undoRemoval() {
        val restore = undoQueue.value ?: return
        undoQueue.value = null
        if (sessions.active.value !== sessions.local || !restore()) toast(tr(R.string.the_queue_has_changed_cant_undo))
    }

    private val devicesPrefs = app.getSharedPreferences("devices", 0)
    val autoResume = MutableStateFlow(devicesPrefs.getBoolean("autoResume", false))
    fun setAutomaticResume(on: Boolean) {
        devicesPrefs.edit().putBoolean("autoResume", on).apply()
        autoResume.value = on
    }

    init {
        if (autoResume.value) viewModelScope.launch {
            val active = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                graph.remote.devices.first { list -> list.any { it.playing } }
            } ?: return@launch
            val device = active.singleOrNull { it.playing } ?: return@launch
            val track = device.track ?: return@launch
            if (!autoResume.value || !device.pickable || !graph.remotePlayer.mine() ||
                graph.remote.target.value != null || sessions.local.snapshot.value.anchor.playing ||
                track.id.startsWith("local:") || track.id.startsWith("blind:")) return@launch
            graph.remote.send(device.id, fr.lulu.unison.account.Remote.Action.Pause)
            sessions.local.playAt(track, device.positionMs)
            toast(tr(R.string.playback_resumed_from, device.name))
        }
    }
    /** « Précédent » relancerait le titre en cours au lieu de revenir au titre d'avant. */
    fun previousRestarts(): Boolean = fr.lulu.unison.session.previousRestarts(snapshot.value, hostNow())
    fun togglePlay() = send(if (snapshot.value.anchor.playing) Cmd.Pause else Cmd.Resume)

    /**
     * Toucher un titre : seul, on le lance tout de suite (avec ses voisins de liste) ;
     * à plusieurs, on l'ajoute à la file commune plutôt que de couper ce que tout le monde écoute.
     */
    fun play(tracks: List<Track>, index: Int = 0, from: PlayContext? = null) {
        val track = tracks.getOrNull(index) ?: return
        if (snapshot.value.shared && snapshot.value.anchor.item != null) {
            send(Cmd.AddTrack(track)); toast(tr(R.string.added_to_queue))
        } else {
            launchedFrom(from, tracks, chosen = track.id)
            send(Cmd.PlayTracks(tracks, index))
        }
    }

    /**
     * Retient d'où vient la file qu'on lance ([from] : playlist, album… ou null) et le titre touché ([chosen]), pour
     * l'historique et l'accueil.
     */
    private fun launchedFrom(from: PlayContext?, tracks: List<Track>, chosen: String? = null) {
        // Une playlist encore en chargement ne doit pas remplacer ce qu'on vient de lancer.
        startingCollection?.cancel()
        viewModelScope.launch { graph.nowPlaying.set(from, tracks.map { it.id }, chosen) }
    }
    private var startingCollection: Job? = null

    /**
     * « Tout lire » : remplace la file, même à plusieurs (c'est une action explicite).
     * [shuffle] : bouton « Aléatoire » ; l'aléatoire s'active, l'ordre de la liste reste mémorisé.
     */
    fun playAll(tracks: List<Track>, shuffle: Boolean = false, from: PlayContext? = null) {
        if (tracks.isEmpty()) return
        launchedFrom(from, tracks)
        send(Cmd.PlayTracks(tracks, 0, shuffle = shuffle))
    }

    fun toggleShuffle() {
        val on = !snapshot.value.shuffle
        send(Cmd.SetShuffle(on))
        toast(if (on) tr(R.string.shuffle_on) else tr(R.string.shuffle_off))
    }

    fun playNext(track: Track) { send(Cmd.AddTrack(track, playNext = true)); toast(tr(R.string.will_play_next)) }
    fun addToQueue(track: Track) { send(Cmd.AddTrack(track)); toast(tr(R.string.added_to_queue)) }
    fun addAllToQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        send(Cmd.AddTracks(tracks)); toast(trn(R.plurals.n_tracks_added_to_queue, tracks.size))
    }

    fun playAllNext(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        send(Cmd.AddTracks(tracks, playNext = true))
        toast(if (tracks.size == 1) tr(R.string.will_play_next) else trn(R.plurals.n_tracks_will_play_next, tracks.size))
    }

    /** Sélection : tout en favoris, ou tout retiré quand tout y est déjà. */
    fun toggleFavorites(tracks: List<Track>) = viewModelScope.launch {
        if (tracks.isEmpty()) return@launch
        val on = tracks.any { it.id !in favoriteIds.value }
        tracks.distinctBy { it.id }.forEach { library.setFavorite(it, on) }
        toast(if (on) tr(R.string.added_all_to_favorites) else tr(R.string.removed_all_from_favorites))
    }

    fun removeFromPlaylist(rowIds: List<Long>) = viewModelScope.launch {
        rowIds.forEach { library.removeFromPlaylist(it) }
        toast(if (rowIds.size == 1) tr(R.string.removed_from_playlist) else trn(R.plurals.n_tracks_removed, rowIds.size))
    }

    /** Lance le titre seul et laisse la radio automatique prolonger la file. */
    fun startRadio(track: Track) {
        launchedFrom(null, listOf(track), chosen = track.id)
        send(Cmd.SetAutoplay(true))
        send(Cmd.PlayTracks(listOf(track), 0))
    }

    /** D'où vient le titre en cours, pour le haut du lecteur. */
    val playOrigin: StateFlow<PlayOrigin> = combine(
        snapshot.distinctUntilChangedBy { listOf(it.anchor.item?.uid, it.shared, it.hostName) }, graph.nowPlaying.changes,
    ) { snap, _ ->
        playOrigin(snap, isHost, snap.anchor.item?.let { graph.nowPlaying.contextOf(it.track.id) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlayOrigin())

    /** Avance ou recule de [deltaMs] dans le titre en cours. */
    fun seekBy(deltaMs: Long) {
        val duration = durationMs()
        if (duration > 0) send(Cmd.Seek((positionMs() + deltaMs).coerceIn(0, (duration - 1_000).coerceAtLeast(0))))
    }

    /** Page de l'artiste d'un titre, d'après son nom : parmi les artistes suivis, sinon sur YouTube Music. */
    suspend fun findArtist(track: Track): String? {
        for (name in ArtistMatch.names(track.artist)) {
            subscribed.value.firstOrNull { ArtistMatch.same(it.name, name) }?.let { return it.browseId }
            val found = try {
                catalog.search(name, SearchFilter.ARTISTS).filterIsInstance<ArtistItem>()
            } catch (e: CancellationException) { throw e } catch (_: Exception) { toast(OFFLINE); return null }
            ArtistMatch.pick(name, found)?.let { return it.browseId }
        }
        toast(tr(R.string.artist_page_not_found))
        return null
    }

    // --- Bibliothèque ---

    val hiddenRecommendations = graph.hiddenRecommendations
    fun toggleRecommendation(id: String) {
        graph.toggleRecommendation(id)
        toast(if (id in hiddenRecommendations.value) tr(R.string.removed_from_recommendations) else tr(R.string.recommendations_turned_back_on))
    }

    val hiddenArtists = graph.hiddenArtists
    private fun isHiddenTrack(t: Track) = t.id in hiddenRecommendations.value || Recommend.isHiddenArtist(t, hiddenArtists.value)

    /** Ne plus recommander l'artiste d'un titre (ou à nouveau). */
    fun toggleArtistRecommendation(track: Track) {
        val key = Recommend.mainArtist(track).ifEmpty { return }
        graph.toggleArtistRecommendation(key)
        toast(if (key in hiddenArtists.value) tr(R.string.this_artist_wont_be_recommended_anymore) else tr(R.string.recommendations_turned_back_on))
    }

    fun toggleFavorite(track: Track) = viewModelScope.launch {
        val on = track.id !in favoriteIds.value
        library.setFavorite(track, on)
        toast(if (on) tr(R.string.added_to_favorites) else tr(R.string.removed_from_favorites))
    }

    fun createPlaylist(name: String, with: List<Track> = emptyList()) = viewModelScope.launch {
        if (name.isBlank()) return@launch
        val pid = library.createPlaylist(name)
        if (with.isNotEmpty()) library.addToPlaylist(pid, with)
        toast(tr(R.string.playlist_created, name.trim()))
    }

    fun addToPlaylist(playlist: PlaylistSummary, tracks: List<Track>) = viewModelScope.launch {
        val added = library.addToPlaylist(playlist.pid, tracks)
        toast(if (added == 0) tr(R.string.already_in, playlist.name) else tr(R.string.added_to, playlist.name))
    }

    fun playlistTracks(pid: Long) = library.playlistTracks(pid)
    fun playlistRow(pid: Long) = library.playlist(pid)
    fun removeFromPlaylist(rowId: Long) = viewModelScope.launch { library.removeFromPlaylist(rowId) }
    fun renamePlaylist(pid: Long, name: String) = viewModelScope.launch { if (name.isNotBlank()) library.renamePlaylist(pid, name) }
    fun deletePlaylist(pid: Long) = viewModelScope.launch { library.deletePlaylist(pid) }
    fun clearHistory() = viewModelScope.launch { library.clearHistory() }

    // --- Wrapped ---

    private val wrappedTick = MutableStateFlow(0)

    val account: fr.lulu.unison.account.Account get() = graph.account
    val librarySync: fr.lulu.unison.account.LibrarySync get() = graph.librarySync

    private val dismissedResume = MutableStateFlow("")

    /**
     * Ce qu'on peut reprendre d'un autre appareil. Le compte n'est relu qu'à des moments précis : l'app arrive à
     * l'écran, la musique s'arrête ici, ou la liste des appareils ouverts change (celui qui s'en va a peut-être
     * laissé une écoute). Rien n'est proposé pendant qu'on écoute quelque chose ici.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val resumeOffer: StateFlow<fr.lulu.unison.account.Resume.Offer?> by lazy {
        val remote = kotlinx.coroutines.flow.combine(
            graph.foreground,
            sessions.snapshot.map { it.anchor.playing }.distinctUntilChanged(),
            graph.remote.devices.map { list -> list.map { it.id }.toSet() }.distinctUntilChanged(),
        ) { shown, playing, _ -> shown && !playing }
            .mapLatest { wanted -> if (wanted) graph.librarySync.remotePlayback() else null }
        kotlinx.coroutines.flow.combine(remote, sessions.snapshot, dismissedResume, graph.remote.devices) { offer, s, dismissed, open ->
            val here = s.anchor
            offer?.takeIf {
                // Un appareil ouvert en ce moment se choisit dans le lecteur : la proposition ne sert que pour un appareil fermé.
                !here.playing && !s.shared && it.track.id != dismissed && open.none { d -> d.pickable && d.id == it.device } &&
                    // Déjà au même endroit du même titre : rien à proposer.
                    !(here.item?.track?.id == it.track.id && kotlin.math.abs(here.positionMs - it.positionMs) < fr.lulu.unison.account.Resume.JUMP_MS)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)
    }

    /** Les autres appareils du compte ouverts en ce moment. */
    val remoteDevices: StateFlow<List<fr.lulu.unison.account.Remote.Device>> get() = graph.remote.devices
    /** Celui qu'on pilote, ou null si la musique se joue ici. */
    val remoteTarget: StateFlow<String?> get() = graph.remote.target

    /** Faux pendant qu'on est invité d'une session, à plusieurs, ou qu'une invitation est en cours : choisir un
     * appareil ne ferait alors rien (voir [fr.lulu.unison.session.SessionManager.control]). */
    val canPickDevice: StateFlow<Boolean> =
        combine(sessions.guest, sessions.joinInfo, sessions.local.snapshot.map { it.shared }.distinctUntilChanged()) { guest, joinInfo, shared ->
            !fr.lulu.unison.session.SessionManager.blocksControl(guest != null, shared, joinInfo != null)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Choisit où la musique se joue : null pour ce téléphone. */
    fun playOn(device: String?) = graph.remote.choose(device, graph.remotePlayer)

    fun dismissResume(trackId: String) { dismissedResume.value = trackId }

    fun resumeHere() = viewModelScope.launch {
        // La position a pu avancer depuis l'affichage.
        val offer = graph.librarySync.remotePlayback()
        if (offer == null) toast(tr(R.string.nothing_left_to_resume)) else {
            // S'il est joignable en direct, il se met en pause immédiatement.
            graph.remote.send(offer.device, fr.lulu.unison.account.Remote.Action.Pause)
            graph.sessions.local.playAt(offer.track, offer.positionMs)
            // La ligne du compte est maintenant la nôtre : l'offre ne revient pas sur les autres appareils.
            graph.librarySync.publishPlayback(fr.lulu.unison.account.Resume.Playing(offer.track, offer.positionMs, true), fr.lulu.unison.account.Resume.deviceName)
        }
    }

    /** Page « Compte Unison » : une demande est en cours, et ce qu'il faut dire à l'utilisateur. */
    data class AccountUi(val busy: Boolean = false, val message: String? = null)
    private val _accountUi = MutableStateFlow(AccountUi())
    val accountUi: StateFlow<AccountUi> = _accountUi.asStateFlow()

    /**
     * Ces demandes vont jusqu'au bout même si on quitte la page, tourne l'écran ou ferme l'app : arrêtées au milieu,
     * elles laisseraient la bibliothèque à moitié effacée.
     */
    private fun accountAction(block: suspend () -> String?) {
        if (_accountUi.value.busy) return
        _accountUi.value = AccountUi(busy = true)
        graph.scope.launch {
            var message: String? = null
            try {
                message = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Unison", "compte", e)
                message = tr(R.string.the_request_didnt_go_through_try_again)
            } finally { _accountUi.value = AccountUi(message = message) }
        }
    }

    fun signInUnison(email: String, password: String, create: Boolean) = accountAction {
        when (val result = if (create) account.signUp(email, password) else account.signIn(email, password)) {
            fr.lulu.unison.account.AccountResult.SignedIn -> null
            fr.lulu.unison.account.AccountResult.ConfirmEmail -> tr(R.string.check_your_email_and_open_the_link)
            is fr.lulu.unison.account.AccountResult.Failed -> result.message
        }
    }
    fun deleteUnisonAccount() = accountAction {
        (account.deleteAccount() as? fr.lulu.unison.account.AccountResult.Failed)?.message ?: tr(R.string.account_deleted)
    }
    fun adoptLibrary(keepHere: Boolean) = accountAction { librarySync.adopt(keepHere); null }
    fun signOutUnison() { graph.scope.launch { account.signOut() } }
    fun syncLibrary() { graph.scope.launch { librarySync.run() } }
    fun clearAccountMessage() { if (!_accountUi.value.busy) _accountUi.value = AccountUi() }

    /** Finishes signing in from the confirmation email link, then says how it went. */
    fun completeEmailLink(link: String) = viewModelScope.launch {
        when (val result = account.completeEmailLink(link)) {
            fr.lulu.unison.account.AccountResult.SignedIn -> toast(tr(R.string.address_confirmed_youre_signed_in))
            is fr.lulu.unison.account.AccountResult.Failed -> toast(result.message)
            fr.lulu.unison.account.AccountResult.ConfirmEmail -> Unit
        }
    }

    /** Une synchro qui vient de finir a pu apporter des écoutes : les Wrapped se recalculent. */
    init {
        viewModelScope.launch { graph.librarySync.ui.map { it.lastAt }.distinctUntilChanged().collect { wrappedTick.value++ } }
    }

    /** Menu développeur débloqué, et Wrapped ouvrable sans le minimum d'écoutes. */
    val devMode: StateFlow<Boolean> = graph.prefs.devMode.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val devWrappedNoMin: StateFlow<Boolean> = graph.prefs.devWrappedNoMin.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val autoUpdate: StateFlow<Boolean> = graph.prefs.autoUpdate.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setAutoUpdate(on: Boolean) = viewModelScope.launch {
        graph.prefs.setAutoUpdate(on)
        if (on) updates.check() else updates.dismiss()
    }
    fun setDevMode(on: Boolean) = viewModelScope.launch { graph.prefs.setDevMode(on) }
    fun setDevWrappedNoMin(on: Boolean) = viewModelScope.launch { graph.prefs.setDevWrappedNoMin(on) }
    /** Les Wrapped terminés sont de nouveau signalés comme nouveaux. */
    fun resetWrappedSeen() = viewModelScope.launch { graph.prefs.resetWrappedSeen() }

    /**
     * Un Wrapped par mois écoulé et un par année écoulée, prêts dès le 1er du mois suivant (le 1er janvier pour
     * l'année) ; le mois et l'année en cours ne sont qu'un aperçu. Seules les périodes qui ont assez d'écoutes
     * y figurent. [WrappedHome.unseen] : le plus récent Wrapped prêt qu'on n'a pas encore ouvert.
     */
    val wrappedHome: StateFlow<WrappedHome> = combine(graph.wrapped.firstPlay.distinctUntilChanged(), graph.prefs.wrappedSeen, wrappedTick, devWrappedNoMin) { first, seen, _, noMin ->
        val minPlays = if (noMin) 1 else fr.lulu.unison.wrapped.WrappedStats.MIN_PLAYS
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val entries = WrappedPeriod.all(first, now, zone).mapNotNull { period ->
            val plays = graph.wrapped.count(period)
            if (plays < minPlays) null
            else WrappedEntry(period, plays, ready = period.isOver(now, zone), seen = period.key in seen)
        }
        WrappedHome(entries, entries.firstOrNull { it.ready && !it.seen })
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Eagerly, WrappedHome())

    /** Le Wrapped d'une période, calculé sur le téléphone ; null s'il n'y a pas assez d'écoutes. */
    suspend fun wrapped(key: String): Wrapped? {
        val period = WrappedPeriod.parse(key) ?: return null
        return withContext(Dispatchers.IO) { graph.wrapped.build(period, if (devWrappedNoMin.value) 1 else fr.lulu.unison.wrapped.WrappedStats.MIN_PLAYS) }
    }

    /** Un Wrapped terminé qu'on vient d'ouvrir n'est plus signalé comme nouveau. */
    fun markWrappedSeen(key: String) = viewModelScope.launch {
        val period = WrappedPeriod.parse(key) ?: return@launch
        if (period.isOver(System.currentTimeMillis(), ZoneId.systemDefault())) graph.prefs.markWrappedSeen(key)
    }

    /** Ce qu'on envoie à un ami pour son quiz : le résumé de ce Wrapped, sous le nom du profil. */
    fun wrappedCard(w: Wrapped): WrappedCard = WrappedCard.of(w, profile.value?.name.orEmpty())

    /** Efface le journal d'écoutes : les Wrapped déjà passés disparaissent avec lui. */
    /** Efface le journal des écoutes ici, puis sur le compte s'il y en a un. */
    fun clearWrappedData() = viewModelScope.launch {
        withContext(Dispatchers.IO) { graph.wrapped.clear() }
        graph.librarySync.forgetPlays()
    }

    /** Garde ces titres sur le téléphone pour les écouter sans réseau. */
    fun download(requested: List<Track>) {
        val tracks = requested.filterNot { LocalTrackId.isLocal(it.id) }
        if (tracks.isEmpty()) { toast(tr(R.string.already_on_your_phone)); return }
        val missing = tracks.filter { downloadStatus.value[it.id] == null || downloadStatus.value[it.id]?.state == DownloadState.FAILED }
        if (missing.isEmpty()) { toast(if (tracks.size == 1) tr(R.string.already_downloaded) else tr(R.string.everything_is_already_downloaded)); return }
        downloads.download(missing)
        toast(
            when {
                downloads.paused.value -> tr(R.string.added_downloads_are_paused)
                missing.size == 1 -> tr(R.string.download_started)
                else -> trn(R.plurals.n_tracks_to_download, missing.size)
            },
        )
    }

    fun shareApp(context: Context) {
        viewModelScope.launch { if (!ApkSharer.share(context)) toast(tr(R.string.not_enough_space_on_the_phone_to)) }
    }

    // --- Mes fichiers ---

    /** Fichiers audio du téléphone ajoutés par l'utilisateur. */
    val localTracks: StateFlow<List<Track>> = graph.localMusic.tracks

    /** Nombre de titres retirés de « Mes fichiers ». */
    val hiddenLocalCount: StateFlow<Int> = graph.localMusic.hiddenCount

    /** Retire des titres de « Mes fichiers » ; les fichiers restent sur le téléphone. */
    fun hideLocal(ids: List<String>) = viewModelScope.launch {
        if (ids.isEmpty()) return@launch
        withContext(Dispatchers.IO) { runCatching { graph.localMusic.hide(ids) } }
            .onSuccess { toast(if (ids.size == 1) tr(R.string.removed_from_my_files_the_file_is) else trn(R.plurals.n_tracks_removed_the_files_are_kept, ids.size)) }
            .onFailure { toast(tr(R.string.couldnt_remove)) }
    }

    fun restoreHiddenLocal() = viewModelScope.launch {
        withContext(Dispatchers.IO) { runCatching { graph.localMusic.restoreHidden() } }
            .onSuccess { toast(tr(R.string.tracks_shown_again)) }
            .onFailure { toast(tr(R.string.couldnt_show_them_again)) }
    }

    /** Vrai pendant la lecture des dossiers. */
    val scanningFiles: StateFlow<Boolean> = graph.localMusic.scanning

    /** Le droit de lire la musique du téléphone est accordé. */
    fun localAllowed() = graph.localMusic.allowed()

    /** Les dossiers du téléphone qui contiennent de la musique. */
    suspend fun audioFolders(): List<fr.lulu.unison.library.AudioFolder> = graph.localMusic.folders()

    fun setLocalFolders(folders: Set<String>) = viewModelScope.launch { graph.prefs.setLocalFolders(LocalMusic.simplify(folders)) }
    fun setEnrichLocal(on: Boolean) = viewModelScope.launch { graph.prefs.setEnrichLocal(on) }
    /** Relit les dossiers choisis (après avoir accordé l'autorisation, par exemple). */
    fun rescanLocal() = graph.rescanLocal()

    fun removeDownload(id: String) { downloads.remove(id); toast(tr(R.string.download_deleted)) }
    fun removeDownloads(ids: List<String>) { ids.forEach(downloads::remove); toast(tr(R.string.downloads_deleted)) }
    fun pauseDownload(id: String) = downloads.pause(id)
    fun resumeDownload(id: String) = downloads.resume(id)
    fun pauseDownloads() = downloads.pauseAll()
    fun resumeDownloads() = downloads.resumeAll()
    fun downloadSpace(): Pair<Long, Long> = downloads.spaceBytes() to downloads.freeBytes()
    fun setDownloadWifiOnly(on: Boolean) = viewModelScope.launch { graph.prefs.setDownloadWifiOnly(on) }

    // --- Artistes suivis ---

    private val subscriptions = graph.subscriptions
    val subscribedIds: StateFlow<Set<String>> = subscriptions.ids
    val subscribed: StateFlow<List<SubscriptionRow>> = subscriptions.list.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** L'accueil manque de goûts à deviner : il propose de choisir des artistes. Null tant que la base n'est pas lue. */
    val needsTaste: StateFlow<Boolean?> = combine(subscriptions.list, library.history, library.favorites) { followed, history, favorites ->
        Onboarding.needsTaste(followed.size, history.size, favorites.size)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _artistFeed = MutableStateFlow<ArtistFeed?>(null)
    /** Section « Tes artistes » de l'accueil ; null tant qu'elle n'est pas chargée (ou sans abonnement). */
    val artistFeed: StateFlow<ArtistFeed?> = _artistFeed.asStateFlow()

    fun toggleSubscription(browseId: String, name: String, thumbnail: String) = viewModelScope.launch {
        if (browseId in subscribedIds.value) {
            subscriptions.unsubscribe(browseId); toast(tr(R.string.you_no_longer_follow, name))
        } else {
            subscriptions.subscribe(browseId, name, thumbnail); toast(tr(R.string.youre_following, name))
        }
    }

    private fun loadArtistFeed() = viewModelScope.launch {
        val followed = library.allSubscriptions()
        if (followed.isEmpty()) { _artistFeed.value = null; return@launch }
        val scores = ArtistRank.scores(followed, library.historyRows.first(), library.contexts.first(), System.currentTimeMillis())
        // Les artistes viennent du téléphone et leurs sorties de la dernière fois : rien à attendre pour les montrer.
        val before = _artistFeed.value ?: graph.artistFeedCache.read().let { ArtistFeed(emptyList(), it?.popular.orEmpty(), it?.releases.orEmpty()) }
        _artistFeed.value = before.copy(artists = ArtistRank.order(followed, scores))
        val next = try { subscriptions.feed(scores = scores) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
        if (next.popular.isEmpty() && next.releases.isEmpty()) return@launch
        _artistFeed.value = next
        graph.artistFeedCache.write(ArtistFeedCache.Stored(next.popular, next.releases))
    }

    fun setPreferMyArtists(on: Boolean) = viewModelScope.launch { graph.prefs.setPreferMyArtists(on) }

    // --- Import ---

    private val importer = graph.importer
    val importState: StateFlow<ImportUi> = importer.state
    fun openImport(uri: android.net.Uri) = importer.open(uri)
    fun startImport() = importer.start()
    fun cancelImport() = importer.cancel()
    fun dismissImport() = importer.dismiss()
    fun openYouTubeImport() { _offerYouTubeImport.value = false; importer.openYouTubeAccount() }
    fun openImportLink(text: String) { if (!importer.openLink(text)) toast(tr(R.string.paste_a_link_to_a_youtube_music)) }
    fun importLists(choice: ImportUi.Choose, lists: List<RemoteList>, toFavorites: Boolean) = importer.importLists(choice.source, choice.name, lists, toFavorites)

    /** Le compte YouTube vient d'être connecté : proposer d'importer ses playlists. */
    private val _offerYouTubeImport = MutableStateFlow(false)
    val offerYouTubeImport: StateFlow<Boolean> = _offerYouTubeImport.asStateFlow()
    fun declineYouTubeImport() { _offerYouTubeImport.value = false }

    /** Un lien de playlist partagé vers Unison : la page d'import doit s'ouvrir. */
    private val _showImport = MutableStateFlow(false)
    val showImport: StateFlow<Boolean> = _showImport.asStateFlow()
    fun importShown() { _showImport.value = false }

    suspend fun importCandidates(entry: ImportEntry.Song, query: String? = null): List<Track>? = importer.candidates(entry, query)
    fun resolveImport(entry: ImportEntry.Song, track: Track) { importer.resolveManually(entry, track); toast(tr(R.string.added)) }

    fun toggleSaved(browseId: String, page: CollectionPage) = viewModelScope.launch {
        val on = saved.value.none { it.browseId == browseId }
        library.setSaved(SavedRow(browseId, page.title, page.artist.ifBlank { page.subtitle }, page.thumbnail, page.isAlbum, 0), on)
        toast(if (on) tr(R.string.added_to_library) else tr(R.string.removed_from_library))
    }

    // --- Catalogue ---

    private val _home = MutableStateFlow<Load<List<Section>>>(Load.Loading)
    val home: StateFlow<Load<List<Section>>> = _home.asStateFlow()

    private val _recommendations = MutableStateFlow(Recommendations())
    /** Mixes, titres et artistes à découvrir ; vide sans écoutes ni artistes suivis. */
    val recommendations: StateFlow<Recommendations> = _recommendations.asStateFlow()
    private var recommendJob: Job? = null

    private var exploreJob: Job? = null

    /**
     * Refait les recommandations quand elles ont plus de [RECOMMEND_TTL_MS] ou que les goûts ont changé ; [renew] en
     * compose d'autres dans tous les cas. Sans réseau, les dernières restent affichées.
     */
    private fun loadRecommendations(renew: Boolean = false): Job {
        recommendJob?.takeIf { it.isActive }?.let { return it }
        return viewModelScope.launch {
            try { recommend(renew) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Unison", "recommandations", e) }
        }.also { recommendJob = it }
    }

    /**
     * Compose tout de suite une sélection avec ce que YouTube Music a déjà répondu ces derniers jours, puis lui
     * redemande en arrière-plan ce qui date, pour la prochaine fois : l'accueil ne change pas pendant qu'on le regarde.
     * Le réseau n'est attendu que s'il manque trop de réponses.
     */
    private suspend fun recommend(renew: Boolean) {
        val now = System.currentTimeMillis()
        val cached = _recommendations.value.takeIf { !it.isEmpty } ?: graph.recommendCache.read()
        // Au lancement, un téléphone lent met du temps à composer : la dernière sélection comble l'attente.
        if (cached != null && _recommendations.value.isEmpty) viewModelScope.launch {
            delay(FIRST_PAINT_MS)
            if (_recommendations.value.isEmpty) _recommendations.value = cached
        }
        val hidden = hiddenRecommendations.value
        val hiddenArtists = graph.hiddenArtists.value
        val favorites = library.favorites.first()
        val tastes = withContext(Dispatchers.Default) {
            Recommend.tastes(library.historyRows.first(), favorites.mapTo(HashSet()) { it.id }, hidden, hiddenArtists, now)
        }
        val followed = library.allSubscriptions()
        fun allowed(t: Track) = t.id !in hidden && !Recommend.isHiddenArtist(t, hiddenArtists)
        // Peu d'écoutes : les favoris, puis un titre de chaque artiste suivi, disent déjà quelque chose.
        val sure = trustedArtists(followed, favorites, now).let { trusted -> withContext(Dispatchers.Default) { Recommend.sure(tastes, trusted) } }
        var starts = Recommend.seeds(sure, favorites.take(60).filter(::allowed))
        if (starts.size < Recommend.MIN_SEEDS && followed.isNotEmpty()) {
            val popular = _artistFeed.value?.popular?.ifEmpty { null } ?: runCatching { subscriptions.feed().popular }.getOrDefault(emptyList())
            val names = followed.mapTo(HashSet()) { Recommend.artistKey(it.name) }
            // Un duo peut commencer par quelqu'un d'autre : le mix porte de préférence le nom d'un artiste suivi.
            val mine = popular.filter(::allowed).sortedByDescending { Recommend.mainArtist(it) in names }
            starts = Recommend.seeds(sure, favorites.take(60).filter(::allowed) + mine)
        }
        starts = Recommend.completeSeeds(starts, tastes)
        if (starts.isEmpty()) { Log.i("Unison", "recommandations : pas encore de goûts connus"); return }

        val answers = graph.exploreCache.read().filterValues { now - it.at < ExploreCache.KEEP_MS }
        val ready = starts.filter { it.id in answers }
        val change = renew || Recommend.isStale(cached, starts.map { it.id }, now, RECOMMEND_TTL_MS)
        val instant = change && ready.isNotEmpty() && ready.size * 2 >= starts.size &&
            publish(ready, answers.mapValues { it.value.found }, tastes, followed, now)
        if (!instant && cached != null && _recommendations.value.isEmpty) _recommendations.value = cached

        val old = starts.map { it.id }.filter { id -> answers[id].let { it == null || now - it.at > RECOMMEND_TTL_MS } }
        if (old.isEmpty() || !online.value) return
        if (instant || !change) {
            if (exploreJob?.isActive != true) exploreJob = viewModelScope.launch { graph.exploreCache.add(explore(old), now) }
            return
        }
        val found = explore(old)
        graph.exploreCache.add(found, now)
        if (!publish(starts, answers.mapValues { it.value.found } + found, tastes, followed, now)) homeLoadedAt = 0
    }

    /** Les artistes qu'on aime à coup sûr : ceux vers qui l'on revient, ceux qu'on suit et ceux de nos favoris. */
    private suspend fun trustedArtists(followed: List<SubscriptionRow>, favorites: List<Track>, now: Long): Set<String> {
        val days = graph.wrapped.artistDays(now - REGULAR_WINDOW_MS)
        return withContext(Dispatchers.Default) {
            Recommend.regulars(days) + followed.map { Recommend.artistKey(it.name) } + favorites.flatMap(Recommend::artistKeys)
        }
    }

    private suspend fun explore(ids: List<String>): Map<String, Explored> = Recommend.exploreAll(ids) { id ->
        withTimeoutOrNull(12_000) {
            try { catalog.explore(id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.w("Unison", "titres proches indisponibles (${e::class.simpleName}: ${e.message})"); null
            }
        }
    }

    /** Compose et affiche une sélection à partir des réponses [found] ; faux s'il n'y a pas de quoi. */
    private suspend fun publish(starts: List<Track>, found: Map<String, Explored>, tastes: List<Recommend.Taste>, followed: List<SubscriptionRow>, now: Long): Boolean {
        val hidden = hiddenRecommendations.value
        val hiddenArtists = graph.hiddenArtists.value
        val seeds = starts.mapNotNull { t ->
            val e = found[t.id] ?: return@mapNotNull null
            Recommend.Seed(t, Recommend.displayArtist(t, tastes.map { x -> x.track.artist } + e.radio.map { x -> x.artist } + followed.map { x -> x.name }), e)
        }
        Log.i("Unison", "recommandations : ${seeds.size} titres de départ sur ${starts.size}")
        if (seeds.isEmpty()) return false
        val entries = library.entries()
        val shown = graph.shownLog.read()
        val next = withContext(Dispatchers.Default) {
            Recommend.build(
                seeds, tastes,
                known = entries.mapTo(HashSet()) { it.track.id } + graph.wrapped.trackIds(),
                knownSongs = entries.mapTo(HashSet()) { Recommend.songKey(it.track) },
                hidden = hidden, hiddenArtists = hiddenArtists, followed = followed.mapTo(HashSet()) { it.browseId }, shown = shown, now = now,
            )
        }
        if (next.isEmpty) return false
        _recommendations.value = next
        graph.recommendCache.write(next)
        graph.shownLog.add(next.discover.map { it.track.id }, now)
        return true
    }

    private val _refreshing = MutableStateFlow(false)
    /** Vrai pendant « tirer pour rafraîchir ». */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * L'utilisateur a tiré l'accueil vers le bas : une nouvelle sélection, tout de suite. Ce qui dépend encore du
     * réseau arrive ensuite, sans retenir l'indicateur.
     */
    fun refreshHome() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                recommendJob?.takeIf { it.isActive }?.let { withTimeoutOrNull(REFRESH_MAX_MS) { it.join() } }
                val shown = composeHome()
                // Assez longtemps pour qu'on voie que ça a répondu.
                delay(400)
                withTimeoutOrNull(REFRESH_MAX_MS) { shown.joinAll() }
            } finally { _refreshing.value = false }
        }
    }

    /** Lance un mix de l'accueil. */
    fun playHomeMix(mix: HomeMix) = playAll(mix.tracks.filterNot(::isHiddenTrack), from = PlayContext.mark(mix.key, mix.title))

    /** Écoute un titre « À découvrir », et les suivants à la suite. */
    fun playDiscovery(picks: List<Pick>, index: Int) = play(picks.map { it.track }, index, PlayContext.mark("discover", tr(R.string.discover)))

    /** Lit un album ou une playlist depuis sa carte, sans ouvrir sa page. */
    fun playCollection(browseId: String, shuffle: Boolean = false) {
        startingCollection?.cancel()
        startingCollection = withCollection(browseId, whole = true) { page ->
            playAll(page.tracks, shuffle, PlayContext.collection(browseId, page.title, page.artist.ifBlank { page.subtitle }, page.thumbnail, page.isAlbum))
        }
    }
    fun queueCollection(browseId: String) { withCollection(browseId, whole = true) { addAllToQueue(it.tracks) } }
    fun downloadCollection(browseId: String) { withCollection(browseId, whole = true) { download(it.tracks) } }
    fun saveCollection(browseId: String) = withCollection(browseId) { toggleSaved(browseId, it) }

    /** [whole] : une longue playlist est chargée jusqu'au bout, dans la limite de [WHOLE_MAX_MS]. */
    private fun withCollection(browseId: String, whole: Boolean = false, act: (CollectionPage) -> Unit) = viewModelScope.launch {
        var page = collection(browseId)
        if (whole && (page as? Load.Ready)?.value?.continuation != null) {
            toast(tr(R.string.loading_playlist))
            withTimeoutOrNull(WHOLE_MAX_MS) { collectionPages(browseId).collect { page = it } }
        }
        when (val p = page) {
            is Load.Ready -> if (p.value.tracks.isEmpty()) toast(tr(R.string.no_playable_tracks_here)) else act(p.value)
            else -> toast(tr(R.string.couldnt_load))
        }
    }

    private var homeLoadedAt = 0L

    fun loadHome() {
        composeHome()
    }

    /** Une nouvelle composition de l'accueil ; renvoie ce qu'il faut attendre pour qu'elle soit à l'écran. */
    private fun composeHome(): List<Job> {
        homeLoadedAt = System.currentTimeMillis()
        _homeSeed.value = kotlin.random.Random.nextInt()
        loadArtistFeed()
        val recommended = loadRecommendations(renew = true)
        // L'accueil de YouTube Music ne sert que sans recommandations : inutile de le demander sinon.
        viewModelScope.launch {
            withTimeoutOrNull(1_500) { recommended.join() }
            if (_recommendations.value.isEmpty) loadCatalogHome()
        }
        return listOf(loadReplay(), recommended)
    }

    /** Retour dans l'app : Android la garde ouverte des jours, l'accueil doit quand même changer. */
    private fun refreshStaleHome() {
        if (System.currentTimeMillis() - homeLoadedAt > HOME_CHECK_MS) loadHome()
    }

    private fun loadCatalogHome() = viewModelScope.launch {
        // Le dernier accueil reçu s'affiche tout de suite ; le nouveau le remplace dès qu'il arrive.
        if (_home.value !is Load.Ready) _home.value = graph.homeCache.read()?.let { Load.Ready(it) } ?: Load.Loading
        runCatching { catalog.home() }.fold(
            { sections -> _home.value = Load.Ready(sections); graph.homeCache.write(sections) },
            // Sans réseau, on garde l'accueil déjà affiché plutôt qu'un message d'erreur, et on réessaiera au prochain retour.
            { homeLoadedAt = 0; if (_home.value !is Load.Ready) _home.value = Load.Failed(OFFLINE) },
        )
    }

    private val collections = ConcurrentHashMap<String, CollectionPage>()
    private val artists = ConcurrentHashMap<String, ArtistPage>()
    private val browses = ConcurrentHashMap<String, List<Section>>()

    suspend fun collection(browseId: String): Load<CollectionPage> = cached(collections, browseId) { catalog.collection(browseId) }

    /** La page, puis la même complétée au fil des morceaux d'une longue playlist. */
    fun collectionPages(browseId: String): Flow<Load<CollectionPage>> = flow {
        val first = collection(browseId)
        emit(first)
        var page = (first as? Load.Ready)?.value ?: return@flow
        repeat(MAX_PAGES) {
            val token = page.continuation ?: return@flow
            // Sans réseau, on garde ce qui est déjà là ; la suite reviendra à la prochaine ouverture.
            val next = try { catalog.more(token) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@flow }
            page = page.plus(next)
            collections[browseId] = page
            emit(Load.Ready(page))
        }
    }
    suspend fun artist(browseId: String): Load<ArtistPage> = cached(artists, browseId) { catalog.artist(browseId) }
    suspend fun browse(browseId: String, params: String?): Load<List<Section>> =
        cached(browses, "$browseId|$params") { catalog.browse(browseId, params) }

    private suspend fun <T : Any> cached(map: ConcurrentHashMap<String, T>, key: String, fetch: suspend () -> T): Load<T> {
        map[key]?.let { return Load.Ready(it) }
        return catching(fetch).fold({ map[key] = it; Load.Ready(it) }, { Load.Failed(OFFLINE) })
    }

    /** Comme [runCatching], sans prendre pour une panne une demande annulée (recherche remplacée, page quittée). */
    private suspend fun <T> catching(block: suspend () -> T): Result<T> =
        try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

    // --- Recherche ---

    // --- Bibliothèque : recherche dans ses titres et « Mix » ---

    private val _libraryQuery = MutableStateFlow("")
    val libraryQuery: StateFlow<String> = _libraryQuery.asStateFlow()

    /** Titres de la bibliothèque qui correspondent à [libraryQuery] ; null tant que rien n'est cherché. */
    val libraryHits: StateFlow<List<LibraryHit>?> = _libraryQuery
        .transformLatest { q ->
            if (q.isBlank()) { emit(null); return@transformLatest }
            delay(120)
            // Les albums enregistrés déjà ouverts (ou passés dans un mix) sont cherchés aussi, sans réseau.
            val entries = runCatching { library.entries() }.getOrDefault(emptyList()) + localEntries() + savedEntries(fetch = false)
            emit(withContext(Dispatchers.Default) { LibrarySearch.search(q, entries) })
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setLibraryQuery(q: String) { _libraryQuery.value = q }

    private val _mixing = MutableStateFlow(false)
    /** Vrai pendant que le mix se prépare (lecture de toute la bibliothèque). */
    val mixing: StateFlow<Boolean> = _mixing.asStateFlow()

    /**
     * Lance un mix de toute la bibliothèque, mélangé, en remplaçant la file. Hors ligne, seulement avec les
     * titres téléchargés.
     */
    fun playMix(discoveries: Boolean = false) {
        if (_mixing.value) return
        _mixing.value = true
        viewModelScope.launch {
            try {
                val offline = !online.value
                val entries = runCatching { library.entries() }.getOrDefault(emptyList()) + localEntries() + savedEntries(fetch = !offline)
                val ready = if (offline) downloadStatus.value.filterValues { it.done }.keys + localTracks.value.map { it.id } else null
                val mix = withContext(Dispatchers.Default) { LibraryMix.build(entries, onlyIds = ready) }
                when {
                    mix.isEmpty() && offline -> toast(tr(R.string.offline_download_tracks_to_start_a_mix))
                    mix.isEmpty() -> toast(tr(R.string.add_favorites_or_a_playlist_to_start))
                    else -> {
                        val new = if (discoveries && !offline) _recommendations.value.discover.map { it.track }.filterNot(::isHiddenTrack) else emptyList()
                        val tracks = Recommend.withDiscoveries(mix, new)
                        playAll(tracks, from = PlayContext.mark("mix", tr(R.string.your_mix)))
                        toast(trn(R.plurals.n_mix_of_tracks, tracks.size))
                    }
                }
            } finally {
                _mixing.value = false
            }
        }
    }

    private fun localEntries() = localTracks.value.map { LibraryEntry(it, LibrarySource.LocalFile) }

    /**
     * Titres des albums et playlists YouTube Music enregistrés : demandés au catalogue (quatre à la fois),
     * gardés pour la session. Hors ligne, seuls ceux déjà connus.
     */
    private suspend fun savedEntries(fetch: Boolean): List<LibraryEntry> {
        val saved = runCatching { library.saved.first() }.getOrDefault(emptyList())
        if (saved.isEmpty()) return emptyList()
        val gate = Semaphore(4)
        return coroutineScope {
            saved.map { row ->
                async {
                    val page = collections[row.browseId] ?: if (!fetch) null else gate.withPermit {
                        withTimeoutOrNull(8_000) { runCatching { catalog.collection(row.browseId) }.getOrNull() }
                    }?.also { collections[row.browseId] = it }
                    page?.tracks.orEmpty().map { LibraryEntry(it, LibrarySource.Saved(row.title)) }
                }
            }.awaitAll().flatten()
        }
    }

    private val _search = MutableStateFlow(SearchUi())
    val search: StateFlow<SearchUi> = _search.asStateFlow()
    private var suggestJob: Job? = null
    private var searchJob: Job? = null

    fun setQuery(q: String) {
        _search.value = _search.value.copy(query = q, submitted = false)
        suggestJob?.cancel()
        if (q.isBlank()) { _search.value = SearchUi(filter = _search.value.filter); searchJob?.cancel(); return }
        suggestJob = viewModelScope.launch {
            delay(180)
            val s = runCatching { catalog.suggestions(q) }.getOrDefault(emptyList())
            if (_search.value.query == q) _search.value = _search.value.copy(suggestions = s)
        }
    }

    fun submitSearch(query: String = _search.value.query) {
        val q = query.trim()
        if (q.isEmpty()) return
        suggestJob?.cancel()
        _search.value = _search.value.copy(query = q, submitted = true, results = Load.Loading)
        runSearch()
        viewModelScope.launch { graph.prefs.addRecentSearch(q) }
    }

    val recentSearches: StateFlow<List<String>> = graph.prefs.recentSearches.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun removeRecentSearch(q: String) = viewModelScope.launch { graph.prefs.removeRecentSearch(q) }
    fun clearRecentSearches() = viewModelScope.launch { graph.prefs.clearRecentSearches() }

    fun setFilter(f: SearchFilter) {
        if (_search.value.filter == f && _search.value.sourceId == null) return
        _search.value = _search.value.copy(filter = f, sourceId = null)
        if (_search.value.submitted) { _search.value = _search.value.copy(results = Load.Loading); runSearch() }
    }

    /** Cherche dans la source importée [id] (titres seulement). */
    fun searchInSource(id: String) {
        if (_search.value.sourceId == id) return
        _search.value = _search.value.copy(sourceId = id)
        if (_search.value.submitted) { _search.value = _search.value.copy(results = Load.Loading); runSearch() }
    }

    private fun runSearch() {
        searchJob?.cancel()
        val (q, f) = _search.value.let { it.query to it.filter }
        val source = _search.value.sourceId?.let(graph.sources::get)?.takeIf { it.enabled }
        if (source == null && _search.value.sourceId != null) _search.value = _search.value.copy(sourceId = null)
        searchJob = viewModelScope.launch {
            val r: Load<List<YtItem>> = if (source != null) {
                catching { graph.resolver.searchIn(source.id, q).map { SongItem(it) } }
                    .fold({ Load.Ready(it) }, { Load.Failed(tr(R.string.the_source_isnt_responding_try_again, source.name)) })
            } else catching { catalog.search(q, f) }.fold({ Load.Ready(it) }, { Load.Failed(OFFLINE) })
            val now = _search.value
            if (now.query == q && now.filter == f && now.sourceId == source?.id) _search.value = now.copy(results = r)
        }
    }

    fun setFallbackToYouTube(on: Boolean) = viewModelScope.launch { graph.prefs.setFallbackToYouTube(on) }

    // --- Écouter ensemble ---

    private val _busy = MutableStateFlow<Busy>(Busy.Idle)
    val busy: StateFlow<Busy> = _busy.asStateFlow()

    fun share(kind: TransportKind) {
        if (_busy.value is Busy.Opening) return
        _busy.value = Busy.Opening
        viewModelScope.launch {
            _busy.value = runCatching { sessions.share(kind) }
                .fold({ Busy.Idle }, { Busy.Failed(it.message ?: tr(R.string.couldnt_open_the_session)) })
        }
    }

    fun join(info: JoinInfo) {
        if (_busy.value is Busy.Joining) return
        if (joinInfo.value?.sessionId == info.sessionId) return
        _busy.value = Busy.Joining(info.hostName)
        viewModelScope.launch {
            _busy.value = runCatching { sessions.join(info) }
                .fold({ toast(tr(R.string.youre_listening_with, info.hostName)); Busy.Idle }, { Busy.Failed(it.message ?: tr(R.string.couldnt_join_the_session)) })
        }
    }

    fun keepQueue() = viewModelScope.launch {
        toast(if (sessions.keepQueue()) tr(R.string.queue_moved_to_this_device) else tr(R.string.transfer_unavailable))
    }

    fun leave() = viewModelScope.launch { sessions.leave() }
    fun dismissBusy() { _busy.value = Busy.Idle }
    fun setListenHere(on: Boolean) = sessions.setListenHere(on)

    /** Lien reçu par un QR code, un lien `unison://` ou le partage d'une autre app. */
    fun handleIncoming(text: String): Boolean {
        when (val parsed = JoinInfo.inspect(text)) {
            is JoinInfo.Companion.Parsed.Ok -> return false // l'activité demande d'abord les autorisations
            JoinInfo.Companion.Parsed.Outdated -> { _busy.value = Busy.Failed(tr(R.string.this_session_comes_from_an_old_version)); return true }
            JoinInfo.Companion.Parsed.Invalid -> Unit
        }
        val id = fr.lulu.unison.youtube.YtLinks.videoId(text) ?: run {
            if (importState.value is ImportUi.Running || importState.value is ImportUi.Fetching) {
                if (fr.lulu.unison.importer.ImportLink.parse(text) == null) return false
                toast(tr(R.string.an_import_is_already_in_progress))
            } else if (!importer.openLink(text)) return false
            _showImport.value = true
            return true
        }
        viewModelScope.launch {
            val track = runCatching { catalog.track(id) }.getOrNull()
            if (track == null) toast(tr(R.string.link_not_recognized))
            else if (snapshot.value.anchor.item == null) send(Cmd.PlayTracks(listOf(track), 0))
            else addToQueue(track)
        }
        return true
    }

    // --- Réglages ---

    fun saveProfile(name: String, color: Int) = viewModelScope.launch { graph.prefs.saveProfile(name, color) }
    fun setQuality(q: Quality) = viewModelScope.launch { graph.prefs.setQuality(q) }

    // --- Compte YouTube (par microG), pour les titres réservés aux adultes et l'import de ses playlists ---

    val youtubeLogin: StateFlow<YouTubeLogin?> = graph.youtubeAccount.login

    private val _youtubeSignIn = MutableStateFlow<YouTubeSignIn>(YouTubeSignIn.Idle)
    val youtubeSignIn: StateFlow<YouTubeSignIn> = _youtubeSignIn.asStateFlow()

    /** microG RE, sans qui YouTube ne peut pas être connecté : présent, ou à installer. */
    val microG = graph.microG

    /** Compte choisi : microG donne l'adresse de connexion, que l'écran ouvre ensuite sans l'afficher. */
    fun startYouTubeSignIn(activity: Activity, account: Account) = viewModelScope.launch {
        _youtubeSignIn.value = YouTubeSignIn.Working
        _youtubeSignIn.value = try {
            YouTubeSignIn.OpenSession(account.name, MicroG.signInUrl(activity, account))
        } catch (e: CancellationException) {
            throw e
        } catch (e: OperationCanceledException) {
            YouTubeSignIn.Idle
        } catch (e: Exception) {
            Log.w("UnisonYouTube", "connexion par microG : ${e.javaClass.simpleName}")
            toast(tr(R.string.couldnt_connect, e.message ?: tr(R.string.microg_didnt_respond)))
            YouTubeSignIn.Idle
        }
    }

    fun finishYouTubeSignIn(account: String, cookie: String?) = viewModelScope.launch {
        _youtubeSignIn.value = YouTubeSignIn.Idle
        if (!MicroG.isSignedIn(cookie)) {
            toast(tr(R.string.youtube_didnt_open_the_session_try))
            return@launch
        }
        graph.youtubeAccount.save(YouTubeLogin(account, cookie!!, System.currentTimeMillis()))
        _offerYouTubeImport.value = true
    }

    fun signOutYouTube() = viewModelScope.launch {
        graph.youtubeAccount.clear()
        withContext(Dispatchers.Main) { runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) } }
        toast(tr(R.string.youtube_account_disconnected))
    }
    fun setCacheMb(mb: Int) = viewModelScope.launch { graph.prefs.setCacheMb(mb) }
    fun setNormalize(on: Boolean) = viewModelScope.launch { graph.prefs.setNormalize(on) }
    fun setAnimatedBackground(on: Boolean) = viewModelScope.launch { graph.prefs.setAnimatedBackground(on) }
    fun setFullCover(on: Boolean) = viewModelScope.launch { graph.prefs.setFullCover(on) }
    fun setBassBoost(on: Boolean) = viewModelScope.launch { graph.prefs.setBassBoost(on) }
    fun setBassLevel(level: Int) = viewModelScope.launch { graph.prefs.setBassLevel(level) }
    fun setReduceMotion(on: Boolean) = viewModelScope.launch { graph.prefs.setReduceMotion(on) }

    // --- Sources audio ---

    /** Sources importées (aucune par défaut). */
    val sources: StateFlow<List<SourceConfig>> = graph.sources.sources

    fun setSourceEnabled(id: String, on: Boolean) {
        graph.sourceHub.setEnabled(id, on)
        if (on) checkSource(id)
    }

    /** Range les sources dans l'ordre de [ids] : la première est interrogée d'abord. */
    fun reorderSources(ids: List<String>) = graph.sources.reorder(ids)

    fun removeSource(id: String) {
        val name = graph.sources.get(id)?.name ?: return
        graph.sourceHub.remove(id)
        _sourceHealth.value -= id
        toast(tr(R.string.source_removed, name))
    }

    fun setSourceQuality(id: String, value: String) = graph.sourceHub.setQuality(id, value)

    private val _sourceHealth = MutableStateFlow<Map<String, SourceHealth>>(emptyMap())
    /** Dernier test de santé de chaque source importée. */
    val sourceHealth: StateFlow<Map<String, SourceHealth>> = _sourceHealth.asStateFlow()

    /** Teste les sources activées (à l'ouverture des réglages). */
    fun refreshSourceHealth() = sources.value.filter { it.enabled }.forEach { checkSource(it.id) }

    private fun checkSource(id: String) {
        viewModelScope.launch {
            val health = graph.sourceHub.health(id)
            _sourceHealth.update { it + (id to health) }
        }
    }

    private val _addSource = MutableStateFlow<AddSourceUi>(AddSourceUi.Idle)
    /** Ajout d'une source : saisie de l'adresse, vérification, puis confirmation. */
    val addSource: StateFlow<AddSourceUi> = _addSource.asStateFlow()
    private var inspectJob: Job? = null

    fun startAddSource() { _addSource.value = AddSourceUi.Entering() }

    /** Lit le manifest à [url] et fait le test de santé ; rien n'est enregistré avant confirmation. */
    fun inspectSource(url: String) {
        inspectJob?.cancel()
        _addSource.value = AddSourceUi.Checking(url)
        inspectJob = viewModelScope.launch {
            _addSource.value = when (val r = graph.sourceHub.inspect(url)) {
                is ManifestSource.Companion.InspectResult.Ready -> AddSourceUi.Confirm(url, r.inspection)
                is ManifestSource.Companion.InspectResult.Refused -> AddSourceUi.Entering(url, r.reason)
            }
        }
    }

    /** Enregistre la source vérifiée, activée et en dernier dans l'ordre. */
    fun confirmSource() {
        val c = (_addSource.value as? AddSourceUi.Confirm)?.inspection ?: return
        if (c.health != SourceHealth.Ok) return
        graph.sourceHub.add(c.config)
        _sourceHealth.value += c.config.id to c.health
        _addSource.value = AddSourceUi.Idle
        toast(tr(R.string.source_added, c.config.name))
    }

    fun dismissAddSource() { inspectJob?.cancel(); _addSource.value = AddSourceUi.Idle }

    // En dernier : tous les champs ci-dessus doivent exister avant le premier chargement.
    init {
        if (!BuildConfig.DEBUG) {
            updates.clean()
            viewModelScope.launch { if (!BuildConfig.FOSS || graph.prefs.autoUpdate.first()) updates.check() }
        }
        viewModelScope.launch(Dispatchers.IO) { ApkSharer.clean(getApplication()) }
        loadHome()
        // Titres enregistrés avec « 1,8 M lectures » pour artiste : réparés une fois en ligne.
        viewModelScope.launch {
            online.first { it }
            delay(3_000)
            runCatching {
                library.repairArtists(YtParser::isCount) { id ->
                    withTimeoutOrNull(6_000) { runCatching { catalog.track(id) }.getOrNull() }
                }
            }
        }
        // Historique effacé, favori retiré, bibliothèque synchronisée : les rangées de réécoute suivent.
        viewModelScope.launch {
            combine(library.historyRows.map { it.size }, library.favoriteIds, hiddenRecommendations, hiddenArtists) { a, b, c, d -> listOf(a, b, c, d) }
                .distinctUntilChanged().drop(1).collectLatest { delay(1_000); loadReplay().join() }
        }
        // Le fil des artistes suivis se recharge quand la liste change (abonnement, import).
        viewModelScope.launch {
            subscriptions.ids.drop(1).collectLatest {
                delay(800)
                // Les recommandations partent des titres populaires des artistes suivis : attendre ceux des nouveaux.
                loadArtistFeed().join()
                // Un calcul déjà lancé ignore les artistes qu'on vient d'ajouter : on le laisse finir, puis on revérifie.
                recommendJob?.join()
                loadRecommendations()
            }
        }
    }

    private companion object {
        val OFFLINE get() = tr(R.string.check_your_connection_then_try_again)
        /** Les recommandations sont refaites au plus deux fois par jour : les radios bougent peu d'une heure à l'autre. */
        const val RECOMMEND_TTL_MS = 12 * 3_600_000L
        /** Sur combien de temps on regarde si l'on est revenu vers un artiste. */
        const val REGULAR_WINDOW_MS = 90 * 24 * 3_600_000L
        /** Délai avant de vérifier de nouveau l'accueil au retour dans l'app. */
        const val HOME_CHECK_MS = 3_600_000L
        /** Le temps laissé à la nouvelle sélection pour s'afficher directement, sans passer par l'ancienne. */
        const val FIRST_PAINT_MS = 400L
        /** Au-delà, l'indicateur de rafraîchissement s'efface et la suite arrive quand elle arrive. */
        const val REFRESH_MAX_MS = 6_000L
        /** Attente maximale d'une longue playlist lancée depuis sa carte ; au-delà, on prend ce qui est chargé. */
        const val WHOLE_MAX_MS = 20_000L
    }
}

/** Connexion du compte YouTube en cours. */
sealed interface YouTubeSignIn {
    data object Idle : YouTubeSignIn
    /** microG prépare la connexion (et demande peut-être l'accord de l'utilisateur). */
    data object Working : YouTubeSignIn
    /** L'adresse à usage unique est prête : on l'ouvre pour récupérer la session YouTube. */
    data class OpenSession(val account: String, val url: String) : YouTubeSignIn
}
