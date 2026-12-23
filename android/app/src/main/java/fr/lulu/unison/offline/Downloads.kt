package fr.lulu.unison.offline

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import fr.lulu.unison.R
import fr.lulu.unison.data.Prefs
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.DownloadRow
import fr.lulu.unison.library.DownloadState
import fr.lulu.unison.library.Library
import fr.lulu.unison.library.LocalTrackId
import fr.lulu.unison.lyrics.LyricsRepository
import fr.lulu.unison.model.Track
import fr.lulu.unison.source.SourceTrackId
import fr.lulu.unison.source.StreamResolver
import fr.lulu.unison.source.TrackUri
import fr.lulu.unison.source.toRequest
import fr.lulu.unison.youtube.ChunkedDataSource
import fr.lulu.unison.youtube.YtParser
import fr.lulu.unison.source.SourceIds
import fr.lulu.unison.source.StreamInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** État d'un titre téléchargé, tel que l'affichent les listes. */
data class DownloadStatus(val state: Int, val progress: Float) {
    val done: Boolean get() = state == DownloadState.DONE

    companion object {
        /** État d'une ligne de la base, avec l'avancement [live] du téléchargement en cours s'il est connu. */
        fun of(row: DownloadRow, live: Float?): DownloadStatus {
            val p = when {
                row.state == DownloadState.DONE -> 1f
                live != null -> live
                row.totalBytes > 0 -> row.bytes.toFloat() / row.totalBytes
                else -> 0f
            }
            return DownloadStatus(row.state, p.coerceIn(0f, 1f))
        }
    }
}

/**
 * Pochettes des titres téléchargés, enregistrées sur le téléphone : les listes et le fond animé
 * les affichent même sans réseau.
 */
object OfflineArt {
    private val files = ConcurrentHashMap<String, File>()

    /** Fichier local de la pochette [url], s'il existe. */
    operator fun get(url: String?): File? = url?.let { files[it] }?.takeIf { it.exists() }

    internal fun put(url: String, file: File) { files[url] = file }
    internal fun remove(url: String) { files.remove(url) }
}

/**
 * Téléchargements pour l'écoute hors ligne, confiés au gestionnaire de Media3 (reprise, file d'attente,
 * Wi-Fi uniquement). L'audio va dans un cache permanent, distinct du cache de lecture qui s'efface tout seul :
 * un titre complet se relit sans jamais redemander YouTube. Paroles et pochette sont gardées à côté.
 */
