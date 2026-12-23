package fr.lulu.unison.source

import android.util.Log
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.LocalTrackId
import fr.lulu.unison.model.Track
import fr.lulu.unison.youtube.Quality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** D'où vient le son d'un titre : le lecteur et les téléchargements ne connaissent que cette interface. */
interface StreamResolver {
    /** Flux de [ref] ; lève [StreamUnavailableException] quand aucune source ne peut le jouer. */
    suspend fun resolve(ref: TrackRef, request: StreamRequest = StreamRequest.Best, purpose: Purpose = Purpose.PLAY): StreamInfo

    /** Sources importées à interroger, dans l'ordre. */
    val ranking: List<String> get() = emptyList()

    /** Oublie le flux connu de [id] (adresse expirée) ; la prochaine résolution le redemande. */
    fun invalidate(id: String)

    /**
     * Lecture : cherche [ref] dans les sources importées activées pendant que YouTube Music le joue déjà, avec plus de
     * temps que [resolve] n'en laisse. Flux de la source, ou null s'il n'y a rien de mieux à jouer.
     */
    suspend fun upgrade(ref: TrackRef, request: StreamRequest): StreamInfo? = null

    /** Source importée dont le flux de [ref] est déjà connu : un [TrackRef.via] qui la désigne se lit sans attente. */
    fun readySource(ref: TrackRef, request: StreamRequest): String? = null

    /**
     * Le flux de [id] venu d'une source importée ([sourceId], ou celle qui a servi le dernier flux) ne se lit pas :
     * réponse HTTP [httpCode] du serveur audio, ou autre panne. Le titre ne lui est plus demandé pendant un moment
     * (toute la source après une 429 ou une 5xx) et se lit ailleurs : autre source, ou YouTube Music si le repli est permis.
     * Vrai quand la prochaine résolution de [id] ira donc ailleurs.
     */
    fun reject(id: String, sourceId: String? = null, httpCode: Int? = null): Boolean = false

    enum class Purpose { PLAY, DOWNLOAD }
}

/** Ce que la résolution lit des réglages, à chaque titre. */
data class ResolverSettings(
    /** Sources importées activées, dans l'ordre où les interroger. Aucune : tout vient de YouTube Music. */
    val sources: List<String> = emptyList(),
    /** Un titre qu'aucune source n'a (ou ne peut donner) se lit sur YouTube Music. */
    val fallbackToYouTube: Boolean = true,
)

/** Une source importée et ce qu'elle autorise. */
class ImportedSource(val source: MusicSource, val allowDownloads: Boolean)

/**
 * Choisit la source de chaque flux.
 *
 * - Titre d'une source importée (`src:…`) : cette source ; si elle n'est plus là, ne l'a plus ou ne répond pas,
 *   le même enregistrement est cherché dans les autres sources, puis sur YouTube Music (titre, artiste, durée).
 * - Titre YouTube Music, avec des sources importées activées : la lecture part sur YouTube Music sans attendre, et
 *   [upgrade] cherche en parallèle le même enregistrement dans les sources ([TrackMatcher]) ; le lecteur bascule
 *   dessus une fois trouvé, en le désignant par [TrackRef.via]. Sans repli autorisé, les sources sont attendues.
 * - Les sources sont interrogées dans l'ordre choisi : la suivante dès que l'une échoue ou n'a pas le titre, ou au
 *   bout de [HEDGE_MS] sans réponse, la première trouvée l'emportant alors.
 * - Écoute à plusieurs : les titres YouTube restent sur YouTube pour que tous les téléphones jouent exactement
 *   le même enregistrement (la synchronisation en dépend) ; un titre d'une source importée y est d'abord cherché
 *   sur YouTube Music, et ne vient de la source que s'il n'y est pas.
 * - « Économie de données » : pas de substitution (les sources importées visent la haute qualité).
 */
