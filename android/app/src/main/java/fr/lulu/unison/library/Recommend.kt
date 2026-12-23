package fr.lulu.unison.library

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import java.text.Normalizer
import fr.lulu.unison.youtube.YtParser
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import fr.lulu.unison.importer.ImportMatch
import fr.lulu.unison.model.Track
import fr.lulu.unison.source.SourceTrackId
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.Explored
import fr.lulu.unison.youtube.YtItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.pow
import kotlin.random.Random

/** Un titre à découvrir, et l'artiste qu'on écoute déjà dont il est proche. */
@Serializable
data class Pick(val track: Track, val because: String)

/** Un mix d'une famille de goûts : des titres qu'on aime et des nouveaux, en alternance. */
@Serializable
data class HomeMix(val key: String, val title: String, val subtitle: String, val tracks: List<Track>) {
    /** Pochettes de la carte : quatre différentes, ou une seule quand il n'y en a pas assez. */
    val covers: List<String> get() = coversOf(tracks)

    companion object {
        fun coversOf(tracks: List<Track>): List<String> =
            // Les vraies pochettes d'abord : une miniature de vidéo, large, est coupée et parfois bordée de noir.
            tracks.map { it.cover }.filter { it.isNotBlank() }.distinct().sortedBy { YtParser.isVideoThumbnail(it) }.let { if (it.size >= 4) it.take(4) else it.take(1) }
    }
}

/** Tout ce que l'accueil recommande, calculé en une fois : rien n'y est proposé deux fois. */
@Serializable
data class Recommendations(
    val savedAt: Long = 0,
    /** Titres de départ, pour savoir si les goûts ont changé depuis. */
    val seeds: List<String> = emptyList(),
    val mixes: List<HomeMix> = emptyList(),
    val discover: List<Pick> = emptyList(),
    val artists: List<ArtistItem> = emptyList(),
) {
    val isEmpty: Boolean get() = mixes.isEmpty() && discover.isEmpty() && artists.isEmpty()
}

/**
 * Les recommandations de l'accueil. On part des titres qu'on écoute vraiment, on demande à YouTube Music
 * plusieurs avis sur chacun ([Explored]), et on garde ce qui revient le plus souvent sans être déjà connu.
 * Sans réseau ni base, pour être testé.
 */
object Recommend {
    /** Un titre écouté et ce qu'il pèse en ce moment. */
    data class Taste(val track: Track, val weight: Double)

    /** Un titre de départ, l'artiste affiché et ce que YouTube Music en dit. */
    data class Seed(val track: Track, val artist: String, val found: Explored)

    /** Combien de fois un titre a déjà été proposé, et quand pour la dernière fois. */
    @Serializable
    data class Shown(val times: Int, val at: Long)

    const val SEEDS = 6
    const val MIN_SEEDS = 3
    const val MAX_MIXES = 4
    const val DISCOVER = 20
    private const val MIX_SIZE = 40
    private const val FAVORITE_BONUS = 1.5
    /** Proposé autant de fois sans être écouté : on n'insiste pas. */
    private const val SHOWN_MAX = 3
    const val SHOWN_REST_MS = 30 * 24 * 3_600_000L
    /** Tirer l'accueil dix fois de suite ne compte que pour une présentation, mais montre d'autres titres. */
    const val SHOWN_ONCE_MS = 12 * 3_600_000L
    /** Part d'artistes en commun à partir de laquelle deux titres de départ relèvent du même goût. */
    private const val SAME_FAMILY = 0.25
    private const val CITED = 0.05

    // --- Artistes ---

    fun artistKey(name: String): String = ImportMatch.norm(name)

    fun artistKeys(track: Track): List<String> = ImportMatch.artists(track.artist).map(::artistKey).filter { it.isNotEmpty() }.distinct()

    fun mainArtist(track: Track): String = artistKeys(track).firstOrNull().orEmpty()

    fun isHiddenArtist(track: Track, hidden: Set<String>): Boolean = hidden.isNotEmpty() && artistKeys(track).any { it in hidden }