class Downloads(
    private val context: Context,
    private val http: OkHttpClient,
    private val streams: StreamResolver,
    private val library: Library,
    private val lyrics: LyricsRepository,
    private val prefs: Prefs,
    databaseProvider: DatabaseProvider,
    private val scope: CoroutineScope,
) {
    private val root = File(context.filesDir, "offline")
    private val coversDir = File(root, "covers")

    /** Cache permanent : rien n'en sort sans qu'on le demande. */
    val cache = SimpleCache(File(root, "audio"), NoOpCacheEvictor(), databaseProvider)

    private val completed = ConcurrentHashMap.newKeySet<String>()
    private val loudness = ConcurrentHashMap<String, Double>()
    private val loaded = CompletableDeferred<Unit>()
    private val _ready = MutableStateFlow(false)
    /** Vrai une fois la liste des titres téléchargés lue depuis la base (au démarrage, hors du fil principal). */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val retried = HashSet<String>()
    /** Titres dont le fichier n'est plus le même que celui commencé : à reprendre depuis le début. */
    private val restart = ConcurrentHashMap.newKeySet<String>()

    val manager: DownloadManager = DownloadManager(
        context, databaseProvider, cache,
        // L'adresse du flux est demandée au moment de télécharger ; la clé de cache reste celle du titre.
        // Requêtes bornées : sans fin annoncée, YouTube bride le téléchargement au débit de lecture.
        ResolvingDataSource.Factory(ChunkedDataSource.Factory(OkHttpDataSource.Factory(http), chunked = ChunkedDataSource::isYouTube)) { spec ->
            if (spec.uri.scheme != TrackUri.SCHEME) return@Factory spec
            val ref = TrackUri.parse(spec.uri.toString()) ?: return@Factory spec
            val id = ref.id
            val quality = runBlocking { prefs.settings.first() }.quality
            val stream = runBlocking { streams.resolve(ref, quality.toRequest(), StreamResolver.Purpose.DOWNLOAD) }
            // Reprise avec une autre qualité ou une autre source : la suite ne se raccorderait pas au début enregistré.
            if (spec.position > 0 && !sameFile(runBlocking { library.download(id) }, stream)) {
                restart += id
                throw IOException(tr(R.string.the_file_has_changed_since_the_download))
            }
            if (stream.loudnessDb == null) loudness -= id else loudness[id] = stream.loudnessDb
            runBlocking { library.setDownloadFormat(id, stream) }
            spec.buildUpon().setUri(Uri.parse(stream.url)).setHttpRequestHeaders(stream.headers).build()
        },
        Executors.newFixedThreadPool(2),
    ).apply { maxParallelDownloads = 2; minRetryCount = 3 }

    private val progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** Le gestionnaire oublie sa pause à chaque lancement : on la garde à côté. */
    private val pausePrefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val _paused = MutableStateFlow(pausePrefs.getBoolean(KEY_PAUSED, false))

    /** L'utilisateur a mis tous les téléchargements en pause ; tient jusqu'à ce qu'il les reprenne. */
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    /** Le Wi-Fi est exigé et absent : les téléchargements attendent. */
    private val _waitingForWifi = MutableStateFlow(false)
    val waitingForWifi: StateFlow<Boolean> = _waitingForWifi.asStateFlow()

    val rows: Flow<List<DownloadRow>> = library.downloads

    /** État de chaque titre téléchargé ou en cours, par identifiant. */
    val status: StateFlow<Map<String, DownloadStatus>> = combine(library.downloads, progress) { rows, live ->
        rows.associate { r -> r.track.trackId to DownloadStatus.of(r, live[r.track.trackId]) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun start() {
        scope.launch(Dispatchers.IO) {
            coversDir.mkdirs()
            for (row in library.allDownloads()) {
                val id = row.track.trackId
                if (row.state == DownloadState.DONE) {
                    // Bibliothèque restaurée d'une sauvegarde, ou données effacées : la ligne dit « téléchargé »
                    // mais le fichier n'est pas là. On l'oublie plutôt que d'échouer à la lecture.
                    val stored = runCatching { manager.downloadIndex.getDownload(id) }.getOrNull()
                    if (stored?.state != Download.STATE_COMPLETED) {
                        Log.i(TAG, "téléchargement absent du cache, oublié")
                        runCatching { library.deleteDownload(id) }
                        continue
                    }
                    completed += id
                } else {
                    // App tuée avant d'avoir noté la fin : l'index du gestionnaire fait foi.
                    val stored = runCatching { manager.downloadIndex.getDownload(id) }.getOrNull()
                    if (stored?.state == Download.STATE_COMPLETED) {
                        completed += id
                        library.setDownloadState(id, DownloadState.DONE, stored.bytesDownloaded, stored.contentLength.takeIf { it > 0 } ?: stored.bytesDownloaded)
                        scope.launch(Dispatchers.IO) { keepExtras(id) }
                    }
                }
                row.loudnessDb?.let { loudness[row.track.trackId] = it }
                val art = coverFile(row.track.trackId)
                if (row.track.cover.isNotBlank() && art.exists()) OfflineArt.put(row.track.cover, art)
            }
            loaded.complete(Unit)
            _ready.value = true
        }
        manager.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = changed(download)
            override fun onDownloadRemoved(manager: DownloadManager, download: Download) = removed(download.request.id)
            override fun onRequirementsStateChanged(manager: DownloadManager, requirements: Requirements, notMetRequirements: Int) {
                _waitingForWifi.value = notMetRequirements != 0
            }
        })
        scope.launch {
            prefs.settings.map { it.downloadWifiOnly }.distinctUntilChanged().collect { wifi ->
                // Le gestionnaire est dans ce processus : inutile de démarrer le service pour ça.
                manager.requirements = Requirements(if (wifi) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
                _waitingForWifi.value = manager.notMetRequirements != 0
            }
        }
        // Avancement des téléchargements en cours (le gestionnaire ne le signale pas de lui-même). Sans téléchargement
        // en cours, on attend que le gestionnaire signale un changement au lieu de relire toutes les 600 ms.
        scope.launch {
            while (isActive) {
                delay(600)
                val live = manager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }
                    .associate { it.request.id to (it.percentDownloaded.takeIf { p -> p >= 0 } ?: 0f) / 100f }
                if (live != progress.value) progress.value = live
                if (live.isEmpty()) activity.receive()
            }
        }
    }

    /**
     * Reprend ce qu'un arrêt de l'app a interrompu : le gestionnaire démarre toujours en pause, et des titres notés
     * dans la bibliothèque peuvent lui être inconnus (sauvegarde restaurée, arrêt juste après la demande).
     * À appeler quand l'app est à l'écran : Android refuse de démarrer un service depuis l'arrière-plan.
     */
    suspend fun resumeInterrupted() {
        ready.first { it }
        val unfinished = withContext(Dispatchers.IO) {
            library.allDownloads().filter { it.state != DownloadState.DONE }
                .map { it to runCatching { manager.downloadIndex.getDownload(it.track.trackId) } }
        }
        for ((row, stored) in unfinished) {
            if (stored.isFailure || stored.getOrNull() != null) continue
            val stop = stopReasonOf(row.state) ?: continue
            send { DownloadService.sendAddDownload(context, OfflineDownloadService::class.java, request(row.track.toTrack()), stop, false) }
        }
        val waiting = unfinished.any { (_, d) -> d.getOrNull()?.state in setOf(Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_REMOVING, Download.STATE_RESTARTING) }
        if (waiting && !paused.value) send { DownloadService.sendResumeDownloads(context, OfflineDownloadService::class.java, false) }
    }

    /**
     * Le titre est entièrement sur le téléphone : la lecture n'a pas besoin du réseau. Ne bloque jamais :
     * tant que la liste n'est pas lue ([ready] à faux), répond non ; le lecteur revoit sa décision ensuite.
     */
    fun isComplete(id: String): Boolean = id in completed

    /** Comme [isComplete], en attendant la liste si besoin : pour les fils de chargement, jamais le fil principal. */
    fun awaitComplete(id: String): Boolean {
        if (!loaded.isCompleted) runBlocking { loaded.await() }
        return id in completed
    }

    fun loudnessOf(id: String): Double? = loudness[id]

    /** Télécharge ces titres (ceux déjà présents sont ignorés, ceux en échec sont relancés). */
    fun download(requested: List<Track>) {
        // Un fichier du téléphone est déjà là : rien à télécharger.
        val tracks = requested.filterNot { LocalTrackId.isLocal(it.id) }
        if (tracks.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) { library.addDownloads(tracks) }
            tracks.distinctBy { it.id }.filter { it.id !in completed }.forEach { t ->
                retried -= t.id
                send { DownloadService.sendAddDownload(context, OfflineDownloadService::class.java, request(t), false) }
            }
        }
    }

    fun remove(id: String) {
        scope.launch {
            // Inconnu du gestionnaire (sauvegarde restaurée…) : il ignorerait la demande sans rien signaler.
            val stored = withContext(Dispatchers.IO) { runCatching { manager.downloadIndex.getDownload(id) } }
            send { DownloadService.sendRemoveDownload(context, OfflineDownloadService::class.java, id, false) }
            if (stored.isSuccess && stored.getOrNull() == null) removed(id)
        }
    }

    fun pause(id: String) = send { DownloadService.sendSetStopReason(context, OfflineDownloadService::class.java, id, STOP_USER, false) }

    fun resume(id: String) = send { DownloadService.sendSetStopReason(context, OfflineDownloadService::class.java, id, Download.STOP_REASON_NONE, false) }

    private fun setPaused(value: Boolean) {
        _paused.value = value
        pausePrefs.edit().putBoolean(KEY_PAUSED, value).apply()
    }

    fun pauseAll() = send {
        setPaused(true)
        DownloadService.sendPauseDownloads(context, OfflineDownloadService::class.java, false)
    }

    fun resumeAll() = send {
        setPaused(false)
        DownloadService.sendResumeDownloads(context, OfflineDownloadService::class.java, false)
    }

    /** Place occupée par l'audio téléchargé, en octets. */
    fun spaceBytes(): Long = cache.cacheSpace + (coversDir.listFiles()?.sumOf { it.length() } ?: 0L)

    /** Place encore libre sur le téléphone, en octets. */
    fun freeBytes(): Long = context.filesDir.usableSpace

    private fun send(action: () -> Unit) {
        runCatching(action).onFailure { Log.w(TAG, "service de téléchargement", it) }
    }

    private fun request(t: Track) = DownloadRequest.Builder(t.id, Uri.parse(TrackUri.build(t)))
        .setCustomCacheKey(cacheKey(t.id))
        .build()

    /** Un téléchargement a changé d'état : réveille le suivi de l'avancement s'il attendait. */
    private val activity = Channel<Unit>(Channel.CONFLATED)

    private fun changed(d: Download) {
        activity.trySend(Unit)
        val id = d.request.id
        val state = stateOf(d.state, d.stopReason) ?: return
        if (state == DownloadState.FAILED && restart.remove(id)) {
            scope.launch {
                withContext(Dispatchers.IO) { cache.removeResource(cacheKey(id)) }
                send { DownloadService.sendAddDownload(context, OfflineDownloadService::class.java, d.request, false) }
            }
        } else if (state == DownloadState.FAILED && retried.add(id)) {
            // Souvent une adresse de flux périmée : on la redemande une fois avant d'abandonner.
            streams.invalidate(id)
            send { DownloadService.sendAddDownload(context, OfflineDownloadService::class.java, d.request, false) }
        }
        if (state == DownloadState.DONE) completed += id else completed -= id
        val bytes = d.bytesDownloaded
        val total = d.contentLength.takeIf { it > 0 } ?: bytes
        scope.launch(Dispatchers.IO) {
            library.setDownloadState(id, state, bytes, total)
            if (state == DownloadState.DONE) keepExtras(id)
        }
    }

    private fun removed(id: String) {
        completed -= id
        loudness -= id
        scope.launch(Dispatchers.IO) {
            val cover = library.download(id)?.track?.cover
            library.deleteDownload(id)
            coverFile(id).delete()
            if (!cover.isNullOrBlank()) {
                // Les titres d'un album partagent la même adresse : la copie d'un autre prend la relève.
                val other = library.allDownloads().firstOrNull { it.track.cover == cover && coverFile(it.track.trackId).exists() }
                if (other != null) OfflineArt.put(cover, coverFile(other.track.trackId)) else OfflineArt.remove(cover)
            }
            lyrics.forgetOffline(id)
        }
    }

    /** Paroles et pochette d'un titre complet, pour qu'il s'affiche entièrement hors ligne. */
    private suspend fun keepExtras(id: String) {
        val track = library.download(id)?.track?.toTrack() ?: return
        runCatching { lyrics.keepOffline(track) }.onFailure { Log.w(TAG, "paroles hors ligne", it) }
        if (track.cover.isBlank()) return
        val file = coverFile(id)
        if (!file.exists()) runCatching {
            http.newCall(Request.Builder().url(YtParser.resize(track.cover, 544)).build()).execute().use { r ->
                if (!r.isSuccessful) return@use
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.outputStream().use { out -> r.body.byteStream().copyTo(out) }
                tmp.renameTo(file)
            }
        }.onFailure { Log.w(TAG, "pochette hors ligne", it) }
        if (file.exists()) OfflineArt.put(track.cover, file)
    }

    private fun coverFile(id: String) = File(coversDir, "${SourceTrackId.fileName(id)}.jpg")

    companion object {
        private const val TAG = "UnisonDownloads"
        private const val STOP_USER = 1
        private const val KEY_PAUSED = "paused"
        const val KEY_PREFIX = "dl:"

        /** Motif d'arrêt avec lequel redemander un titre noté [state] mais inconnu du gestionnaire ; null : ne pas le redemander. */
        fun stopReasonOf(state: Int): Int? = when (state) {
            DownloadState.QUEUED, DownloadState.DOWNLOADING -> Download.STOP_REASON_NONE
            DownloadState.PAUSED -> STOP_USER
            else -> null
        }

        /** Vrai si [stream] est le fichier déjà commencé dans [row], ou si son format n'a pas été noté. */
        fun sameFile(row: DownloadRow?, stream: StreamInfo): Boolean = when {
            row == null || (row.sourceId == SourceIds.YOUTUBE && row.itag == 0) -> true
            row.sourceId != stream.sourceId -> false
            row.sourceId == SourceIds.YOUTUBE -> row.itag == stream.itag
            else -> row.codec == stream.codec && row.bitrateKbps == stream.bitrateKbps &&
                row.sampleRate == stream.sampleRateHz && row.bitDepth == stream.bitDepth
        }

        /** Clé de cache d'un titre téléchargé : stable, quel que soit le format du flux. */
        fun cacheKey(id: String) = "$KEY_PREFIX$id"

        /**
         * État affiché d'un téléchargement d'après celui du gestionnaire de Media3 ; null pour les états
         * transitoires (suppression, redémarrage) qui ne changent rien à l'écran.
         */
        fun stateOf(media3State: Int, stopReason: Int): Int? = when (media3State) {
            Download.STATE_QUEUED -> if (stopReason != Download.STOP_REASON_NONE) DownloadState.PAUSED else DownloadState.QUEUED
            Download.STATE_STOPPED -> DownloadState.PAUSED
            Download.STATE_DOWNLOADING -> DownloadState.DOWNLOADING
            Download.STATE_COMPLETED -> DownloadState.DONE
            Download.STATE_FAILED -> DownloadState.FAILED
            else -> null
        }
    }
}
