package fr.lulu.unison.playback

import fr.lulu.unison.library.Recommend
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.Track
import kotlin.random.Random

/**
 * Ce que la radio automatique doit prolonger : ce qu'on a choisi d'écouter (mix, album, playlist), et non le seul
 * dernier titre. Les titres que la radio a ajoutés ne comptent pas : de proche en proche, elle finirait ailleurs.
 */
object RadioTheme {
    /** Titres de départ interrogés pour une suite. */
    const val SEEDS = 5
    /** Avec moins d'artistes choisis que ça, des titres de la radio complètent, pour ne pas tourner en rond. */
    private const val MIN_ARTISTS = 3
    private const val PER_ARTIST = 3

    /** [chosen] donne le style ; [heard], des titres ajoutés par la radio, ne sert que s'il s'en approche. */
    class Start(val chosen: List<Track>, val heard: List<Track>)

    /** Un titre par artiste : les deux artistes les plus présents, puis d'autres au hasard. */
    fun start(s: SessionSnapshot, random: Random = Random.Default): Start {
        val items = s.round + listOfNotNull(s.anchor.item) + s.queue
        val (auto, chosen) = items.partition { it.addedBy == QueueItem.AUTO }
        val artists = (chosen.ifEmpty { items.takeLast(1) }).map { it.track }.groupBy(::artist).values.sortedByDescending { it.size }
        val picked = (artists.take(2) + artists.drop(2).shuffled(random)).take(SEEDS).map { it.random(random) }
        val names = picked.map(::artist).toSet()
        val heard = if (chosen.isEmpty() || picked.size >= MIN_ARTISTS) emptyList()
        else auto.takeLast(20).map { it.track }.filter { artist(it) !in names }.distinctBy(::artist).shuffled(random).take(MIN_ARTISTS - picked.size)
        return Start(picked, heard)
    }

    /**
     * Écarte les intrus : quand la plupart des titres choisis se ressemblent, on ne garde que ceux-là. Une file
     * vraiment variée garde tout.
     */
    fun coherent(chosen: List<Recommend.Seed>, heard: List<Recommend.Seed>): List<Recommend.Seed> {
        val main = Recommend.families(chosen + heard, Int.MAX_VALUE).maxByOrNull { f -> f.count { it in chosen } } ?: return emptyList()
        return if (main.count { it in chosen } * 2 > chosen.size) main else chosen
    }

    /** La suite : les titres que plusieurs radios proposent d'abord, sans qu'un artiste prenne toute la place. */
    fun merge(seeds: List<Recommend.Seed>): List<Track> {
        if (seeds.size == 1) return seeds.single().found.radio
        val score = HashMap<String, Double>()
        val tracks = LinkedHashMap<String, Track>()
        for (seed in seeds) seed.found.radio.distinctBy(Recommend::songKey).forEachIndexed { i, t ->
            val key = Recommend.songKey(t)
            tracks.putIfAbsent(key, t)
            score[key] = (score[key] ?: 0.0) + 1 / (1 + i * 0.05)
        }
        val count = HashMap<String, Int>()
        return tracks.entries.sortedByDescending { score.getValue(it.key) }.map { it.value }
            .filter { count.merge(artist(it), 1, Int::plus)!! <= PER_ARTIST }
    }

    /** Un titre sans artiste connu ne se regroupe avec aucun autre. */
    private fun artist(t: Track) = Recommend.mainArtist(t).ifEmpty { t.id }
}
