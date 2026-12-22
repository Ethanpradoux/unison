package fr.lulu.unison

import fr.lulu.unison.library.HomeMix
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.model.Track
import fr.lulu.unison.youtube.Explored
import fr.lulu.unison.youtube.YouTubeEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeErrorsTest {
    private var calls = 0

    /** YouTube refuse les [refusals] premières requêtes avec [code], puis répond. Le corps du refus n'est pas compressé. */
    private fun engine(code: Int, refusals: Int = Int.MAX_VALUE) = YouTubeEngine(
        OkHttpClient.Builder().addInterceptor { chain ->
            val ok = ++calls > refusals
            val body = (if (ok) "{}" else "x".repeat(1103)).toResponseBody("application/json".toMediaType())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (ok) 200 else code).message("")
                .header("Content-Type", "application/json").header("Content-Length", "${body.contentLength()}").body(body).build()
        }.build(),
    )

    @Test
    fun refusedRequestsTellTheRealCode() = runBlocking {
        for (code in listOf(400, 403, 429)) {
            val message = runCatching { engine(code).nextRaw("abc") }.exceptionOrNull()?.message.orEmpty()
            assertTrue("$code : $message", "$code" in message && "Content-Length" !in message)
        }
    }

    @Test
    fun aServerHiccupIsRetried() = runBlocking {
        engine(503, refusals = 1).nextRaw("abc")
        assertEquals(2, calls)
    }

    private fun explored(id: String) = Explored(radio = listOf(Track(id = "r$id", title = "t", artist = "a")))

    @Test
    fun missingAnswersAreAskedAgainLater() = runTest {
        val asked = mutableListOf<String>()
        // Tout est refusé au premier tour, comme pendant une rafale.
        val found = Recommend.exploreAll(listOf("a", "b", "c")) { id -> asked += id; if (asked.size > 3) explored(id) else null }
        assertEquals(setOf("a", "b", "c"), found.keys)
        assertEquals(6, asked.size)
        assertEquals(3_000L, currentTime)
    }

    @Test
    fun enoughAnswersDoNotWait() = runTest {
        val found = Recommend.exploreAll(listOf("a", "b", "c")) { id -> if (id == "b") null else explored(id) }
        assertEquals(setOf("a", "c"), found.keys)
        assertEquals(0L, currentTime)
    }

    @Test
    fun itGivesUpAfterThreeRounds() = runTest {
        var n = 0
        assertTrue(Recommend.exploreAll(listOf("a", "b")) { n++; null }.isEmpty())
        assertEquals(6, n)
        assertTrue(Recommend.exploreAll(emptyList()) { null }.isEmpty())
    }

    @Test
    fun postersPreferRealCovers() {
        val video = "https://i.ytimg.com/vi/x/hq720.jpg"
        val covers = HomeMix.coversOf(listOf(video, "https://lh3.googleusercontent.com/1", "https://lh3.googleusercontent.com/2", "https://lh3.googleusercontent.com/3", "https://lh3.googleusercontent.com/4").mapIndexed { i, c -> Track(id = "$i", title = "", artist = "", cover = c) })
        assertEquals(4, covers.size)
        assertTrue(video !in covers)
    }
}