class SourceResolver(
    private val youtube: MusicSource,
    /** Source importée [id], ou null si elle n'existe pas (ou plus). */
    private val imported: (id: String) -> ImportedSource?,
    private val settings: () -> ResolverSettings = { ResolverSettings() },
    /** Vrai pendant une écoute à plusieurs. */
    private val shared: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val background: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Adresse du fichier d'un titre des dossiers du téléphone, ou null s'il n'est pas sur celui-ci. */
    private val localUri: (id: String) -> String? = { null },
) : StreamResolver {
    private class Match(val trackId: String?, val until: Long)
    private class Found(val source: MusicSource, val trackId: String, val info: StreamInfo)

    /** Correspondances déjà établies : « source|titre » → identifiant dans l'autre source (null : absent). */
    private val matches = ConcurrentHashMap<String, Match>()
    /** Source et identifiant qui ont servi le dernier flux de chaque titre, pour [invalidate]. */
    private val served = ConcurrentHashMap<String, Pair<MusicSource, String>>()
    /** Flux de la source importée déjà trouvés, par titre YouTube Music. */
    private val found = ConcurrentHashMap<String, Found>()
    private val pending = ConcurrentHashMap<String, Deferred<Found?>>()
    /** « source|titre » dont le flux a échoué à la lecture → fin de la mise à l'écart. */
    private val rejected = ConcurrentHashMap<String, Long>()
    /** Source dont le serveur audio est saturé (429, 5xx) → fin de la pause. */
    private val cooling = ConcurrentHashMap<String, Long>()
    /** Titres de suite pour lesquels une source était en panne ou muette. */
    private val failures = ConcurrentHashMap<String, Set<String>>()

    override val ranking get() = settings().sources

    override suspend fun resolve(ref: TrackRef, request: StreamRequest, purpose: StreamResolver.Purpose): StreamInfo {
        val s = settings()
        val budget = if (purpose == StreamResolver.Purpose.DOWNLOAD) DOWNLOAD_BUDGET_MS else PLAY_BUDGET_MS
        if (LocalTrackId.isLocal(ref.id)) return resolveLocal(ref, request, purpose, budget)
        val src = SourceTrackId.parse(ref.id)
        if (src != null) {
            val (configId, trackId) = src
            val imp = imported(configId)
            // À plusieurs, chacun cherche d'abord le même enregistrement sur YouTube Music : tous les téléphones,
            // qu'ils aient ou non cette source, jouent alors le même fichier et restent synchronisés.
            if (shared() && purpose == StreamResolver.Purpose.PLAY) {
                attempt(budget) { matchIn(youtube, SourceIds.YOUTUBE, ref, budget)?.let { id -> youtube.stream(id, request)?.let { id to it } } }
                    ?.let { (id, info) -> return served(ref.id, youtube, id, info) }
            }
            val others = if (purpose == StreamResolver.Purpose.PLAY && !shared()) usable(ref, request).filter { it.source.id != configId } else emptyList()
            // Déjà en échec pour ce titre : on n'y revient que s'il ne peut venir de nulle part ailleurs.
            val skip = unusable(configId, ref.id) && (s.fallbackToYouTube || others.isNotEmpty())
            if (imp != null && !skip && (purpose == StreamResolver.Purpose.PLAY || imp.allowDownloads)) {
                attempt(budget, configId to ref.id) { imp.source.stream(trackId, request)?.takeIf { it.fits(purpose) } }?.let { return served(ref.id, imp.source, trackId, it) }
            }
            if (others.isNotEmpty()) {
                attempt(budget) { findFirst(others, ref, request) }?.let { return served(ref.id, it.source, it.trackId, it.info) }
            }
            if (!s.fallbackToYouTube && imp != null) throw StreamUnavailableException(tr(R.string.track_unavailable_in_the_source))
            val ytId = matchIn(youtube, SourceIds.YOUTUBE, ref, budget)
                ?: throw StreamUnavailableException(tr(R.string.track_not_found_on_youtube_music))
            return served(ref.id, youtube, ytId, youtube.stream(ytId, request) ?: throw StreamUnavailableException(tr(R.string.track_unavailable)))
        }

        // Élément du lecteur déjà passé sur la source : rouvert (saut, nouvel essai), il en garde le fichier, même si
        // l'écoute est devenue partagée ou l'économie de données activée entre-temps.
        if (ref.via != null && purpose == StreamResolver.Purpose.PLAY) {
            found[ref.id]?.takeIf { it.source.id == ref.via && fresh(it) && !unusable(it.source.id, ref.id) }
                ?.let { return served(ref.id, it.source, it.trackId, it.info) }
        }
        val sources = substitutesFor(ref, request).filter { purpose == StreamResolver.Purpose.PLAY || it.allowDownloads }
        if (sources.isNotEmpty()) {
            val via = sources.firstOrNull { it.source.id == ref.via }
            val f = if (purpose == StreamResolver.Purpose.DOWNLOAD) {
                // Un fichier gardé vaut la peine d'attendre : une source après l'autre, sans jamais les mettre en concurrence.
                sources.firstNotNullOfOrNull { c -> attempt(budget) { lookup(c.source, ref, request, budget)?.takeIf { it.info.fits(purpose) } } }
            } else {
                via?.let { attempt(budget) { find(it.source, ref, request) } }
                    // Sans repli, ce sont les sources ou rien : mieux vaut leur laisser le temps de répondre.
                    ?: if (s.fallbackToYouTube) null else findFirst(sources, ref, request)
            }
            if (f != null) return served(ref.id, f.source, f.trackId, f.info)
            if (!s.fallbackToYouTube) throw StreamUnavailableException(tr(R.string.track_missing_from_your_sources))
        }
        val info = try {
            youtube.stream(ref.id, request)
        } catch (e: AgeRestrictedException) {
            // Réservé aux adultes sur YouTube : une source l'a peut-être, on les laisse répondre tout de suite.
            val f = attempt(budget) { findFirst(sources, ref, request) } ?: throw e
            return served(ref.id, f.source, f.trackId, f.info)
        }
        return served(ref.id, youtube, ref.id, info ?: throw StreamUnavailableException(tr(R.string.track_unavailable)))
    }

    /**
     * Fichier du téléphone : lu directement. À plusieurs, comme pour une source importée, chacun cherche d'abord
     * le titre sur YouTube Music pour que tous jouent le même enregistrement. Un téléphone qui n'a pas le fichier
     * (invité d'une session, bibliothèque restaurée) ne peut compter que sur YouTube Music.
     */
    private suspend fun resolveLocal(ref: TrackRef, request: StreamRequest, purpose: StreamResolver.Purpose, budget: Long): StreamInfo {
        val file = localUri(ref.id)
        if (file == null || (shared() && purpose == StreamResolver.Purpose.PLAY)) {
            attempt(budget) { matchIn(youtube, SourceIds.YOUTUBE, ref, budget)?.let { id -> youtube.stream(id, request)?.let { id to it } } }
                ?.let { (id, info) -> return served(ref.id, youtube, id, info) }
        }
        if (file == null) throw StreamUnavailableException(tr(R.string.file_missing_from_this_phone))
        return StreamInfo(url = file, expiresAtMs = Long.MAX_VALUE, sourceId = SourceIds.LOCAL, cacheKey = ref.id)
    }

    override suspend fun upgrade(ref: TrackRef, request: StreamRequest): StreamInfo? {
        return findFirst(substitutesFor(ref, request), ref, request)?.info
    }

    override fun readySource(ref: TrackRef, request: StreamRequest): String? =
        substitutesFor(ref, request).firstNotNullOfOrNull { known(it.source, ref) }?.source?.id

    override fun reject(id: String, sourceId: String?, httpCode: Int?): Boolean {
        val last = served[id]
        val src = sourceId ?: last?.first?.takeIf { it !== youtube }?.id ?: return false
        if (src == SourceIds.YOUTUBE) return false
        val t = now()
        // Refusé deux fois de suite, le titre n'a pas pu aller dans une autre source : ne pas le promettre encore, il tournerait en rond.
        val again = unusable(src, id)
        rejected["$src|$id"] = t + REJECT_MS
        if (rejected.size > MAX_MATCHES) rejected.entries.removeIf { it.value <= t }
        if (httpCode == 429 || (httpCode != null && httpCode in 500..599)) {
            cooling[src] = t + COOLDOWN_MS
            Log.i(TAG, "serveur audio de la source $src saturé ($httpCode) : pause de ${COOLDOWN_MS / 1000} s")
        } else {
            Log.i(TAG, "flux de la source $src illisible${httpCode?.let { " ($it)" }.orEmpty()} : titre écarté")
        }
        found.remove(id)
        if (last != null && last.first.id == src) {
            served.remove(id)
            last.first.invalidate(last.second)
        }
        return settings().let { s -> s.fallbackToYouTube || !again && s.sources.any { it != src && !unusable(it, id) && imported(it) != null } }
    }

    /** La source [sourceId] ne doit pas servir [id] pour l'instant (flux déjà en échec, ou serveur saturé). */
    private fun unusable(sourceId: String, id: String): Boolean {
        val t = now()
        return (rejected["$sourceId|$id"] ?: 0L) > t || (cooling[sourceId] ?: 0L) > t
    }

    /** Sources importées qui peuvent jouer à la place de YouTube Music le titre YouTube [ref], dans l'ordre choisi. */
    private fun substitutesFor(ref: TrackRef, request: StreamRequest): List<ImportedSource> =
        if (SourceTrackId.parse(ref.id) != null || LocalTrackId.isLocal(ref.id) || shared()) emptyList() else usable(ref, request)

    private fun usable(ref: TrackRef, request: StreamRequest): List<ImportedSource> {
        if (request != StreamRequest.Best) return emptyList()
        val s = settings()
        val all = s.sources.mapNotNull(imported)
        val ready = all.filterNot { unusable(it.source.id, ref.id) }
        // Sans repli, ce sont les sources ou rien : elles restent demandées même après un échec.
        return if (ready.isEmpty() && !s.fallbackToYouTube) all else ready
    }

    /** [ref] dans la première des [candidates] qui l'a (voir [SourceResolver] pour l'ordre). */
    private suspend fun findFirst(candidates: List<ImportedSource>, ref: TrackRef, request: StreamRequest): Found? {
        candidates.firstNotNullOfOrNull { known(it.source, ref) }?.let { return it }
        if (candidates.size <= 1) return candidates.firstOrNull()?.let { find(it.source, ref, request) }
        return coroutineScope {
            val waiting = ArrayDeque(candidates)
            val running = mutableListOf<Deferred<Found?>>()
            var winner: Found? = null
            while (winner == null && (waiting.isNotEmpty() || running.isNotEmpty())) {
                waiting.removeFirstOrNull()?.let { c -> running += async { find(c.source, ref, request) } }
                // `select` donne la priorité au premier de la liste : à égalité, l'ordre choisi l'emporte.
                val next: suspend () -> Pair<Deferred<Found?>, Found?> = { select { running.forEach { d -> d.onAwait { d to it } } } }
                val (done, found) = (if (waiting.isEmpty()) next() else withTimeoutOrNull(HEDGE_MS) { next() }) ?: continue
                running -= done
                winner = found
            }
            // Les recherches abandonnées ici vont à leur terme à l'arrière-plan (voir [find]).
            running.forEach { it.cancel() }
            winner
        }
    }

    /**
     * [ref] et son flux dans [source], avec [UPGRADE_BUDGET_MS]. Les demandes simultanées d'un même titre
     * (préchargement de la file, puis lecture) partagent une seule recherche, qui va à son terme même si plus
     * personne ne l'attend : un serveur qui démarre à froid n'est attendu qu'une fois.
     */
    private suspend fun find(source: MusicSource, ref: TrackRef, request: StreamRequest): Found? {
        known(source, ref)?.let { return it }
        val key = "${source.id}|${ref.id}"
        val search = pending.computeIfAbsent(key) {
            // Démarrage différé : la recherche ne doit pas pouvoir finir (et se retirer) avant d'être enregistrée.
            background.async(start = CoroutineStart.LAZY) {
                attempt(UPGRADE_BUDGET_MS) { lookup(source, ref, request, UPGRADE_BUDGET_MS) }?.also { remember(ref.id, it) }
            }
        }
        search.invokeOnCompletion { pending.remove(key, search) }
        search.start()
        return search.await()
    }

    private suspend fun lookup(source: MusicSource, ref: TrackRef, request: StreamRequest, budgetMs: Long): Found? {
        val trackId = matchIn(source, source.id, ref, budgetMs) ?: return null
        return attempt(budgetMs, source.id to ref.id) { source.stream(trackId, request) }?.let { Found(source, trackId, it) }
    }

    private fun known(source: MusicSource, ref: TrackRef): Found? = found[ref.id]?.takeIf { it.source === source && fresh(it) }

    private fun fresh(f: Found) = f.info.expiresAtMs - EXPIRY_MARGIN_MS > now()

    private fun remember(id: String, f: Found) {
        // Recherche lancée avant un échec de lecture : son résultat ne doit pas faire revenir sur la source.
        if (unusable(f.source.id, id)) return
        // Une autre source a répondu avant et joue peut-être déjà : la retardataire ne prend pas sa place.
        if (found[id]?.let { it.source !== f.source && fresh(it) && it.source.id in ranking && !unusable(it.source.id, id) } == true) return
        found[id] = f
        if (found.size > MAX_FOUND) found.entries.removeIf { !fresh(it.value) }
        Log.d(TAG, "titre trouvé dans la source ${f.source.id}")
    }

    private fun served(id: String, source: MusicSource, trackId: String, info: StreamInfo): StreamInfo {
        served[id] = source to trackId
        Log.d(TAG, "flux servi par ${if (source === youtube) "YouTube Music" else "la source ${source.id}"} (${info.codec ?: "format inconnu"}${if (info.itag != 0) ", itag ${info.itag}" else ""})")
        return info
    }

    /**
     * Exécute [block] dans le temps imparti ; une panne ou un délai dépassé valent « pas de flux ».
     * [asked] : source interrogée et titre demandé, pour mettre de côté une source en panne.
     */
    private suspend fun <T> attempt(budgetMs: Long, asked: Pair<String, String>? = null, block: suspend () -> T?): T? = try {
        withTimeout(budgetMs) { block() }.also { if (asked != null) failures.remove(asked.first) }
    } catch (e: TimeoutCancellationException) {
        Log.i(TAG, "source trop lente, repli")
        failed(asked)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.i(TAG, "source indisponible (${e::class.simpleName}), repli")
        if (e is AddonException.Unavailable) failed(asked)
        null
    }

    /** Une source en panne sur deux titres de suite n'est plus demandée pendant un moment : chaque titre l'attendrait. */
    private fun failed(asked: Pair<String, String>?) {
        val (source, id) = asked ?: return
        val titles = failures.merge(source, setOf(id)) { a, b -> a + b } ?: return
        if (titles.size < DOWN_AFTER) return
        failures.remove(source)
        cooling[source] = maxOf(cooling[source] ?: 0L, now() + DOWN_MS)
        Log.i(TAG, "source $source en panne : pause de ${DOWN_MS / 1000} s")
    }

    /** Identifiant, dans [source], du même enregistrement que [ref] (recherche puis [TrackMatcher]). */
    private suspend fun matchIn(source: MusicSource, sourceId: String, ref: TrackRef, budgetMs: Long): String? {
        if (ref.title.isBlank()) return null
        val key = "$sourceId|${ref.id}"
        matches[key]?.takeIf { it.until > now() }?.let { return it.trackId }
        val target = TrackMatcher.Candidate(ref.title, ref.artist, ref.durationMs)
        // Les moteurs de recherche des sources sont sensibles à la forme de la requête (« Bohemian Rhapsody Queen »
        // ne trouve pas Queen, « Queen Bohemian Rhapsody » oui) : à défaut, l'artiste principal puis le titre seul.
        val queries = listOf(
            listOf(ref.title, ref.artist).filter { it.isNotBlank() }.joinToString(" "),
            listOf(TrackMatcher.mainArtist(ref.artist), TrackMatcher.baseTitle(ref.title)).filter { it.isNotBlank() }.joinToString(" "),
        ).distinctBy { it.lowercase() }
        val deadline = now() + budgetMs
        var best: Track? = null
        for (query in queries) {
            val left = deadline - now()
            if (left <= 0) break
            val results = attempt(left, if (source === youtube) null else sourceId to ref.id) { source.search(query, SEARCH_LIMIT) } ?: return null
            best = TrackMatcher.best(target, results) { TrackMatcher.Candidate(it.title, it.artist, it.durationMs) }
            if (best != null) break
        }
        val trackId = best?.id?.let { SourceTrackId.parse(it)?.second ?: it }
        matches[key] = Match(trackId, now() + if (trackId != null) HIT_TTL_MS else MISS_TTL_MS)
        if (matches.size > MAX_MATCHES) matches.entries.removeIf { it.value.until <= now() }
        return trackId
    }

    /** Titres de la source importée [id] pour [query] (recherche directe dans la source). */
    suspend fun searchIn(id: String, query: String) = imported(id)?.source?.search(query, SEARCH_PAGE).orEmpty()

    override fun invalidate(id: String) {
        served.remove(id)?.let { (source, trackId) -> source.invalidate(trackId) }
        found.remove(id)
        if (SourceTrackId.parse(id) == null) youtube.invalidate(id)
    }

    private companion object {
        const val TAG = "UnisonSources"
        /** Temps accordé à une source importée avant de passer à YouTube Music, en lecture. */
        const val PLAY_BUDGET_MS = 6_000L
        /** Sans réponse d'une source après ce délai, la suivante est interrogée à son tour. */
        const val HEDGE_MS = 2_500L
        /** Titres de suite en échec avant de mettre une source de côté, et pour combien de temps. */
        const val DOWN_AFTER = 2
        const val DOWN_MS = 60_000L
        /** Recherche menée pendant que YouTube Music joue : de quoi laisser démarrer un serveur endormi. */
        const val UPGRADE_BUDGET_MS = 20_000L
        /** Un flux trouvé n'est plus proposé à moins de cette marge de son expiration. */
        const val EXPIRY_MARGIN_MS = 2 * 60_000L
        const val MAX_FOUND = 64
        const val DOWNLOAD_BUDGET_MS = 20_000L
        const val SEARCH_LIMIT = 10
        const val SEARCH_PAGE = 30
        const val HIT_TTL_MS = 24 * 3_600_000L
        const val MISS_TTL_MS = 30 * 60_000L
        const val MAX_MATCHES = 1_000
        /** Un titre dont le flux de la source a échoué se lit ailleurs pendant ce temps. */
        const val REJECT_MS = 15 * 60_000L
        /** Pause d'une source dont le serveur audio répond 429 ou 5xx : il n'est plus sollicité. */
        const val COOLDOWN_MS = 3 * 60_000L
    }
}

/** Un téléchargement enregistre un fichier unique : un flux DASH (manifeste et segments) ne s'y prête pas. */
private fun StreamInfo.fits(purpose: StreamResolver.Purpose) =
    purpose == StreamResolver.Purpose.PLAY || transport == Transport.PROGRESSIVE

/** Demande de flux correspondant au réglage de qualité : « Économie de données » plafonne le débit. */
fun Quality.toRequest(): StreamRequest = when (this) {
    Quality.HIGH -> StreamRequest.Best
    Quality.LOW -> StreamRequest.Capped(LOW_KBPS)
}

/** Plafond de l'économie de données, en kbps. */
const val LOW_KBPS = 96
