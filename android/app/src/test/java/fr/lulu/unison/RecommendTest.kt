package fr.lulu.unison

import fr.lulu.unison.artists.RadioMix
import fr.lulu.unison.library.HistoryRow
import fr.lulu.unison.library.NowPlayingContext
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.library.Recommend.Seed
import fr.lulu.unison.library.Recommend.Shown
import fr.lulu.unison.library.Recommend.Taste
import fr.lulu.unison.library.Recommendations
import fr.lulu.unison.library.RecommendCache
import fr.lulu.unison.library.ShownLog
import fr.lulu.unison.library.TrackCols
import fr.lulu.unison.model.Track
import fr.lulu.unison.youtube.AlbumItem
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.Explored
import fr.lulu.unison.youtube.PlaylistItem
import fr.lulu.unison.youtube.SongItem
import fr.lulu.unison.youtube.YtParser
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import kotlin.random.Random

class RecommendTest {
    init { FileTexts.french() }

    @get:Rule val folder = TemporaryFolder()
    private val day = 24 * 3_600_000L
    private val now = 100 * day

    private fun t(id: String, artist: String, title: String = "Titre $id") = Track(id, title, artist, cover = "c$id")
    private fun row(id: String, artist: String, heat: Double) = HistoryRow(TrackCols(id, "Titre $id", artist, "", "", 0, false), now, 1, heat, now)
    private fun rank(
        vararg seeds: Seed, known: Set<String> = emptySet(), songs: Set<String> = emptySet(), hidden: Set<String> = emptySet(),
        hiddenArtists: Set<String> = emptySet(), weights: Map<String, Double> = emptyMap(), shown: Map<String, Shown> = emptyMap(), versions: Boolean = false,
    ) = Recommend.rank(seeds.toList(), known, songs, hidden, hiddenArtists, weights, shown, now, versions).map { it.track.id }

    @Test fun startsFromOneSongPerFavouriteArtist() {
        val rows = listOf(row("o1", "Orelsan", 3.0), row("o2", "Orelsan", 2.0), row("j", "Justice", 4.0), row("local:1", "Moi", 9.0), row("x", "Masqué", 9.0), row("h", "Angèle", 8.0))
        val tastes = Recommend.tastes(rows, favorites = setOf("o1"), hidden = setOf("h"), hiddenArtists = setOf(Recommend.artistKey("Masqué")), now = now)
        // Orelsan (3 × 1,5 + 2) passe devant Justice (4) ; ni fichier du téléphone, ni titre ou artiste masqué.
        assertEquals(listOf("o1", "j", "f"), Recommend.seeds(tastes, listOf(t("f", "Yoa"), t("again", "Justice"))).map { it.id })
    }

    @Test fun anArtistTriedOnceDoesNotShapeTheMixes() {
        // BLACKPINK essayé un seul jour, plus lourd que tout le reste ; les autres ont été réécoutés.
        val regulars = Recommend.regulars(listOf("BLACKPINK" to 5L, "BLACKPINK" to 5L, "Justice et Tame Impala" to 1L, "Justice" to 4L, "Yoa" to 1L, "Yoa" to 2L, "Orelsan" to 1L, "Orelsan" to 3L))
        assertEquals(setOf("Justice", "Yoa", "Orelsan").map(Recommend::artistKey).toSet(), regulars)
        val tastes = listOf(Taste(t("b", "BLACKPINK"), 6.0), Taste(t("j", "Justice"), 3.0), Taste(t("y", "Yoa"), 2.0), Taste(t("o", "Orelsan"), 1.0))
        fun starts(trusted: Set<String>) = Recommend.completeSeeds(Recommend.seeds(Recommend.sure(tastes, trusted), emptyList()), tastes).map { it.id }
        assertEquals(listOf("j", "y", "o"), starts(regulars))
        // Suivi, il compte.
        assertEquals(listOf("b", "j", "y", "o"), starts(regulars + Recommend.artistKey("BLACKPINK")))
        // Rien de sûr : on part de ce qu'on a, pour ne pas laisser l'accueil vide.
        assertEquals(listOf("b", "j", "y"), starts(emptySet()))
    }

    @Test fun severalOpinionsBeatOne() {
        val a = Seed(t("a", "A"), "A", Explored(radio = listOf(t("solo", "S")), discovery = listOf(t("both", "B"))))
        val b = Seed(t("b", "B2"), "B2", Explored(similar = listOf(t("both", "B"))))
        assertEquals(listOf("both", "solo"), rank(a, b))
    }

    @Test fun dropsWhatIsKnownHiddenOrAnotherVersion() {
        val seed = Seed(t("s", "A"), "A", Explored(discovery = listOf(
            t("known", "B"), t("clip-of-known", "C", "Connu"), t("hidden", "D"), t("banned", "E feat. Banni"),
            t("remix", "F", "Truc (Machin Remix)"), t("live", "G", "Live Forever"), t("ok", "H"),
        )))
        val songs = setOf(Recommend.songKey(t("z", "C", "Connu (Clip officiel)")))
        assertEquals(listOf("live", "ok"), rank(seed, known = setOf("known"), songs = songs, hidden = setOf("hidden"), hiddenArtists = setOf("banni")))
        assertTrue("remix" in rank(seed, versions = true))
    }