    /** Le même morceau sous un autre identifiant (clip, réédition) reste le même morceau. */
    fun songKey(track: Track): String = ImportMatch.norm(track.title.replace(versionNote, "")) + "|" + mainArtist(track)

    // --- Goûts ---

    /** Ce qu'on écoute, du plus chaud au plus froid, sans ce qu'on a demandé de ne plus recommander. */
    fun tastes(history: List<HistoryRow>, favorites: Set<String>, hidden: Set<String>, hiddenArtists: Set<String>, now: Long): List<Taste> =
        history.asSequence()
            .filter { it.track.trackId !in hidden }
            .map { row ->
                val heat = Frecency.at(row.heat, row.heatAt, now)
                Taste(row.track.toTrack(), if (row.track.trackId in favorites) heat * FAVORITE_BONUS else heat)
            }
            .filter { it.weight > 0.01 && !isHiddenArtist(it.track, hiddenArtists) }
            .sortedByDescending { it.weight }
            .toList()

    fun artistWeights(tastes: List<Taste>): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (t in tastes) for (key in artistKeys(t.track)) out[key] = (out[key] ?: 0.0) + t.weight
        return out
    }

    /**
     * Titres de départ : le plus chaud de chacun des artistes les plus écoutés, donc jamais deux fois le même
     * artiste. [extra] (favoris, artistes suivis) complète quand on a peu écouté.
     */
    fun seeds(tastes: List<Taste>, extra: List<Track>, limit: Int = SEEDS): List<Track> {
        val weights = artistWeights(tastes)
        val heard = tastes.filter { canSeed(it.track) }.distinctBy { mainArtist(it.track) }.sortedByDescending { weights[mainArtist(it.track)] ?: 0.0 }
        return (heard.map { it.track } + extra.filter(::canSeed)).distinctBy { mainArtist(it) }.take(limit)
    }

    /**
     * Artistes vers lesquels on est revenu : écoutés au moins deux jours différents. [plays] donne l'artiste d'un titre
     * et le jour de l'écoute. Un après-midi à essayer un artiste n'en fait pas un goût.
     */
    fun regulars(plays: List<Pair<String, Long>>): Set<String> {
        val days = HashMap<String, MutableSet<Long>>()
        for ((artist, day) in plays.distinct()) for (name in ImportMatch.artists(artist)) {
            val key = artistKey(name)
            if (key.isNotEmpty()) days.getOrPut(key) { HashSet() } += day
        }
        return days.filterValues { it.size >= 2 }.keys
    }

    /** Les goûts sûrs : ceux dont l'artiste principal est dans [trusted] (habitués, suivis, favoris). */
    fun sure(tastes: List<Taste>, trusted: Set<String>): List<Taste> = tastes.filter { mainArtist(it.track) in trusted }

    /** Quand les goûts sûrs ne suffisent pas, les artistes essayés une fois complètent, juste assez pour proposer quelque chose. */
    fun completeSeeds(sure: List<Track>, tastes: List<Taste>): List<Track> =
        if (sure.size >= MIN_SEEDS) sure else (sure + seeds(tastes, emptyList())).distinctBy { mainArtist(it) }.take(MIN_SEEDS)

    /** Seul un titre de YouTube Music a une radio, et un titre sans artiste ne dit rien d'un goût. */
    private fun canSeed(t: Track) = !LocalTrackId.isLocal(t.id) && !SourceTrackId.isSource(t.id) && mainArtist(t).isNotEmpty()

    /**
     * Nom à afficher pour l'artiste d'un titre. « Justice et Tame Impala » donne « Justice », qu'on retrouve seul dans
     * [names] ; « Tyler, The Creator » reste entier, puisque « Tyler » n'y est jamais.
     */
    fun displayArtist(track: Track, names: Collection<String>): String {
        val first = ImportMatch.artists(track.artist).firstOrNull() ?: return track.artist
        return if (names.any { it.equals(first, ignoreCase = true) }) first else track.artist
    }

    // --- Familles de goûts ---

    private fun neighbours(seed: Seed): Set<String> =
        (seed.found.radio.map(::mainArtist) + seed.found.artists.map { artistKey(it.title) }).filterTo(HashSet()) { it.isNotEmpty() && it != mainArtist(seed.track) }

    /**
     * Regroupe les titres de départ qui partagent des artistes voisins. On compare toujours au premier de la
     * famille, le plus écouté : de proche en proche, tout finirait dans le même groupe.
     */
    fun families(seeds: List<Seed>, max: Int = MAX_MIXES): List<List<Seed>> {
        val near = seeds.associateWith(::neighbours)
        val out = mutableListOf<MutableList<Seed>>()
        for (seed in seeds) {
            val mine = near.getValue(seed)
            val home = out.map { it to likeness(it.first(), seed, near.getValue(it.first()), mine) }
                .filter { it.second >= SAME_FAMILY }.maxByOrNull { it.second }?.first
            if (home != null) home += seed else out += mutableListOf(seed)
        }
        return out.take(max)
    }

    internal fun likeness(a: Seed, b: Seed) = likeness(a, b, neighbours(a), neighbours(b))

    private fun likeness(a: Seed, b: Seed, nearA: Set<String>, nearB: Set<String>): Double {
        // Se citer l'un l'autre rapproche, sans suffire : la radio d'un chanteur cite tous les succès de son pays.
        val cited = (if (mainArtist(b.track) in nearA) CITED else 0.0) + if (mainArtist(a.track) in nearB) CITED else 0.0
        val smallest = minOf(nearA.size, nearB.size)
        return cited + if (smallest == 0) 0.0 else nearA.count { it in nearB }.toDouble() / smallest
    }

    // --- Choix des titres ---

    /** Clip, live, remix, reprise… reconnus entre parenthèses ou après un tiret : « Live Forever » est un vrai titre. */
    private val versionWords =
        """clip|vid[eé]o|visuali[sz]er|lyrics?|paroles|live|remix|mix[eé]|edit|sped ?up|slowed|nightcore|reverb|karaok[eé]|cover|reprise|instrumental|acousti\w*|a ?cap+el+a|demo|session|behind the scenes|re-?recorded|orchestral\w*|bootleg|mashup|1 ?h(?:eure|our)?"""
    private val version = Regex("""(?:[(\[][^)\]]*|\s[-–|]\s.*)\b(?:$versionWords)\b""", RegexOption.IGNORE_CASE)

    /** La seule mention entre parenthèses, à retirer pour comparer deux versions d'un titre. */
    private val versionNote = Regex("""\s*[(\[][^)\]]*\b(?:$versionWords)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

    fun isVersion(title: String): Boolean = version.containsMatchIn(title)

    /** Les avis de YouTube Music et leur poids : la radio ordinaire est la plus prudente, donc la moins utile ici. */
    private fun sources(e: Explored) = listOf(e.deepCuts to 1.0, e.discovery to 1.0, e.similar to 0.8, e.radio to 0.5)

    /** Un titre nouveau, sa note et l'artiste de départ qui l'a le plus soutenu. */
    private class Candidate(val track: Track) {
        var score = 0.0
        val by = HashMap<String, Double>()
    }

    /**
     * Titres nouveaux proposés pour [seeds], du plus au moins recommandé. Chaque avis compte, davantage en tête de
     * liste ; ceux de plusieurs titres de départ s'additionnent.
     */
    fun rank(
        seeds: List<Seed>,
        known: Set<String>,
        knownSongs: Set<String>,
        hidden: Set<String>,
        hiddenArtists: Set<String>,
        artistWeights: Map<String, Double>,
        shown: Map<String, Shown>,
        now: Long,
        keepVersions: Boolean = false,
    ): List<Pick> {
        val found = LinkedHashMap<String, Candidate>()
        for (seed in seeds) for ((tracks, weight) in sources(seed.found)) tracks.forEachIndexed { i, t ->
            val key = songKey(t)
            if (t.id in known || t.id in hidden || key in knownSongs || t.title.isBlank() || t.artist.isBlank()) return@forEachIndexed
            if (!keepVersions && isVersion(t.title)) return@forEachIndexed
            if (isHiddenArtist(t, hiddenArtists)) return@forEachIndexed
            val points = weight / (1 + i * 0.05)
            val c = found.getOrPut(key) { Candidate(t) }
            c.score += points
            c.by[seed.artist] = (c.by[seed.artist] ?: 0.0) + points
        }
        val top = artistWeights.values.maxOrNull() ?: 0.0
        return found.values.mapNotNull { c ->
            val seen = shown[c.track.id]?.takeIf { now - it.at < SHOWN_REST_MS }
            if (seen != null && seen.times >= SHOWN_MAX) return@mapNotNull null
            // Un artiste qu'on écoute déjà beaucoup n'est pas une découverte.
            val familiar = if (top <= 0) 0.0 else (artistKeys(c.track).maxOfOrNull { artistWeights[it] ?: 0.0 } ?: 0.0) / top
            val score = c.score * (if (familiar > 0) 0.4 * (1 - familiar) + 0.1 else 1.0) * 0.6.pow(seen?.times ?: 0) *
                if (seen != null && now - seen.at < SHOWN_ONCE_MS) 0.25 else 1.0
            Pick(c.track, c.by.maxBy { it.value }.key) to score
        }.sortedByDescending { it.second }.map { it.first }
    }

    /** Au plus [each] titres par artiste. */
    fun capArtists(picks: List<Pick>, each: Int): List<Pick> {
        val count = HashMap<String, Int>()
        return picks.filter { p -> count.merge(mainArtist(p.track), 1, Int::plus)!! <= each }
    }

    /** Prend tour à tour pour chaque artiste de départ, dans l'ordre : le goût le plus écouté ne prend pas toute la place. */
    fun balance(picks: List<Pick>, order: List<String>, size: Int): List<Pick> {
        val queues = order.map { a -> ArrayDeque(picks.filter { it.because == a }) }
        val out = mutableListOf<Pick>()
        while (out.size < size && queues.any { it.isNotEmpty() }) for (q in queues) if (out.size < size) q.removeFirstOrNull()?.let(out::add)
        return out
    }

    /** Un titre connu, un nouveau, un connu… ; ce qui reste d'un côté finit la liste. */
    fun alternate(known: List<Track>, new: List<Track>): List<Track> {
        val out = ArrayList<Track>(known.size + new.size)
        for (i in 0 until maxOf(known.size, new.size)) { known.getOrNull(i)?.let(out::add); new.getOrNull(i)?.let(out::add) }
        return out.distinctBy { it.id }
    }

    // --- L'accueil ---

    fun build(
        seeds: List<Seed>,
        tastes: List<Taste>,
        known: Set<String>,
        knownSongs: Set<String>,
        hidden: Set<String>,
        hiddenArtists: Set<String>,
        followed: Set<String>,
        shown: Map<String, Shown>,
        now: Long,
        random: Random = Random.Default,
    ): Recommendations {
        val weights = artistWeights(tastes)
        // Celui qui écoute beaucoup de remix ou de live continue d'en recevoir.
        val keepVersions = tastes.take(40).let { l -> l.size >= 10 && l.count { isVersion(it.track.title) } >= l.size / 4 }
        fun rank(some: List<Seed>) = rank(some, known, knownSongs, hidden, hiddenArtists, weights, shown, now, keepVersions)

        val discover = balance(capArtists(rank(seeds), 1), seeds.map { it.artist }.distinct(), DISCOVER)
        val families = families(seeds)
        val mixes = families.mapNotNull { family ->
            val heads = family.map { it.artist }.distinct()
            val near = family.flatMapTo(HashSet()) { neighbours(it) + mainArtist(it.track) }
            val others = families.filter { it !== family }.flatMapTo(HashSet()) { f -> f.map { mainArtist(it.track) } }
            val loved = tastes.filter { mainArtist(it.track) in near && mainArtist(it.track) !in others }.map { it.track }
                .take(MIX_SIZE).shuffled(random).take(MIX_SIZE / 2)
            val new = capArtists(rank(family), 2).map { it.track }.take(MIX_SIZE - minOf(loved.size, MIX_SIZE / 2))
            val tracks = LibraryMix.spreadArtists(alternate(loved, new))
            if (tracks.size < 12) return@mapNotNull null
            val names = (heads.drop(1) + new.map { ImportMatch.artists(it.artist).firstOrNull() ?: it.artist }).distinctBy(::artistKey).take(3)
            HomeMix("mix:" + mainArtist(family.first().track), "Mix ${heads.first()}", names.joinToString(", "), tracks)
        }
        // Un artiste proposé par plusieurs titres de départ passe devant.
        val artists = seeds.flatMap { s -> s.found.artists.distinctBy { it.browseId } }
            .filter { it.browseId !in followed && artistKey(it.title) !in hiddenArtists && (weights[artistKey(it.title)] ?: 0.0) <= 0.0 }
            .groupBy { it.browseId }.values.sortedByDescending { it.size }.map { it.first() }.take(15)
        return Recommendations(now, seeds.map { it.track.id }, mixes, discover, if (artists.size >= 3) artists else emptyList())
    }

    /**
     * Interroge le catalogue pour chaque titre de départ, trois à la fois. YouTube refuse parfois une rafale : les titres
     * sans réponse sont redemandés après une pause, tant qu'il en manque plus de la moitié.
     */
    suspend fun exploreAll(ids: List<String>, explore: suspend (String) -> Explored?): Map<String, Explored> {
        val gate = Semaphore(3)
        val found = LinkedHashMap<String, Explored>()
        for (pause in RETRY_PAUSES_MS) {
            delay(pause)
            val missing = ids.filter { it !in found }
            coroutineScope { missing.map { id -> async { id to gate.withPermit { explore(id) } } }.awaitAll() }
                .forEach { (id, e) -> if (e != null && !e.isEmpty) found[id] = e }
            if (found.size * 2 >= ids.size) break
        }
        return found
    }

    private val RETRY_PAUSES_MS = listOf(0L, 3_000L, 12_000L)

    /** « Proche d'Angèle », « Proche de Justice ». */
    fun reason(artist: String): String = tr(R.string.similar_to, of(artist))

    /** « d'Angèle », « de Justice ». */
    fun of(artist: String): String {
        val first = Normalizer.normalize(artist.trim().take(1), Normalizer.Form.NFD).take(1).lowercase()
        return if (first.isNotEmpty() && first in "aeiou") tr(R.string.of_artist_vowel, artist) else tr(R.string.of_artist, artist)
    }

    /** Faut-il refaire la sélection ? Trop vieille, tirée de bien moins de goûts qu'on n'en connaît, ou la moitié a changé. */
    fun isStale(old: Recommendations?, seeds: List<String>, now: Long, ttlMs: Long): Boolean {
        if (old == null || old.isEmpty || now - old.savedAt !in 0 until ttlMs) return true
        if (seeds.size >= old.seeds.size * 2 || (old.seeds.size < 3 && seeds.size > old.seeds.size)) return true
        return old.seeds.count { it in seeds } * 2 < minOf(old.seeds.size, seeds.size)
    }

    /** « Ton mix » : la bibliothèque mélangée, avec une découverte tous les trois titres. */
    fun withDiscoveries(mix: List<Track>, new: List<Track>): List<Track> {
        val ids = mix.mapTo(HashSet()) { it.id }
        val fresh = ArrayDeque(new.filter { it.id !in ids })
        val out = ArrayList<Track>(mix.size + fresh.size)
        mix.forEachIndexed { i, t -> out += t; if (i % 2 == 1) fresh.removeFirstOrNull()?.let(out::add) }
        return if (mix.size < 4) out + fresh else out
    }
}

/** Dernières recommandations, affichées dès le lancement. */
class RecommendCache(private val file: File) {
    suspend fun read(): Recommendations? = withContext(Dispatchers.IO) {
        runCatching { if (file.isFile) Lenient.decodeFromString(Recommendations.serializer(), file.readText()) else null }.getOrNull()
    }

    suspend fun write(value: Recommendations) = withContext(Dispatchers.IO) { file.replaceWith(Lenient.encodeToString(Recommendations.serializer(), value)) }
}

/**
 * Ce que YouTube Music a répondu pour les derniers titres de départ : une nouvelle sélection se compose alors sans
 * attendre le réseau, au lancement comme en tirant l'accueil.
 */
class ExploreCache(private val file: File) {
    @Serializable
    data class Entry(val at: Long, val found: Explored)

    @Serializable
    private data class Stored(val entries: Map<String, Entry>)

    private var memory: Map<String, Entry>? = null

    suspend fun read(): Map<String, Entry> = memory ?: withContext(Dispatchers.IO) {
        runCatching { if (file.isFile) Lenient.decodeFromString(Stored.serializer(), file.readText()).entries else emptyMap() }.getOrDefault(emptyMap())
    }.also { memory = it }

    suspend fun add(found: Map<String, Explored>, now: Long) {
        if (found.isEmpty()) return
        val next = after(read(), found, now)
        memory = next
        withContext(Dispatchers.IO) { file.replaceWith(Lenient.encodeToString(Stored.serializer(), Stored(next))) }
    }

    companion object {
        const val KEEP = 12
        const val KEEP_MS = 7 * 24 * 3_600_000L

        fun after(old: Map<String, Entry>, found: Map<String, Explored>, now: Long): Map<String, Entry> =
            (old + found.mapValues { Entry(now, it.value) }).filterValues { now - it.at < KEEP_MS }
                .entries.sortedByDescending { it.value.at }.take(KEEP).associate { it.key to it.value }
    }
}

/** Dernières sorties et titres populaires des artistes suivis, affichés au lancement avant la réponse du réseau. */
class ArtistFeedCache(private val file: File) {
    @Serializable
    data class Stored(val popular: List<Track>, val releases: List<YtItem>)

    suspend fun read(): Stored? = withContext(Dispatchers.IO) {
        runCatching { if (file.isFile) Lenient.decodeFromString(Stored.serializer(), file.readText()) else null }.getOrNull()
    }

    suspend fun write(value: Stored) = withContext(Dispatchers.IO) { file.replaceWith(Lenient.encodeToString(Stored.serializer(), value)) }
}

/** Les titres déjà proposés, pour ne pas montrer les mêmes tous les jours. */
class ShownLog(private val file: File) {
    @Serializable
    private data class Stored(val shown: Map<String, Recommend.Shown>)

    suspend fun read(): Map<String, Recommend.Shown> = withContext(Dispatchers.IO) {
        runCatching { if (file.isFile) Lenient.decodeFromString(Stored.serializer(), file.readText()).shown else emptyMap() }.getOrDefault(emptyMap())
    }

    /** Une nouvelle sélection contient [ids] ; ce qui n'a pas été montré depuis longtemps est oublié. */
    suspend fun add(ids: List<String>, now: Long) {
        val next = after(read(), ids, now)
        withContext(Dispatchers.IO) { file.replaceWith(Lenient.encodeToString(Stored.serializer(), Stored(next))) }
    }

    companion object {
        fun after(old: Map<String, Recommend.Shown>, ids: List<String>, now: Long): Map<String, Recommend.Shown> {
            val kept = old.filterValues { now - it.at < Recommend.SHOWN_REST_MS }
            return kept + ids.associateWith { id ->
                kept[id]?.takeIf { now - it.at < Recommend.SHOWN_ONCE_MS } ?: Recommend.Shown((kept[id]?.times ?: 0) + 1, now)
            }
        }
    }
}

private val Lenient = Json { ignoreUnknownKeys = true }

/** Écrit à côté puis renomme : un fichier à moitié écrit n'est jamais relu. */
private fun File.replaceWith(text: String) {
    runCatching {
        parentFile?.mkdirs()
        val tmp = File(parentFile, "$name.tmp")
        tmp.writeText(text)
        tmp.renameTo(this)
    }
}
