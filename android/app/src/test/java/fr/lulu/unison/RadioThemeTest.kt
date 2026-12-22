package fr.lulu.unison

import fr.lulu.unison.library.Recommend
import fr.lulu.unison.model.PlayAnchor
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.Track
import fr.lulu.unison.playback.RadioTheme
import fr.lulu.unison.youtube.Explored
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioThemeTest {
    private fun t(artist: String, n: Int = 1) = Track("$artist$n", "Titre $artist $n", artist, durationMs = 180_000)
    private fun item(t: Track, auto: Boolean = false) = QueueItem("u${t.id}", t, if (auto) QueueItem.AUTO else "h")
    private val pop = listOf("Adela", "PinkPantheress", "Tate", "Addison", "Zara")
    private val rock = listOf("Linkin Park", "Korn", "Slipknot", "Disturbed", "Rammstein")
    /** La radio d'un artiste : les autres de son genre, plusieurs titres chacun. */
    private fun seed(artist: String, genre: List<String>) =
        Recommend.Seed(t(artist), artist, Explored(radio = (1..4).flatMap { n -> genre.map { t(it, n + 10) } }))

    @Test fun `un intrus en fin de mix ne change pas le style`() {
        val seeds = listOf(seed("Adela", pop), seed("PinkPantheress", pop), seed("Linkin Park", rock), seed("Tate", pop))
        val next = RadioTheme.merge(RadioTheme.coherent(seeds, emptyList()))
        assertTrue(next.isNotEmpty())
        assertFalse(next.any { it.artist in rock })
    }

    @Test fun `meme si l'intrus passe en premier`() {
        val seeds = listOf(seed("Linkin Park", rock), seed("Adela", pop), seed("Tate", pop))
        assertFalse(RadioTheme.merge(RadioTheme.coherent(seeds, emptyList())).any { it.artist in rock })
    }

    @Test fun `une file variee reste variee`() {
        val next = RadioTheme.merge(RadioTheme.coherent(listOf(seed("Adela", pop), seed("Korn", rock)), emptyList()))
        assertTrue(next.take(6).any { it.artist in rock } && next.take(6).any { it.artist in pop })
    }

    @Test fun `les titres ajoutes par la radio ne donnent pas le style`() {
        val s = SessionSnapshot(
            round = listOf(item(t("Adela")), item(t("Tate")), item(t("Zara"))),
            anchor = PlayAnchor(item(t("Linkin Park"), auto = true)), queue = listOf(item(t("Korn"), auto = true)),
        )
        val start = RadioTheme.start(s)
        assertEquals(setOf("Adela", "Tate", "Zara"), start.chosen.map { it.artist }.toSet())
        assertTrue(start.heard.isEmpty())
    }

    @Test fun `la radio d'un seul titre garde son style en se renouvelant`() {
        val s = SessionSnapshot(round = listOf(item(t("Adela")), item(t("Tate"), true)), anchor = PlayAnchor(item(t("Korn"), true)))
        val start = RadioTheme.start(s)
        assertEquals(listOf("Adela"), start.chosen.map { it.artist })
        assertEquals(setOf("Tate", "Korn"), start.heard.map { it.artist }.toSet())
        val kept = RadioTheme.coherent(listOf(seed("Adela", pop)), listOf(seed("Tate", pop), seed("Korn", rock)))
        assertEquals(listOf("Adela", "Tate"), kept.map { it.artist })
    }

    @Test fun `un artiste ne prend pas toute la suite`() {
        val next = RadioTheme.merge(listOf(seed("Adela", pop), seed("Tate", pop)))
        assertTrue(next.groupBy { it.artist }.values.all { it.size <= 3 })
    }
}
