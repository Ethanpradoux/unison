package fr.lulu.unison.youtube

import androidx.annotation.StringRes
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

enum class SearchFilter(@param:StringRes val label: Int, internal val params: String) {
    SONGS(R.string.tracks, "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"),
    ALBUMS(R.string.albums, "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D"),
    ARTISTS(R.string.artists, "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D"),
    PLAYLISTS(R.string.playlists, "EgeKAQQoAEABagoQAxAEEAoQCRAF"),
}

/** Ce que YouTube Music propose autour d'un titre, avis par avis (voir [fr.lulu.unison.library.Recommend]). */
@kotlinx.serialization.Serializable
data class Explored(
    /** La radio ordinaire : un titre sur quatre y est du même artiste. */
    val radio: List<Track> = emptyList(),
    /** Ses variantes « Découverte » et « Trésors cachés ». */
    val discovery: List<Track> = emptyList(),
    val deepCuts: List<Track> = emptyList(),
    /** Titres et artistes de la page « Similaires ». */
    val similar: List<Track> = emptyList(),
    val artists: List<ArtistItem> = emptyList(),
) {
    val isEmpty: Boolean get() = radio.isEmpty() && similar.isEmpty()
}

/** Le catalogue vu par l'application. */
interface MusicCatalog {
    suspend fun search(query: String, filter: SearchFilter): List<YtItem>
    suspend fun suggestions(input: String): List<String>
    suspend fun home(): List<Section>
    /** Une playlist longue arrive par morceaux : [CollectionPage.continuation] se demande avec [more]. */
    suspend fun collection(browseId: String): CollectionPage
    suspend fun more(continuation: String): ItemsPage = ItemsPage(emptyList(), null)
    suspend fun artist(browseId: String): ArtistPage
    suspend fun browse(browseId: String, params: String?): List<Section>
    /** Titres proches de [videoId], pour prolonger la file. */
    suspend fun radio(videoId: String): List<Track>
    /** Un titre seul à partir de son identifiant (lien partagé). */
    suspend fun track(videoId: String): Track?
    /** Tous les avis de YouTube Music sur ce qui ressemble à [videoId]. */
    suspend fun explore(videoId: String): Explored = Explored(radio = radio(videoId))
    /** Les artistes en tête des classements de chaque pays de [countries] ; un classement illisible reste vide. */
    suspend fun chartArtists(countries: List<String>): List<List<ArtistItem>> = countries.map { emptyList() }
}

/** La page complétée par sa suite [next]. */
fun CollectionPage.plus(next: ItemsPage): CollectionPage = copy(
    tracks = tracks + next.items.filterIsInstance<SongItem>().map { it.track }.map { if (it.cover.isBlank()) it.copy(cover = thumbnail) else it },
    // Une suite vide ou qui renvoie à elle-même ne mène nulle part.
    continuation = next.continuation?.takeIf { it != continuation && next.items.isNotEmpty() },
)

/** Tous les titres d'une playlist, quelle que soit sa longueur. Un morceau qui manque fait échouer l'ensemble. */
suspend fun MusicCatalog.fullCollection(browseId: String): CollectionPage {
    var page = collection(browseId)
    repeat(MAX_PAGES) {
        page = page.plus(more(page.continuation ?: return page))
    }
    return page
}

/** Garde-fou : 20 000 titres. */
const val MAX_PAGES = 200

/** La session YouTube manque ou n'est plus valable. */
class YouTubeSignedOutException : Exception(tr(R.string.your_youtube_session_is_no_longer_valid))

/**
 * Catalogue YouTube Music. Le JSON est déjà décodé hors du fil principal ; sa lecture par [YtParser] (des
 * centaines de titres pour une grosse playlist) l'est aussi, pour ne pas saccader l'écran qui attend la page.
 *
 * Avec [signedIn], les pages sont lues avec le compte de l'utilisateur : seulement pour importer ses playlists.
 */
class YouTubeCatalog(private val yt: YouTubeEngine, private val signedIn: Boolean = false) : MusicCatalog {
    private suspend fun <T> parse(block: () -> T): T = withContext(Dispatchers.Default) { block() }

    override suspend fun search(query: String, filter: SearchFilter): List<YtItem> =
        yt.searchRaw(query, filter.params).let { parse { YtParser.searchItems(it) } }