    @Test fun recognisesVersionsWithoutTouchingRealTitles() {
        for (title in listOf("Imagine ( MATT DAVE REMIX)", "NINAO (Clip officiel)", "Hatik - Prison pour mineurs (Clip Vidéo)", "Strangers (Spin Session)", "Creep - Live at Glastonbury", "Heureux (Acoustique)", "Song (Sped Up)"))
            assertTrue(title, Recommend.isVersion(title))
        for (title in listOf("Live Forever", "Cover Me Up", "Video Games", "Alive (It Feels Like)", "La Quête", "One Night/All Night", "Soleil (avec Stromae)"))
            assertFalse(title, Recommend.isVersion(title))
    }

    @Test fun aSongShownThreeTimesRestsForAMonth() {
        val seed = Seed(t("s", "A"), "A", Explored(discovery = listOf(t("x", "X"), t("y", "Y"))))
        assertEquals(listOf("y", "x"), rank(seed, shown = mapOf("x" to Shown(1, now - day))))
        assertEquals(listOf("y"), rank(seed, shown = mapOf("x" to Shown(3, now - day))))
        assertEquals(listOf("x", "y"), rank(seed, shown = mapOf("x" to Shown(3, now - 31 * day))))
        val log = ShownLog.after(mapOf("x" to Shown(2, now - day), "old" to Shown(2, now - 40 * day)), listOf("x", "n"), now)
        assertEquals(mapOf("x" to Shown(3, now), "n" to Shown(1, now)), log)
    }

    @Test fun anArtistYouPlayAllTheTimeIsNotADiscovery() {
        val seed = Seed(t("s", "A"), "A", Explored(discovery = listOf(t("fav", "A"), t("new", "N"))))
        assertEquals(listOf("new", "fav"), rank(seed, weights = mapOf("a" to 10.0)))
    }

    @Test fun differentTastesMakeDifferentMixes() {
        val rap = (1..20).map { t("r$it", "Rappeur $it") }
        val electro = (1..20).map { t("e$it", "Dj $it") }
        val seeds = listOf(
            Seed(t("s1", "Orelsan"), "Orelsan", Explored(radio = rap)),
            Seed(t("s2", "Justice"), "Justice", Explored(radio = electro)),
            Seed(t("s3", "Nekfeu"), "Nekfeu", Explored(radio = rap.drop(5))),
        )
        assertEquals(listOf(listOf("Orelsan", "Nekfeu"), listOf("Justice")), Recommend.families(seeds).map { f -> f.map { it.artist } })
        val tastes = listOf(Taste(t("s1", "Orelsan"), 5.0), Taste(t("s2", "Justice"), 4.0), Taste(t("s3", "Nekfeu"), 3.0))
        val got = Recommend.build(seeds, tastes, setOf("s1", "s2", "s3"), emptySet(), emptySet(), emptySet(), emptySet(), emptyMap(), now, Random(1))
        assertEquals(listOf("Mix Orelsan", "Mix Justice"), got.mixes.map { it.title })
        assertTrue(got.mixes[0].subtitle.startsWith("Nekfeu, "))
        assertTrue(got.mixes[0].tracks.map { it.id }.containsAll(listOf("s1", "s3")))
        assertTrue(got.mixes[1].tracks.none { it.id.startsWith("r") })
        // Les deux goûts se partagent « À découvrir ».
        assertTrue(got.discover.take(4).map { it.because }.containsAll(listOf("Orelsan", "Justice")))
        assertEquals(got.discover.size, got.discover.distinctBy { it.track.artist }.size)
    }

