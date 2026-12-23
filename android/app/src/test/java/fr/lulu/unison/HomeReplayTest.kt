package fr.lulu.unison

import fr.lulu.unison.library.ArtistFeedCache
import fr.lulu.unison.library.ExploreCache
import fr.lulu.unison.library.FavoriteRow
import fr.lulu.unison.library.HistoryRow
import fr.lulu.unison.library.HomeReplay
import fr.lulu.unison.library.PlayCount
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.library.Recommend.Seed
import fr.lulu.unison.library.Recommend.Shown
import fr.lulu.unison.library.Replay
import fr.lulu.unison.library.ShownLog
import fr.lulu.unison.library.TrackCols
import fr.lulu.unison.model.Track
import fr.lulu.unison.ui.screens.Greeting
import fr.lulu.unison.youtube.AlbumItem
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.Explored
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

class HomeReplayTest {
    init { FileTexts.french() }

    @get:Rule val folder = TemporaryFolder()
    private val day = 24 * 3_600_000L
    private val now = 400 * day

    private fun cols(id: String, artist: String, title: String = "Titre $id") = TrackCols(id, title, artist, "", "c$id", 0, false)
    private fun heard(id: String, artist: String = "A$id", plays: Int = 5, heat: Double = 3.0, ago: Int = 1, title: String = "Titre $id") =
        HistoryRow(cols(id, artist, title), now - ago * day, plays, heat, now - ago * day)
    private fun liked(id: String, artist: String = "A$id", ago: Int = 200) = FavoriteRow(cols(id, artist), now - ago * day)
    private fun count(id: String, plays: Int, ago: Int, artist: String = "A$id", days: Int = 2) = PlayCount(Track(id, "Titre $id", artist), plays, days, now - ago * day)
    private fun build(
        history: List<HistoryRow> = emptyList(), favorites: List<FavoriteRow> = emptyList(), counts: List<PlayCount> = emptyList(),
        hidden: Set<String> = emptySet(), hiddenArtists: Set<String> = emptySet(), seed: Int = 1,
        trusted: Set<String> = (history.map { it.track.toTrack() } + favorites.map { it.track.toTrack() } + counts.map { it.track }).flatMap(Recommend::artistKeys).toSet(),
    ) = HomeReplay.build(history, favorites, counts, trusted, hidden, hiddenArtists, now, seed)

    @Test fun whatYouPlayTheseDaysHottestFirst() {
        val rows = (1..5).map { heard("$it", heat = it.toDouble()) } + heard("once", plays = 1, heat = 1.0) + heard("cold", heat = 3.0, ago = 60)
        assertEquals(listOf("5", "4", "3", "2", "1"), build(rows).hot.map { it.id })
        // Trois titres ne font pas une rangée.
        assertTrue(build(rows.take(3)).hot.isEmpty())
    }

    @Test fun forgottenSongsComeBackButNotRecentOnes() {
        val counts = (1..4).map { count("old$it", 10, 60) } + count("recent", 50, 2) + count("rare", 2, 90) + count("oneDay", 9, 90, days = 1)
        val favorites = listOf(liked("never"), liked("new", ago = 3), liked("played"))
        val history = listOf(heard("played", plays = 1, heat = 0.1, ago = 5))
        assertEquals(setOf("old1", "old2", "old3", "old4", "never"), build(history, favorites, counts).missed.map { it.id }.toSet())
    }

    @Test fun aSongAppearsInOneRowOnly() {
        val rows = (1..8).map { heard("h$it", artist = "Angèle", heat = 9.0 - it) } + heard("clip", artist = "Angèle", title = "Titre h1 (Clip officiel)", heat = 1.0)
        val favorites = (1..8).map { liked("h$it", "Angèle") } + (1..30).map { liked("f$it", "Angèle") }
        val r = build(rows, favorites)
        val all = (r.hot + r.missed + r.loved + r.bestOf.flatMap { it.tracks })
        assertTrue(r.hot.isNotEmpty() && r.missed.isNotEmpty() && r.loved.isNotEmpty() && r.bestOf.isNotEmpty())
        assertEquals(all.size, all.map(Recommend::songKey).distinct().size)
    }

    @Test fun artistsYouPlayWithTheirFullName() {
        val rows = (1..5).map { heard("t$it", "Tyler, The Creator", heat = 0.4) } + (1..5).map { heard("j$it", if (it == 1) "Justice et Tame Impala" else "Justice", heat = 0.3) } + heard("x", "Une fois")
        val r = build(rows)
        assertEquals(listOf("Tyler, The Creator", "Justice"), r.artists.map { it.name })
        assertEquals(setOf("Tyler, The Creator", "Justice"), r.bestOf.map { it.name }.toSet())
    }

