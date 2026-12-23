package fr.lulu.unison

import fr.lulu.unison.importer.DeezerLists
import fr.lulu.unison.importer.ImportEntry
import fr.lulu.unison.importer.ImportException
import fr.lulu.unison.importer.ImportLink
import fr.lulu.unison.importer.ImportTarget
import fr.lulu.unison.importer.LibraryCsv
import fr.lulu.unison.importer.RemoteList
import fr.lulu.unison.importer.uniqueNames
import fr.lulu.unison.model.Track
import fr.lulu.unison.youtube.AlbumItem
import fr.lulu.unison.youtube.CollectionPage
import fr.lulu.unison.youtube.ItemsPage
import fr.lulu.unison.youtube.MusicCatalog
import fr.lulu.unison.youtube.PlaylistItem
import fr.lulu.unison.youtube.SearchFilter
import fr.lulu.unison.youtube.Section
import fr.lulu.unison.youtube.SongItem
import fr.lulu.unison.youtube.YtItem
import fr.lulu.unison.youtube.YtParser
import fr.lulu.unison.youtube.fullCollection
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ImportLinkTest {
    init { FileTexts.french() }

    @Test fun recognisesPlaylistLinks() {
        assertEquals(ImportLink.YouTubePlaylist("PLab_c-1"), ImportLink.parse("Regarde https://music.youtube.com/playlist?list=PLab_c-1&si=x"))
        assertEquals(ImportLink.YouTubePlaylist("PL12"), ImportLink.parse("https://www.youtube.com/watch?v=khnokW3Mw24&list=PL12"))
        assertEquals(ImportLink.DeezerPlaylist(908622995), ImportLink.parse("https://www.deezer.com/fr/playlist/908622995?utm_source=deezer"))
        assertEquals(ImportLink.DeezerPlaylist(12), ImportLink.parse("deezer.com/playlist/12"))
        assertEquals(ImportLink.DeezerProfile(2529), ImportLink.parse("https://www.deezer.com/fr/profile/2529/loved"))
        assertEquals(ImportLink.DeezerShort("https://link.deezer.com/s/30abC"), ImportLink.parse("Écoute https://link.deezer.com/s/30abC sur Deezer"))
    }

    @Test fun ignoresTheRest() {
        assertNull(ImportLink.parse("https://www.deezer.com/track/3135556"))
        assertNull(ImportLink.parse("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(ImportLink.parse("https://notdeezer.com/playlist/12"))
        assertNull(ImportLink.parse("https://music.youtube.com/watch?v=khnokW3Mw24"))
        assertNull(ImportLink.parse("bonjour"))
    }

    @Test fun sameNamesStayApart() {
        assertEquals(listOf("Été", "Été (2)", "Import", "Été (3)"), uniqueNames(listOf("Été", " Été ", "", "Été")))
        val long = uniqueNames(listOf("a".repeat(80), "a".repeat(80)))
        assertTrue(long.all { it.length <= 60 } && long[0] != long[1])
    }

    /** Un import par lien est gardé au format CSV pour être repris : rien ne doit se perdre au passage. */
    @Test fun csvRoundTrip() {
        val songs = listOf(
            ImportEntry.Song(1, "Il dit \"oui\", encore", "A, B & C", "Album\nsur deux lignes", 229_000, ImportTarget.Playlist("Été; soir")),
            ImportEntry.Song(2, "Intro", "The xx", "", 5_000, ImportTarget.Favorites),
        )
        assertEquals(songs, LibraryCsv.plan(LibraryCsv.write(songs)).songs)
    }
}

class DeezerListsTest {
    init { FileTexts.french() }

    private fun withServer(vararg bodies: String, block: suspend (DeezerLists, MockWebServer) -> Unit) = MockWebServer().use { server ->
        bodies.forEach { server.enqueue(MockResponse(body = it)) }
        server.start()
        runBlocking { block(DeezerLists(OkHttpClient(), server.url("/"), retryDelayMs = 1), server) }
    }

    private fun track(n: Int) = """{"id":$n,"title":"Titre $n","duration":200,"artist":{"name":"Artiste"},"album":{"title":"Album"}}"""
    private val list = RemoteList("7", "Été", "", "")

    @Test fun readsEveryPage() = withServer(
        """{"data":[${track(1)},${track(2)}],"total":3}""", """{"data":[${track(3)}],"total":3}""",
    ) { deezer, server ->
        val songs = deezer.songs(list, ImportTarget.Playlist("Été"), firstLine = 10)
        assertEquals(listOf("Titre 1", "Titre 2", "Titre 3"), songs.map { it.title })
        assertEquals(ImportEntry.Song(10, "Titre 1", "Artiste", "Album", 200_000, ImportTarget.Playlist("Été")), songs[0])
        assertEquals("0", server.takeRequest().url.queryParameter("index"))
        assertEquals("2", server.takeRequest().url.queryParameter("index"))
    }

    @Test fun profilePutsLikedFirstAndDropsEmptyLists() = withServer(
        """{"id":5,"name":"Léa"}""",
        """{"data":[{"id":1,"title":"Vide","nb_tracks":0},{"id":2,"title":"Été","nb_tracks":1,"picture_medium":null},{"id":3,"title":"Loved","nb_tracks":9,"is_loved_track":true}],"total":3}""",
    ) { deezer, _ ->
        val (name, lists) = deezer.profile(5)
        assertEquals("Léa", name)
        assertEquals(listOf("3" to true, "2" to false), lists.map { it.id to it.liked })
        assertEquals("1 titre", lists[1].detail)
    }

    @Test fun waitsWhenDeezerIsBusy() = withServer(
        """{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}""", """{"id":7,"title":"Été","nb_tracks":12}""",
    ) { deezer, _ -> assertEquals("12 titres", deezer.playlist(7).detail) }

    @Test fun explainsPrivateLists() = withServer("""{"error":{"type":"DataException","message":"no data","code":800}}""") { deezer, _ ->
        assertThrows(ImportException::class.java) { runBlocking { deezer.playlist(7) } }
    }
}

class LongPlaylistTest {
    private fun load(name: String) = Json.parseToJsonElement(javaClass.classLoader!!.getResource("yt/$name.json")!!.readText())

    @Test fun parsesBothPages() {
        val page = YtParser.collection(load("playlist_long"), "VLPL1")
        assertEquals(3, page.tracks.size)
        assertNotNull(page.continuation)
        val more = YtParser.itemsPage(load("playlist_long_more"))
        assertEquals(2, more.items.filterIsInstance<SongItem>().size)
        assertNull(more.continuation)
    }

    @Test fun libraryNeedsASession() {
        assertNull(YtParser.library(Json.parseToJsonElement("""{"contents":{"signInEndpoint":{}}}""")))
        fun tile(title: String, id: String, type: String) =
            """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$title"}]},"subtitle":{"runs":[{"text":"Moi • 64 titres"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"$type"}}}}}}"""
        val create = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Nouvelle playlist"}]},"navigationEndpoint":{"createPlaylistEndpoint":{}}}}"""
        val root = """{"gridRenderer":{"items":[$create,${tile("Été", "VLPL1", "MUSIC_PAGE_TYPE_PLAYLIST")},${tile("Disque", "MPRE1", "MUSIC_PAGE_TYPE_ALBUM")}],"continuations":[{"nextContinuationData":{"continuation":"suite"}}]}}"""
        val page = YtParser.library(Json.parseToJsonElement(root))!!
        assertEquals("suite", page.continuation)
        assertEquals(listOf("VLPL1"), page.items.filterIsInstance<PlaylistItem>().map { it.browseId })
        assertEquals(1, page.items.filterIsInstance<AlbumItem>().size)
    }

    private class Paged(private val pages: Map<String, ItemsPage>) : MusicCatalog {
        override suspend fun search(query: String, filter: SearchFilter) = emptyList<YtItem>()
        override suspend fun suggestions(input: String) = emptyList<String>()
        override suspend fun home() = emptyList<Section>()
        override suspend fun collection(browseId: String) = CollectionPage("P", "", "", "cover", "", null, false, listOf(Track("1", "Un", "A")), emptyList(), "a")
        override suspend fun more(continuation: String) = pages[continuation] ?: throw java.io.IOException("réseau")
        override suspend fun artist(browseId: String) = error("inutile")
        override suspend fun browse(browseId: String, params: String?) = emptyList<Section>()
        override suspend fun radio(videoId: String) = emptyList<Track>()
        override suspend fun track(videoId: String): Track? = null
    }
    private fun song(id: String) = SongItem(Track(id, id, "A"))

    @Test fun followsEveryPageAndStopsOnLoops() = runBlocking {
        val full = Paged(mapOf("a" to ItemsPage(listOf(song("2")), "b"), "b" to ItemsPage(listOf(song("3")), "b"))).fullCollection("VLPL1")
        assertEquals(listOf("1", "2", "3"), full.tracks.map { it.id })
        assertNull(full.continuation)
    }

    /** Une playlist incomplète ne doit pas passer pour une playlist importée. */
    @Test fun aMissingPageFails() {
        assertThrows(java.io.IOException::class.java) { runBlocking { Paged(mapOf("a" to ItemsPage(listOf(song("2")), "b"))).fullCollection("VLPL1") } }
    }
}

/** Contre les vrais services : UNISON_LIVE=1 ./gradlew testGithubDebugUnitTest --tests '*LiveLinks*' */
class LiveLinksTest {
    @Test fun deezerAndYouTube() = runBlocking {
        assumeTrue(System.getenv("UNISON_LIVE") == "1")
        val deezer = DeezerLists(OkHttpClient())
        val long = deezer.playlist(15851311801)
        val songs = deezer.songs(long, ImportTarget.Favorites)
        println("Deezer : ${long.detail}, ${songs.size} lus")
        assertEquals(long.detail, "${songs.size} titres")
        assertTrue(deezer.profile(2529).second.first().liked)
        val yt = fr.lulu.unison.youtube.YouTubeEngine(OkHttpClient())
        val page = fr.lulu.unison.youtube.YouTubeCatalog(yt).fullCollection("VLPLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI")
        println("YouTube : ${page.info}, ${page.tracks.size} lus")
        assertTrue(page.tracks.size > 150)
    }
}
