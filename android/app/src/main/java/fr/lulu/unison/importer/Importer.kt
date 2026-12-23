package fr.lulu.unison.importer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.Library
import fr.lulu.unison.model.Track
import fr.lulu.unison.youtube.MusicCatalog
import fr.lulu.unison.youtube.YouTubeCatalog
import fr.lulu.unison.youtube.YouTubeSignedOutException
import fr.lulu.unison.youtube.fullCollection
import fr.lulu.unison.youtube.SearchFilter
import fr.lulu.unison.youtube.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/** Résultat de la recherche d'un titre importé. */
sealed interface MatchResult {
    data class Found(val track: Track) : MatchResult
    data object NotFound : MatchResult
    /** Recherche impossible (réseau) : à retenter, jamais mémorisé comme « introuvable ». */
    data object Failed : MatchResult
}

/**
 * Retrouve sur YouTube Music les titres d'un import, quelques recherches à la fois, une seule fois par
 * couple titre/artiste. Indépendant d'Android, pour pouvoir le tester.
 */
class ImportMatcher(
    private val catalog: MusicCatalog,
    private val parallelism: Int = 3,
    private val retryDelayMs: Long = 2_000,
) {
    suspend fun find(entry: ImportEntry.Song): MatchResult {
        // Après beaucoup de recherches, YouTube peut refuser quelques requêtes : on patiente un peu avant d'abandonner.
        for (attempt in 0..RETRIES) {
            try {
                val first = songs(entry.query)
                ImportMatch.best(entry, first)?.let { return MatchResult.Found(it) }
                // Deuxième essai avec le titre seul : l'artiste du fichier est parfois écrit autrement.
                if (entry.query != entry.title) ImportMatch.best(entry, songs(entry.title))?.let { return MatchResult.Found(it) }
                return MatchResult.NotFound
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "recherche impossible (${e::class.simpleName}), essai ${attempt + 1}")
                if (attempt < RETRIES) delay(retryDelayMs * (attempt + 1))
            }
        }
        return MatchResult.Failed
    }

    private suspend fun songs(query: String): List<Track> =
        catalog.search(query, SearchFilter.SONGS).filterIsInstance<SongItem>().map { it.track }.take(10)

    /**
     * Cherche chaque titre de [entries] absent de [known] ; [onResult] est appelé à chaque réponse
     * (clé, résultat). Renvoie tous les résultats, connus compris.
     */
    suspend fun matchAll(
        entries: List<ImportEntry.Song>,
        known: Map<String, Track?>,
        onResult: suspend (String, MatchResult) -> Unit,
    ): Map<String, MatchResult> = coroutineScope {
        val out = HashMap<String, MatchResult>()
        known.forEach { (k, t) -> out[k] = if (t != null) MatchResult.Found(t) else MatchResult.NotFound }
        val todo = entries.distinctBy { it.key }.filter { it.key !in known }
        val gate = Semaphore(parallelism)
        val lock = Mutex()
        todo.map { e ->
            async {
                val r = gate.withPermit { find(e) }
                lock.withLock { out[e.key] = r; onResult(e.key, r) }
            }
        }.awaitAll()
        out
    }

    private companion object {
        const val TAG = "UnisonImport"
        const val RETRIES = 2
    }
}

/** Bilan d'un import. */
data class ImportReport(
    val favorites: Int,
    val playlists: Map<String, Int>,
    val notFound: List<ImportEntry.Song>,
    /** Lignes sans titre, types non pris en charge, doublons. */
    val ignored: Int,
    /** Titres dont la recherche a échoué faute de réseau : un nouvel essai les reprendra. */
    val failed: Int,
    /** Artistes suivis grâce à l'import. */
    val artists: Int = 0,
    val artistsNotFound: List<String> = emptyList(),
    /** Playlists dont la lecture a échoué : à importer de nouveau. */
    val failedLists: List<String> = emptyList(),
)

/** D'où viennent les playlists proposées. */
enum class RemoteSource(val label: String) { YOUTUBE_ACCOUNT("YouTube Music"), YOUTUBE_LINK("YouTube Music"), DEEZER("Deezer") }