    @Test fun anArtistTriedOnceStaysOut() {
        // Un après-midi à essayer BLACKPINK, au milieu d'écoutes d'Orelsan.
        val rows = (1..6).map { heard("b$it", "BLACKPINK", plays = 3, heat = 4.0) } + (1..5).map { heard("o$it", "Orelsan") }
        val counts = (1..6).map { count("b$it", 3, 1, "BLACKPINK", days = 1) }
        val r = build(rows, counts = counts, trusted = setOf("orelsan"))
        assertEquals(listOf("Orelsan"), r.artists.map { it.name })
        assertTrue((r.hot + r.missed + r.loved + r.bestOf.flatMap { it.tracks }).all { it.artist == "Orelsan" })
        assertEquals(5, r.hot.size)
        // Un titre mis en favori suffit à lever le doute sur lui.
        assertTrue("b1" in build(rows, listOf(liked("b1", "BLACKPINK")), counts, trusted = setOf("orelsan", "blackpink")).hot.map { it.id })
    }

    @Test fun hiddenSongsAndArtistsStayAway() {
        val rows = (1..6).map { heard("$it") }
        assertEquals(listOf("1", "2", "3", "4"), build(rows, hidden = setOf("5"), hiddenArtists = setOf("a6")).hot.map { it.id }.sorted())
        assertEquals(Replay(), build())
    }

    @Test fun aNewVisitChangesTheChoiceButNotAChangeInTheLibrary() {
        val favorites = (1..80).map { liked("f$it", ago = 1) }
        val first = build(favorites = favorites, seed = 1).loved
        assertEquals(12, first.size)
        assertNotEquals(first, build(favorites = favorites, seed = 2).loved)
        val removed = first[3].id
        val after = build(favorites = favorites.filter { it.track.trackId != removed }, seed = 1).loved
        assertEquals(first.filter { it.id != removed }, after.take(11))
    }

    // --- Renouvellement des découvertes ---

    @Test fun pullingAgainShowsOtherSongsWithoutBurningThem() {
        val seed = Seed(Track("s", "S", "A"), "A", Explored(discovery = (1..6).map { Track("d$it", "Titre $it", "D$it") }))
        var shown = emptyMap<String, Shown>()
        fun pull() = Recommend.rank(listOf(seed), emptySet(), emptySet(), emptySet(), emptySet(), emptyMap(), shown, now).take(3).map { it.track.id }
            .also { shown = ShownLog.after(shown, it, now) }
        assertEquals(listOf("d1", "d2", "d3"), pull())
        assertEquals(listOf("d4", "d5", "d6"), pull())
        repeat(10) { assertEquals(3, pull().size) }
        assertTrue(shown.values.all { it.times == 1 })
        // Le lendemain, une nouvelle présentation compte.
        assertEquals(2, ShownLog.after(shown, listOf("d1"), now + day).getValue("d1").times)
    }

    @Test fun answersAreKeptAWeekAndSurviveARestart() = runBlocking {
        val file = folder.root.resolve("e.json")
        val found = Explored(radio = listOf(Track("a", "T", "A")), artists = listOf(ArtistItem("UC", "A", "", "")))
        ExploreCache(file).add(mapOf("s" to found), now)
        val again = ExploreCache(file)
        assertEquals(found, again.read().getValue("s").found)
        again.add(mapOf("u" to found), now + 8 * day)
        assertEquals(setOf("u"), ExploreCache(file).read().keys)
        val many = ExploreCache.after(emptyMap(), (1..30).associate { "$it" to found }, now)
        assertEquals(ExploreCache.KEEP, many.size)
        file.writeText("abîmé")
        assertTrue(ExploreCache(file).read().isEmpty())
    }

    @Test fun releasesSurviveARestart() = runBlocking {
        val cache = ArtistFeedCache(folder.root.resolve("a.json"))
        assertNull(cache.read())
        val value = ArtistFeedCache.Stored(listOf(Track("a", "T", "A")), listOf(AlbumItem("M", "Album", "Single • 2026", "")))
        cache.write(value)
        assertEquals(value, cache.read())
    }

    // --- Mot d'accueil ---

    @Test fun greetsByName() {
        val all = (0..23).flatMap { h -> (0..60).map { Greeting.pick("Lucas", h, Random(it), "Pixel 8") } }.toSet()
        assertTrue("Salut Lucas\u00A0!" in all)
        assertTrue(all.all { "Lucas" in it && "%s" !in it })
        assertTrue("Encore debout, Lucas\u00A0?" in all)
        val nameless = (0..23).flatMap { h -> (0..60).map { Greeting.pick("Pixel 8", h, Random(it), "Pixel 8") } }.toSet()
        assertTrue("Salut\u00A0!" in nameless && "On écoute quoi\u00A0?" in nameless)
        assertFalse(nameless.any { "Pixel" in it || "%s" in it || "," in it })
        assertEquals("Marie-Charlotte", Greeting.shortName("Marie-Charlotte Dupont", "x"))
    }
}