    @Test fun suggestedArtistsAreNewOnesFirstTheMostCited() {
        fun a(id: String) = ArtistItem("UC$id", "Artiste $id", "", "")
        val seeds = listOf(
            Seed(t("1", "A"), "A", Explored(artists = listOf(a("1"), a("2"), a("suivi")))),
            Seed(t("2", "B"), "B", Explored(artists = listOf(a("2"), a("3")))),
        )
        val got = Recommend.build(seeds, emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), setOf("UCsuivi"), emptyMap(), now)
        assertEquals(listOf("UC2", "UC1", "UC3"), got.artists.map { it.browseId })
    }

    @Test fun refreshesWhenOldOrWhenTastesMoved() {
        val old = Recommendations(now, listOf("a", "b", "c", "d"), artists = listOf(ArtistItem("UC", "A", "", "")))
        assertFalse(Recommend.isStale(old, listOf("a", "b", "x", "y"), now + 1, day))
        assertTrue(Recommend.isStale(old, listOf("a", "w", "x", "y"), now + 1, day))
        assertTrue(Recommend.isStale(old, listOf("a", "b", "c", "d"), now + 2 * day, day))
        // Premier lancement : un artiste choisi, puis d'autres.
        val first = old.copy(seeds = listOf("a"))
        assertFalse(Recommend.isStale(first, listOf("a"), now + 1, day))
        assertTrue(Recommend.isStale(first, listOf("a", "b"), now + 1, day))
        assertTrue(Recommend.isStale(null, listOf("a"), now, day))
    }

    @Test fun yourMixGetsOneDiscoveryEveryThreeSongs() {
        val mix = (1..6).map { t("m$it", "M") }
        assertEquals(listOf("m1", "m2", "n1", "m3", "m4", "n2", "m5", "m6"), Recommend.withDiscoveries(mix, listOf(t("n1", "N"), t("m3", "M"), t("n2", "N"))).map { it.id })
        assertEquals(mix, Recommend.withDiscoveries(mix, emptyList()))
    }

    @Test fun recommendationsSurviveARestart() = runBlocking {
        val cache = RecommendCache(folder.root.resolve("r.json"))
        assertNull(cache.read())
        val value = Recommend.build(listOf(Seed(t("s", "A"), "A", Explored(discovery = (1..20).map { t("d$it", "D$it") }))), emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet(), emptyMap(), now)
        assertTrue(value.discover.isNotEmpty())
        cache.write(value)
        assertEquals(value, cache.read())
    }

    @Test fun onlyTheTouchedSongOfAListWasPlayedAlone() = runBlocking {
        val file = folder.root.resolve("np.json")
        val ctx = NowPlayingContext(file)
        ctx.set(null, listOf("a", "b"), chosen = "b")
        for (c in listOf(ctx, NowPlayingContext(file))) {
            assertNull(c.contextOf("b"))
            assertEquals(PlayContext.Queue.key, c.contextOf("a")?.key)
            assertNull(c.contextOf("ajouté à la main"))
        }
        val playlist = PlayContext.playlist(1, "Soirée")
        ctx.set(playlist, listOf("a", "b"), chosen = "b")
        assertEquals(playlist, ctx.contextOf("b"))
        ctx.set(PlayContext.mark("mix", "Ton mix"), listOf("a"))
        assertTrue(ctx.contextOf("a")!!.isMark)
    }

    @Test fun recentReleasesOnly() {
        fun album(s: String) = AlbumItem("x", "X", s, "")
        val december = LocalDate.of(2026, 12, 22)
        assertTrue(RadioMix.isRecent(album("Single • 2026"), december))
        assertFalse(RadioMix.isRecent(album("Album • 2025"), december))
        assertTrue(RadioMix.isRecent(album("Album • 2025"), LocalDate.of(2026, 2, 1)))
        assertFalse(RadioMix.isRecent(album("Album"), december))
    }

    // --- Réponses de YouTube Music ---

    private fun json(name: String) = Json.parseToJsonElement(javaClass.getResource("/yt/$name.json")!!.readText())

    @Test fun radioVariantsAreFoundWhateverTheLanguage() {
        val variants = YtParser.radioVariants(json("next_radio"))
        assertTrue(variants.any { it.playlistId.startsWith(YtParser.DISCOVERY) && !it.params.isNullOrBlank() })
        assertTrue(variants.any { it.playlistId.startsWith(YtParser.DEEP_CUTS) })
        assertTrue(YtParser.radioVariants(Json.parseToJsonElement("{}")).isEmpty())
    }

    @Test fun relatedTabIsFoundInTheWatchPage() {
        val page = Json.parseToJsonElement(
            """{"contents":{"tabs":[{"tabRenderer":{"title":"À suivre"}},
              {"tabRenderer":{"title":"Paroles","endpoint":{"browseEndpoint":{"browseId":"MPLYt_x"}}}},
              {"tabRenderer":{"title":"Similaires","endpoint":{"browseEndpoint":{"browseId":"MPTRt_x"}}}}]}}""",
        )
        assertEquals("MPTRt_x", YtParser.relatedId(page))
        assertNull(YtParser.relatedId(Json.parseToJsonElement("{}")))
    }

    @Test fun realRelatedPageGivesSongsAndArtists() {
        val sections = YtParser.sections(json("related")).filter { it.items.isNotEmpty() }
        assertTrue(sections.any { s -> s.items.size >= 5 && s.items.all { it is PlaylistItem } })
        assertEquals(sections.first().items.map { (it as SongItem).track }, YtParser.similarSongs(sections))
        assertTrue(YtParser.similarSongs(sections).size >= 10)
        assertTrue(YtParser.similarArtists(sections).size >= 5)
    }

    @Test
    fun reasonElidesBeforeAVowel() {
        assertEquals("Proche d'Angèle", Recommend.reason("Angèle"))
        assertEquals("Proche d'Étienne Daho", Recommend.reason("Étienne Daho"))
        assertEquals("Proche de Justice", Recommend.reason("Justice"))
        assertEquals("Proche de 50 Cent", Recommend.reason("50 Cent"))
    }
}