    override suspend fun suggestions(input: String): List<String> = yt.suggestionsRaw(input).let { parse { YtParser.suggestions(it) } }

    override suspend fun home(): List<Section> = coroutineScope {
        // Les classements ne dépendent pas de l'accueil : on les demande en même temps.
        val charts = async {
            runCatching { yt.browseRaw("FEmusic_charts").let { parse { YtParser.sections(it) } }.filter { it.items.isNotEmpty() && it.title.isNotBlank() } }
                .getOrDefault(emptyList())
        }
        val out = mutableListOf<Section>()
        var page = yt.browseRaw("FEmusic_home").let { parse { YtParser.sectionsPage(it) } }
        out += page.sections
        // L'accueil arrive par morceaux : deux suites suffisent à le remplir.
        repeat(2) {
            val next = page.continuation ?: return@repeat
            page = runCatching { yt.browseContinuationRaw(next).let { parse { YtParser.sectionsPage(it) } } }.getOrNull() ?: return@repeat
            out += page.sections
        }
        out += charts.await()
        out.filter { it.title.isNotBlank() }.distinctBy { it.title }
    }

    override suspend fun collection(browseId: String): CollectionPage =
        yt.browseRaw(browseId, signedIn = signedIn).let { parse { YtParser.collection(it, browseId) } }

    override suspend fun more(continuation: String): ItemsPage =
        yt.browseContinuationRaw(continuation, signedIn).let { parse { YtParser.itemsPage(it) } }

    /** Les playlists du compte connecté, créées ou enregistrées. */
    suspend fun libraryPlaylists(): List<PlaylistItem> {
        var page = yt.browseRaw("FEmusic_liked_playlists", signedIn = true).let { parse { YtParser.library(it) } } ?: throw YouTubeSignedOutException()
        val out = page.items.toMutableList()
        repeat(MAX_PAGES) {
            val next = page.continuation ?: return@repeat
            page = more(next).let { if (it.items.isEmpty() || it.continuation == next) it.copy(continuation = null) else it }
            out += page.items
        }
        return out.filterIsInstance<PlaylistItem>().distinctBy { it.browseId }
    }

    override suspend fun artist(browseId: String): ArtistPage = yt.browseRaw(browseId).let { parse { YtParser.artist(it) } }

    override suspend fun browse(browseId: String, params: String?): List<Section> =
        yt.browseRaw(browseId, params).let { parse { YtParser.sections(it) } }.filter { it.items.isNotEmpty() }

    override suspend fun radio(videoId: String): List<Track> = yt.nextRaw(videoId, "RDAMVM$videoId").let { parse { YtParser.radio(it, videoId) } }

    override suspend fun explore(videoId: String): Explored = coroutineScope {
        val page = yt.nextRaw(videoId, "RDAMVM$videoId")
        val variants = parse { YtParser.radioVariants(page) }
        // Un avis qui manque n'empêche pas de se servir des autres.
        fun variant(prefix: String) = async {
            val v = variants.firstOrNull { it.playlistId.startsWith(prefix) } ?: return@async emptyList()
            attempt { yt.nextRaw(videoId, v.playlistId, v.params).let { parse { YtParser.radio(it, videoId) } } }.orEmpty()
        }
        val discovery = variant(YtParser.DISCOVERY)
        val deepCuts = variant(YtParser.DEEP_CUTS)
        val related = async { parse { YtParser.relatedId(page) }?.let { id -> attempt { browse(id, null) } }.orEmpty() }
        val sections = related.await()
        Explored(
            radio = parse { YtParser.radio(page, videoId) },
            discovery = discovery.await(),
            deepCuts = deepCuts.await(),
            similar = YtParser.similarSongs(sections).filter { it.id != videoId },
            artists = YtParser.similarArtists(sections),
        )
    }

    override suspend fun chartArtists(countries: List<String>): List<List<ArtistItem>> = coroutineScope {
        countries.map { country ->
            async { attempt { yt.chartsRaw(country).let { parse { YtParser.sections(it) } } }.orEmpty().flatMap { it.items }.filterIsInstance<ArtistItem>().distinctBy { it.browseId } }
        }.awaitAll()
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    override suspend fun track(videoId: String): Track? =
        yt.nextRaw(videoId).let { parse { YtParser.seed(it, videoId) } }
}
