package fr.lulu.unison.library

import androidx.annotation.StringRes
import fr.lulu.unison.R
import fr.lulu.unison.model.Track
import fr.lulu.unison.wrapped.WrappedLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Playlists qui se composent toutes seules, d'après ce qu'on écoute. [id] sert de route et de clé : il ne change jamais. */
enum class SmartPlaylist(val id: String, @param:StringRes val title: Int, @param:StringRes val detail: Int) {
    Month("month", R.string.smart_month, R.string.smart_month_detail),
    Forgotten("forgotten", R.string.smart_forgotten, R.string.smart_forgotten_detail),
    Discoveries("discoveries", R.string.smart_discoveries, R.string.smart_discoveries_detail),
    Classics("classics", R.string.smart_classics, R.string.smart_classics_detail),
    Night("night", R.string.smart_night, R.string.smart_night_detail),
    Unplayed("unplayed", R.string.smart_unplayed, R.string.smart_unplayed_detail),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** Une écoute datée. */
data class Play(val track: Track, val at: Long)

/** Première et dernière écoute d'un titre, et leur nombre. */
data class Heard(val trackId: String, val firstAt: Long, val lastAt: Long, val plays: Int)

/** Choix des titres de chaque playlist, à partir du téléphone seul : sans réseau ni base, pour être testé. */
object SmartPlaylists {
    private const val DAY = 24 * 3_600_000L
    /** « Ces 30 derniers jours », et l'âge à partir duquel un favori est oublié. */
    const val MONTH_MS = 30 * DAY
    /** Ce que regarde « Tard le soir » : assez long pour avoir de la matière, assez court pour rester actuel. */
    const val NIGHT_WINDOW_MS = 180 * DAY
    /** Au tout début du journal, chaque titre semble nouveau : on n'appelle « découverte » que ce qui vient après. */
    const val SETTLING_MS = 7 * DAY
    /** En dessous, ce n'est pas encore une playlist. */
    const val MIN_TRACKS = 4
    const val MAX_TRACKS = 50

    data class Input(
        /** Écoutes des [NIGHT_WINDOW_MS] derniers jours. */
        val recent: List<Play> = emptyList(),
        /** Tous les titres écoutés un jour. */
        val heard: List<Heard> = emptyList(),
        /** Les plus écoutés depuis toujours. */
        val counts: List<PlayCount> = emptyList(),
        val favorites: List<FavoriteRow> = emptyList(),
        /** Titres des playlists, les derniers ajoutés d'abord. */
        val playlisted: List<Track> = emptyList(),
        val history: List<HistoryRow> = emptyList(),
        val hidden: Set<String> = emptySet(),
        val hiddenArtists: Set<String> = emptySet(),
    )

    /** Les playlists qui ont assez de titres, dans leur ordre d'affichage. */
    fun build(input: Input, now: Long, zone: ZoneId): Map<SmartPlaylist, List<Track>> {
        val heard = input.heard.associateBy { it.trackId }
        // L'historique connaît des écoutes d'avant le journal.
        val lastAt = HashMap<String, Long>()
        input.heard.forEach { lastAt[it.trackId] = it.lastAt }
        input.history.forEach { lastAt[it.track.trackId] = maxOf(lastAt[it.track.trackId] ?: 0, it.playedAt) }
        val month = input.recent.filter { it.at >= now - MONTH_MS }

        val discoveredSince = maxOf(now - MONTH_MS, (input.heard.minOfOrNull { it.firstAt } ?: now) + SETTLING_MS)
        val found = LinkedHashMap<SmartPlaylist, List<Track>>()
        for (kind in SmartPlaylist.entries) {
            val tracks = when (kind) {
                SmartPlaylist.Month -> ranked(month)
                SmartPlaylist.Forgotten -> input.favorites
                    .filter { f -> lastAt[f.track.trackId].let { it != null && now - it > MONTH_MS } }
                    .sortedWith(compareByDescending<FavoriteRow> { heard[it.track.trackId]?.plays ?: 0 }.thenBy { lastAt[it.track.trackId] })
                    .map { it.track.toTrack() }
                SmartPlaylist.Discoveries -> ranked(month.filter { (heard[it.track.id]?.firstAt ?: 0) >= discoveredSince })
                // Revenir un autre jour en dit plus que d'écouter en boucle le même soir.
                SmartPlaylist.Classics -> input.counts.filter { it.days >= 3 }
                    .sortedWith(compareByDescending<PlayCount> { it.plays }.thenByDescending { it.lastAt }).map { it.track }
                SmartPlaylist.Night -> ranked(input.recent.filter { isNight(it.at, zone) })
                SmartPlaylist.Unplayed -> (input.favorites.sortedByDescending { it.addedAt }.map { it.track.toTrack() } + input.playlisted)
                    .filter { it.id !in lastAt }
            }
            val kept = tracks.filter { it.id !in input.hidden && !Recommend.isHiddenArtist(it, input.hiddenArtists) }
                // Le clip et l'album d'un même morceau ne font qu'un.
                .distinctBy(Recommend::songKey).take(MAX_TRACKS)
            if (kept.size >= MIN_TRACKS) found[kind] = kept
        }
        return found
    }

    /** Titres écoutés au moins deux fois, les plus écoutés d'abord, puis les plus récents. */
    private fun ranked(plays: List<Play>): List<Track> = plays.groupBy { it.track.id }.values
        .filter { it.size >= 2 }
        .map { rows -> rows.maxBy { it.at } to rows.size }
        .sortedWith(compareByDescending<Pair<Play, Int>> { it.second }.thenByDescending { it.first.at })
        .map { it.first.track }

    /** Entre 22 h et 5 h, à l'heure d'ici. */
    private fun isNight(at: Long, zone: ZoneId): Boolean = Instant.ofEpochMilli(at).atZone(zone).hour.let { it >= 22 || it < 5 }
}

/** Les playlists intelligentes de la bibliothèque, pour l'app et les widgets. */
class SmartPlaylistStore(
    private val library: Library,
    private val log: WrappedLog,
    private val hidden: StateFlow<Set<String>>,
    private val hiddenArtists: StateFlow<Set<String>>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val stale = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Relit les listes : les jours passent, même sans nouvelle écoute. */
    fun refresh() { stale.tryEmit(Unit) }

    /** Recomposées quand une écoute, un favori ou une playlist change. */
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val lists: Flow<Map<SmartPlaylist, List<Track>>> =
        merge(combine(library.favoriteIds, library.playlists, log.firstPlay, hidden, hiddenArtists) { _, _, _, _, _ -> }, stale)
            .debounce(SETTLE_MS)
            .onStart { emit(Unit) }
            .mapLatest { load() }
            .distinctUntilChanged()

    suspend fun load(): Map<SmartPlaylist, List<Track>> = withContext(Dispatchers.Default) {
        val t = now()
        SmartPlaylists.build(
            SmartPlaylists.Input(
                recent = log.playsSince(t - SmartPlaylists.NIGHT_WINDOW_MS),
                heard = log.heard(),
                counts = log.counts(),
                favorites = library.favoriteRows(),
                playlisted = library.playlistedTracks(),
                history = library.historyRowsNow(),
                hidden = hidden.value,
                hiddenArtists = hiddenArtists.value,
            ),
            t, log.zone(),
        )
    }

    private companion object {
        const val SETTLE_MS = 500L
    }
}