sealed interface ImportUi {
    data object Idle : ImportUi
    data object Reading : ImportUi
    /** Playlists trouvées par un lien ou dans un compte : l'utilisateur choisit lesquelles importer. */
    data class Choose(val source: RemoteSource, val name: String, val lists: List<RemoteList>) : ImportUi
    /** Lecture des playlists choisies. */
    data class Fetching(val done: Int, val total: Int) : ImportUi
    data class Ready(val name: String, val plan: ImportPlan) : ImportUi
    data class Running(
        val name: String,
        val done: Int,
        val total: Int,
        val found: Int,
        /** Titres traités : on cherche maintenant les artistes à suivre. */
        val artists: Boolean = false,
    ) : ImportUi
    data class Finished(val name: String, val report: ImportReport) : ImportUi
    /** Un import a été interrompu (app fermée) : on peut le reprendre là où il en était. */
    data class Interrupted(val name: String) : ImportUi
    data class Failed(val message: String, val fromFile: Boolean = true) : ImportUi
}

/**
 * Import d'une bibliothèque d'un autre service : fichier CSV (favoris, playlists et artistes), playlists du
 * compte YouTube, ou lien d'une playlist YouTube ou Deezer.
 * Les correspondances trouvées sont gardées sur le téléphone au fil de l'eau : un import interrompu
 * reprend sans refaire les recherches déjà faites. Écrire deux fois le même import ne crée pas de doublon.
 */
