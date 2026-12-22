package fr.lulu.unison.library

import fr.lulu.unison.model.Track
import kotlin.math.ln
import kotlin.random.Random

/** Un titre du journal des écoutes : combien de fois et combien de jours on l'a écouté depuis toujours, et la dernière fois. */
data class PlayCount(val track: Track, val plays: Int, val days: Int, val lastAt: Long)

/** Un artiste qu'on écoute, reconnu par un de ses titres : l'historique ne connaît que son nom. */
data class HeardArtist(val name: String, val track: Track)

/** Les titres d'un artiste qu'on connaît déjà bien. */
data class ArtistReplay(val name: String, val tracks: List<Track>)

/** Ce que l'accueil propose de réécouter. Un titre ne figure que dans une seule rangée. */
data class Replay(
    /** Les titres qu'on écoute le plus ces jours-ci. */
    val hot: List<Track> = emptyList(),
    /** Des titres beaucoup écoutés ou mis en favori, mais plus depuis des semaines. */
    val missed: List<Track> = emptyList(),
    val loved: List<Track> = emptyList(),
    val bestOf: List<ArtistReplay> = emptyList(),
    val artists: List<HeardArtist> = emptyList(),
)

/** Choix des rangées de réécoute, à partir du téléphone seul : immédiat, et valable hors ligne. */
object HomeReplay {
    private const val DAY = 24 * 3_600_000L
    const val MISSED_AFTER_MS = 21 * DAY
    /** Nombre de titres en dessous duquel une rangée ne vaut pas la peine. */
    const val MIN_ROW = 4
    private const val ROW = 12
    private const val FAVORITE_PLAYS = 3

    /**
     * [trusted] : les artistes qu'on aime à coup sûr. Un artiste essayé une fois, même pour plusieurs titres, n'a
     * pas sa place ici ; « Réécouter » suffit à le retrouver.
     *
     * [seed] fait varier le choix d'une visite à l'autre. Un même [seed] redonne le même ordre, même si la
     * bibliothèque a un peu changé entre-temps : rien ne bouge sous le doigt.
     */
    fun build(
        history: List<HistoryRow>,
        favorites: List<FavoriteRow>,
        counts: List<PlayCount>,
        trusted: Set<String>,
        hidden: Set<String>,
        hiddenArtists: Set<String>,
        now: Long,
        seed: Int,
    ): Replay {
        fun wanted(t: Track) = t.id !in hidden && !Recommend.isHiddenArtist(t, hiddenArtists)
        fun sure(t: Track) = Recommend.artistKeys(t).any { it in trusted }
        fun luck(id: String) = Random(seed * 31 + id.hashCode()).nextDouble()
        val used = HashSet<String>()
        // Le clip et l'album d'un même morceau ne font qu'un.
        fun List<Track>.unused(max: Int): List<Track> =
            distinctBy(Recommend::songKey).filter { Recommend.songKey(it) !in used }.take(max)
        fun keep(row: List<Track>): List<Track> =
            if (row.size < MIN_ROW) emptyList() else row.onEach { used += Recommend.songKey(it) }

        val rows = history.filter { wanted(it.track.toTrack()) }
        val liked = favorites.filter { wanted(it.track.toTrack()) }
        val plays = counts.filter { wanted(it.track) }.associateBy { it.track.id }
        val likedIds = liked.mapTo(HashSet()) { it.track.trackId }

        val hot = keep(
            rows.filter { it.track.trackId in likedIds || (it.plays >= 2 && sure(it.track.toTrack())) }
                .map { it.track.toTrack() to Frecency.at(it.heat, it.heatAt, now) * if (it.track.trackId in likedIds) 1.5 else 1.0 }
                .filter { it.second >= 0.5 }.sortedByDescending { it.second }.map { it.first }.unused(ROW),
        )

        val lastAt = HashMap<String, Long>()
        for (r in rows) lastAt[r.track.trackId] = r.playedAt
        for (p in plays.values) lastAt[p.track.id] = maxOf(lastAt[p.track.id] ?: 0, p.lastAt)
        // Un favori jamais écouté compte depuis le jour où on l'a ajouté.
        val old = (liked.map { Triple(it.track.toTrack(), (plays[it.track.trackId]?.plays ?: 0) + FAVORITE_PLAYS, lastAt[it.track.trackId] ?: it.addedAt) } +
            plays.values.filter { it.track.id !in likedIds && it.plays >= FAVORITE_PLAYS && it.days >= 2 }.map { Triple(it.track, it.plays, lastAt.getValue(it.track.id)) })
            .filter { now - it.third > MISSED_AFTER_MS }
        val missed = keep(old.sortedByDescending { ln(1.0 + it.second) * (0.4 + luck(it.first.id)) }.map { it.first }.unused(ROW))

        // Les artistes qu'on écoute : ces jours-ci d'abord, puis ceux de toujours.
        val names = (rows.map { it.track.artist } + liked.map { it.track.artist } + plays.values.map { it.track.artist }).toSet()
        class Heard(val first: Track) {
            val name by lazy { Recommend.displayArtist(first, names) }
            var score = 0.0
            val tracks = LinkedHashMap<String, Pair<Track, Double>>()
        }
        val heard = HashMap<String, Heard>()
        fun hear(t: Track, points: Double) {
            val key = Recommend.mainArtist(t)
            if (key !in trusted) return
            val h = heard.getOrPut(key) { Heard(t) }
            h.score += points
            val song = Recommend.songKey(t)
            h.tracks[song] = (h.tracks[song]?.first ?: t) to (h.tracks[song]?.second ?: 0.0) + points
        }
        for (r in rows) hear(r.track.toTrack(), Frecency.at(r.heat, r.heatAt, now))
        for (p in plays.values) hear(p.track, ln(1.0 + p.plays) * 0.5)
        for (f in liked) hear(f.track.toTrack(), 0.5)
        val ranked = heard.values.sortedByDescending { it.score }

        val bestOf = ranked.take(12).filter { it.tracks.size >= MIN_ROW }.take(5).sortedByDescending { luck(it.name) }.mapNotNull { h ->
            val row = keep(h.tracks.values.sortedByDescending { it.second }.map { it.first }.unused(ROW))
            if (row.isEmpty()) null else ArtistReplay(h.name, row)
        }.take(2)

        val loved = keep(liked.map { it.track.toTrack() }.sortedByDescending { luck(it.id) }.unused(ROW))
        val artists = ranked.filter { it.tracks.size >= 2 }.take(15).map { h -> HeardArtist(h.name, h.tracks.values.maxBy { it.second }.first) }
        return Replay(hot, missed, loved, bestOf, artists)
    }
}