class Importer(
    private val context: Context,
    private val library: Library,
    private val catalog: MusicCatalog,
    private val scope: CoroutineScope,
    /** Les playlists du compte YouTube connecté. */
    private val account: YouTubeCatalog,
    private val deezer: DeezerLists,
    /** Abonnement aux artistes de l'import (branché par les abonnements). */
    private val followArtists: suspend (List<ImportEntry.Artist>) -> Pair<Int, List<String>> = { 0 to it.map { a -> a.name } },
) {
    private val matcher = ImportMatcher(catalog)
    private val dir = File(context.filesDir, "import")
    private val pendingCsv = File(dir, "pending.csv")
    private val pendingName = File(dir, "pending.name")
    private val matchesFile = File(dir, "matches.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val matchesSerializer = MapSerializer(String.serializer(), Track.serializer().nullable)

    private val _state = MutableStateFlow<ImportUi>(ImportUi.Idle)
    val state: StateFlow<ImportUi> = _state.asStateFlow()
    private var job: Job? = null

    private val _artistCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Les noms d'artiste des titres importés depuis l'ouverture de l'app, et leur nombre de titres (voir [ImportArtists]). */
    val artistCounts: StateFlow<Map<String, Int>> = _artistCounts.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            if (pendingCsv.exists() && _state.value == ImportUi.Idle) _state.value = ImportUi.Interrupted(pendingName.readTextOrNull() ?: tr(R.string.import_name))
        }
    }

    /** Lit le fichier choisi et montre ce qu'il contient, sans rien importer encore. */
    fun open(uri: Uri) {
        if (job?.isActive == true) return
        _state.value = ImportUi.Reading
        job = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = displayName(uri)
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readNBytes(MAX_BYTES + 1) } ?: error("illisible")
                    if (bytes.size > MAX_BYTES) error("trop gros")
                    val text = bytes.toString(Charsets.UTF_8)
                    Triple(name, text, LibraryCsv.plan(text, fallbackPlaylist = name))
                }
            }
            result.fold(
                onSuccess = { (name, text, plan) ->
                    if (plan.isEmpty) _state.value = ImportUi.Failed(tr(R.string.this_file_doesnt_look_like_a_library))
                    else {
                        withContext(Dispatchers.IO) { dir.mkdirs(); pendingCsv.writeText(text); pendingName.writeText(name); matchesFile.delete() }
                        _state.value = ImportUi.Ready(name, plan)
                    }
                },
                onFailure = { _state.value = ImportUi.Failed(tr(R.string.cant_read_this_file)) },
            )
        }
    }

    /** Propose les playlists du compte YouTube connecté. */
    fun openYouTubeAccount() = choose {
        val lists = account.libraryPlaylists()
            .filter { it.browseId != LIKED && it.browseId != SAVED_EPISODES }
            .map { RemoteList(it.browseId, it.title, it.subtitle, it.thumbnail) }
        ImportUi.Choose(RemoteSource.YOUTUBE_ACCOUNT, "YouTube Music", listOf(RemoteList(LIKED, tr(R.string.liked_songs), tr(R.string.to_your_favorites), "", liked = true)) + lists).let { c -> c.copy(lists = c.lists.distinctBy { it.id }) }
    }

    /** Lit la playlist ou le profil que désigne [text] ; faux si ce n'est pas un lien reconnu. */
    fun openLink(text: String): Boolean {
        val link = ImportLink.parse(text) ?: return false
        choose { describe(link) }
        return true
    }

    private fun choose(load: suspend () -> ImportUi) {
        if (job?.isActive == true) return
        _state.value = ImportUi.Reading
        job = scope.launch {
            _state.value = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e)
            }
        }
    }

    private suspend fun describe(link: ImportLink): ImportUi = when (link) {
        is ImportLink.DeezerShort -> describe(deezer.resolve(link) ?: throw ImportException(tr(R.string.this_link_opens_neither_a_deezer)))
        is ImportLink.DeezerPlaylist -> deezer.playlist(link.id).let { ImportUi.Choose(RemoteSource.DEEZER, it.title, listOf(it)) }
        is ImportLink.DeezerProfile -> {
            val (name, lists) = deezer.profile(link.id)
            if (lists.isEmpty()) throw ImportException(tr(R.string.this_deezer_profile_has_no_public))
            ImportUi.Choose(RemoteSource.DEEZER, name, lists.distinctBy { it.id })
        }
        is ImportLink.YouTubePlaylist -> {
            val page = catalog.collection("VL${link.id}")
            if (page.tracks.isEmpty()) throw ImportException(tr(R.string.this_youtube_playlist_cant_be_found_or))
            val list = RemoteList("VL${link.id}", page.title.ifBlank { tr(R.string.youtube_playlist) }, trackCount(page.info), page.thumbnail)
            ImportUi.Choose(RemoteSource.YOUTUBE_LINK, list.title, listOf(list))
        }
    }

    /** « 1 Md de vues • 182 titres • 13 heures » : seul le nombre de titres aide à choisir. */
    private fun trackCount(info: String): String =
        info.split("•").map { it.trim() }.firstOrNull { part -> listOf("titre", "track", "song").any { it in part.lowercase() } }.orEmpty()

    private fun failure(e: Exception): ImportUi {
        Log.w(TAG, "lecture impossible : ${e::class.simpleName}")
        val message = when (e) {
            is ImportException, is YouTubeSignedOutException -> e.message
            else -> null
        }
        return ImportUi.Failed(message ?: tr(R.string.cant_read_it_check_your_connection), fromFile = false)
    }

    /** Importe les playlists choisies. [toFavorites] : dans les favoris plutôt que dans des playlists. */
    fun importLists(source: RemoteSource, name: String, lists: List<RemoteList>, toFavorites: Boolean = false) {
        if (job?.isActive == true || lists.isEmpty()) return
        _state.value = ImportUi.Fetching(0, lists.size)
        job = scope.launch {
            // Les noms sont réglés avant toute écriture : deux playlists homonymes ne se mélangent pas.
            val names = uniqueNames(lists.map { it.title })
            val targets = lists.mapIndexed { i, l -> if (toFavorites || l.liked) ImportTarget.Favorites else ImportTarget.Playlist(names[i]) }
            if (source == RemoteSource.DEEZER) importDeezer(name, lists, targets) else importYouTube(source, name, lists, targets)
        }
    }

    /** Les titres viennent de YouTube Music avec leur identifiant : rien à rechercher. */
    private suspend fun importYouTube(source: RemoteSource, name: String, lists: List<RemoteList>, targets: List<ImportTarget>) {
        val from = if (source == RemoteSource.YOUTUBE_ACCOUNT) account else catalog
        var favorites = 0
        val playlists = LinkedHashMap<String, Int>()
        val failed = readAll(lists) { i, list ->
            val tracks = from.fullCollection(list.id).tracks.distinctBy { it.id }
            withContext(Dispatchers.IO) {
                when (val t = targets[i]) {
                    ImportTarget.Favorites -> { library.importFavorites(tracks); favorites += tracks.size }
                    is ImportTarget.Playlist -> { if (tracks.isNotEmpty()) library.importPlaylist(t.name, tracks); playlists[t.name] = tracks.size }
                }
            }
            _artistCounts.update { ImportArtists.add(it, tracks.map { t -> t.artist }) }
        } ?: return
        _state.value = ImportUi.Finished(name, ImportReport(favorites, playlists, emptyList(), 0, 0, failedLists = failed))
    }

    /** Deezer ne donne que des noms : ils suivent ensuite le même chemin qu'un fichier, reprise comprise. */
    private suspend fun importDeezer(name: String, lists: List<RemoteList>, targets: List<ImportTarget>) {
        val songs = mutableListOf<ImportEntry.Song>()
        val failed = readAll(lists) { i, list -> songs += deezer.songs(list, targets[i], songs.size + 1) } ?: return
        withContext(Dispatchers.IO) { dir.mkdirs(); pendingCsv.writeText(LibraryCsv.write(songs)); pendingName.writeText(name); matchesFile.delete() }
        run(name, ImportPlan(songs, emptyList(), 0), HashMap(), failed)
    }

    /** Lit chaque playlist, avec un nouvel essai. Renvoie celles qui ont échoué, ou null si aucune n'a pu être lue. */
    private suspend fun readAll(lists: List<RemoteList>, read: suspend (Int, RemoteList) -> Unit): List<String>? {
        val failed = mutableListOf<String>()
        var last: Exception? = null
        lists.forEachIndexed { i, list ->
            for (attempt in 0..1) {
                try {
                    read(i, list)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "playlist illisible (${e::class.simpleName}), essai ${attempt + 1}")
                    if (attempt == 0) delay(LIST_RETRY_MS) else { failed += list.title; last = e }
                }
            }
            _state.value = ImportUi.Fetching(i + 1, lists.size)
        }
        last?.takeIf { failed.size == lists.size }?.let { _state.value = failure(it); return null }
        return failed
    }

    /** Lance l'import préparé (ou reprend celui qui a été interrompu). */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val text = pendingCsv.readTextOrNull() ?: return@withContext null
                val name = pendingName.readTextOrNull() ?: tr(R.string.import_name)
                Triple(name, LibraryCsv.plan(text, fallbackPlaylist = name), readMatches())
            } ?: run { _state.value = ImportUi.Idle; return@launch }
            val (name, plan, known) = loaded
            run(name, plan, known)
        }
    }

    fun cancel() {
        job?.cancel()
        scope.launch(Dispatchers.IO) { pendingCsv.delete(); pendingName.delete(); matchesFile.delete() }
        _state.value = ImportUi.Idle
    }

    /** Ferme le bilan. */
    fun dismiss() {
        if (job?.isActive == true) return
        _state.value = ImportUi.Idle
    }

    private suspend fun run(name: String, plan: ImportPlan, known: MutableMap<String, Track?>, failedLists: List<String> = emptyList()) {
        // Connus dès la lecture, sans attendre la recherche de chaque titre.
        _artistCounts.update { ImportArtists.add(it, plan.songs.map { s -> s.artist }) }
        val total = plan.songs.distinctBy { it.key }.size
        var found = known.values.count { it != null }
        var done = known.size
        _state.value = ImportUi.Running(name, done, total, found)
        var unsaved = 0
        val results = matcher.matchAll(plan.songs, known) { key, r ->
            done++
            when (r) {
                is MatchResult.Found -> { found++; known[key] = r.track }
                MatchResult.NotFound -> known[key] = null
                MatchResult.Failed -> Unit
            }
            _state.value = ImportUi.Running(name, done, total, found)
            // Sauvegarde régulière : en cas d'interruption, la reprise saute ce qui est déjà trouvé.
            if (++unsaved >= 20) { unsaved = 0; withContext(Dispatchers.IO) { writeMatches(known) } }
        }
        withContext(Dispatchers.IO) { writeMatches(known) }

        // Écriture dans la bibliothèque, dans l'ordre du fichier.
        val report = withContext(Dispatchers.IO) {
            var ignored = plan.skipped
            val favorites = mutableListOf<Track>()
            val playlists = LinkedHashMap<String, MutableList<Track>>()
            val notFound = mutableListOf<ImportEntry.Song>()
            var failed = 0
            for (song in plan.songs) {
                when (val r = results[song.key]) {
                    is MatchResult.Found -> {
                        val list = when (val t = song.target) {
                            ImportTarget.Favorites -> favorites
                            is ImportTarget.Playlist -> playlists.getOrPut(t.name) { mutableListOf() }
                        }
                        if (list.any { it.id == r.track.id }) ignored++ else list += r.track
                    }
                    MatchResult.Failed, null -> { failed++; notFound += song }
                    MatchResult.NotFound -> notFound += song
                }
            }
            library.importFavorites(favorites)
            playlists.forEach { (playlist, tracks) -> library.importPlaylist(playlist, tracks) }
            val counts = playlists.mapValues { it.value.size }
            ImportReport(favorites.size, counts, notFound, ignored, failed)
        }
        if (plan.artists.isNotEmpty()) _state.value = ImportUi.Running(name, done, total, found, artists = true)
        val (followed, missingArtists) = runCatching { followArtists(plan.artists) }.getOrElse { 0 to plan.artists.map { it.name } }
        // Tout s'est bien passé : rien à reprendre (sauf si des recherches ont échoué faute de réseau).
        if (report.failed == 0) withContext(Dispatchers.IO) { pendingCsv.delete(); pendingName.delete(); matchesFile.delete() }
        _state.value = ImportUi.Finished(name, report.copy(artists = followed, artistsNotFound = missingArtists, failedLists = failedLists))
    }

    /** Recherche manuelle d'un titre non trouvé : le titre choisi rejoint sa destination. */
    fun resolveManually(entry: ImportEntry.Song, track: Track) {
        scope.launch {
            withContext(Dispatchers.IO) {
                when (val t = entry.target) {
                    ImportTarget.Favorites -> library.importFavorites(listOf(track))
                    is ImportTarget.Playlist -> library.importPlaylist(t.name, listOf(track))
                }
            }
            _state.update { s ->
                if (s !is ImportUi.Finished) s
                else s.copy(report = s.report.copy(notFound = s.report.notFound.filterNot { it.key == entry.key && it.target == entry.target }))
            }
        }
    }

    /**
     * Résultats de recherche proposés pour une correspondance manuelle : ceux de [query] quand on a tapé
     * sa propre recherche, sinon ceux du titre et de l'artiste du fichier. Null si la recherche a échoué.
     */
    suspend fun candidates(entry: ImportEntry.Song, query: String? = null): List<Track>? = runCatching {
        val typed = query?.trim()?.takeIf { it.isNotEmpty() }
        if (typed != null) matcherSearch(typed)
        else matcherSearch(entry.query).ifEmpty { matcherSearch(entry.title) }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()

    private suspend fun matcherSearch(q: String) =
        catalog.search(q, SearchFilter.SONGS).filterIsInstance<SongItem>().map { it.track }.take(12)

    private fun readMatches(): MutableMap<String, Track?> =
        runCatching { json.decodeFromString(matchesSerializer, matchesFile.readText()).toMutableMap() }.getOrElse { HashMap() }

    private fun writeMatches(m: Map<String, Track?>) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "matches.json.tmp")
            tmp.writeText(json.encodeToString(matchesSerializer, m))
            tmp.renameTo(matchesFile)
        }
    }

    private fun displayName(uri: Uri): String {
        val raw = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: tr(R.string.import_name)
        return raw.substringBeforeLast('.').ifBlank { tr(R.string.import_name) }.take(60)
    }

    private fun File.readTextOrNull() = runCatching { if (exists()) readText() else null }.getOrNull()

    private companion object {
        const val TAG = "UnisonImport"
        const val MAX_BYTES = 8 * 1024 * 1024
        const val LIST_RETRY_MS = 2_000L
        const val LIKED = "VLLM"
        const val SAVED_EPISODES = "VLSE"
    }
}
