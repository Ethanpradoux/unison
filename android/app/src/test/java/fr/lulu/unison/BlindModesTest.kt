package fr.lulu.unison

import fr.lulu.unison.model.*
import fr.lulu.unison.session.*
import org.junit.Assert.*
import org.junit.Test

class BlindModesTest {
    @Test fun parenthesesAreOptionalInExpertMode() {
        val acoustic = "State Of Grace (Acoustic Version) [Taylor’s Version]"
        assertTrue(BlindLogic.matchesTitle("State Of Grace", acoustic))
        assertTrue(BlindLogic.matchesTitle("State Of Grace (Acoustic Version)", acoustic))
        assertFalse(BlindLogic.matchesTitle("", "[Intro]"))
        val title = "Pray for Plagues (2026 Repented)"
        assertTrue(BlindLogic.matchesTitle("Pray for Plagues", title))
        assertTrue(BlindLogic.matchesTitle(title, title))
        assertTrue(BlindLogic.matchesTitle("lete", "L’été (Live) (2026)"))
        assertFalse(BlindLogic.matchesTitle("Pray", title))
        assertFalse(BlindLogic.matchesTitle("!!!", "(Intro)"))
        assertTrue(BlindLogic.matchesTitle("Song", "Song (Live (2026 Remaster))"))
    }

    private var now = 0L
    private val logic = SessionLogic(now = { now }, random = { 0 })
    private val tracks = (1..5).map { Track("$it", "L’été $it !", "Artiste $it", durationMs = 180_000) }
    private fun start(config: BlindConfig, size: Int = 1): SessionSnapshot {
        val members = (1..size).map { Member("$it", "M$it", it, isHost = it == 1) }
        return logic.apply(SessionSnapshot(members = members), Cmd.BlindStart(tracks, config), "1")
    }

    @Test fun impostorGetsADifferentClipWithoutDisclosingTheAssignment() {
        assertNull(start(BlindConfig(impostor = true), 2).blind)
        val s = start(BlindConfig(impostor = true), 3)
        val g = s.blind!!
        assertEquals("1", g.impostorId)
        val main = g.current!!.track.id
        assertNotEquals(main, s.anchor.item!!.track.id)
        assertEquals(main, s.forGuests("2").anchor.item!!.track.id)
        val guest = s.copy(blind = g.copy(impostorId = "2")).forGuests("2")
        assertNotEquals(main, guest.anchor.item!!.track.id)
        assertEquals(guest.anchor.item!!.track, guest.blind!!.current!!.track)
        assertNull(guest.blind!!.impostorId)
        assertEquals(-1, guest.blind!!.current!!.correct)
        assertEquals(3, guest.blind!!.current!!.choices.size)
    }

    @Test fun lyricQuestionsArePreparedLocallyAndOnlyRevealTheAnswerAfterVoting() {
        val lines = listOf("été", "hiver", "printemps", "automne").map {
            fr.lulu.unison.lyrics.LyricLine(5000, "Voici la saison $it")
        }
        val lyrics = fr.lulu.unison.lyrics.Lyrics(lines, true, "test")
        val question = lyricQuestion(tracks.first(), lyrics, 10000)!!
        assertEquals(3500L, question.offsetMs)
        assertEquals("Voici la saison ____", question.prompt)
        assertEquals(4, question.choices.distinct().size)
        assertNull(lyricQuestion(tracks.first(), lyrics.copy(lines = lines.take(3)), 10000))
        val s = SessionSnapshot(members = listOf(Member("1", "Moi", 1, isHost = true)))
        val started = logic.apply(s, Cmd.BlindStart(tracks, BlindConfig(lyrics = true), listOf(question)), "1")
        assertEquals(question.prompt, started.forGuests().blind!!.current!!.prompt)
        assertEquals(-1, started.forGuests().blind!!.current!!.correct)
        now = started.blind!!.roundStartMs
        val revealed = logic.apply(started, Cmd.BlindAnswer(0, question.correct), "1")
        assertEquals(question.correct, revealed.forGuests().blind!!.current!!.correct)
    }

    @Test fun tracksWithoutLyricsAreReplaced() = kotlinx.coroutines.runBlocking {
        val lines = listOf("été", "hiver", "printemps", "automne").map { fr.lulu.unison.lyrics.LyricLine(5000, "Voici la saison $it") }
        val many = (1..12).map { Track("$it", "Titre $it", "Artiste $it", durationMs = 180_000) }
        val sung = many.takeLast(4).map { it.id }
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val rounds = fr.lulu.unison.session.lyricQuestions(many, BlindConfig(rounds = 4, lyrics = true, clipSeconds = 10)) {
            asked.incrementAndGet()
            if (it.id in sung) fr.lulu.unison.lyrics.Lyrics(lines, true, "test") else null
        }
        assertEquals(sung.toSet(), rounds.map { it.track.id }.toSet())
        assertEquals(4, rounds.size)
        // Des paroles partout : pas une recherche de plus que nécessaire.
        asked.set(0)
        val easy = fr.lulu.unison.session.lyricQuestions(many, BlindConfig(rounds = 3, lyrics = true, clipSeconds = 10)) {
            asked.incrementAndGet(); fr.lulu.unison.lyrics.Lyrics(lines, true, "test")
        }
        assertEquals(3, easy.size); assertEquals(3, asked.get())
    }

    @Test fun expertLyricsRequireTheMissingWord() {
        val question = BlindRound(tracks.first(), listOf("été", "hiver", "automne", "printemps"), 0, prompt = "Voici la saison ____")
        val s = SessionSnapshot(members = listOf(Member("1", "Moi", 1, isHost = true)))
        val config = BlindConfig(lyrics = true, expert = true)
        val started = logic.apply(s, Cmd.BlindStart(tracks, config, listOf(question)), "1")
        now = started.blind!!.roundStartMs
        fun score(text: String) = logic.apply(started, Cmd.BlindAnswer(0, -1, text), "1").blind!!.scores.single().correct
        assertEquals(1, score("ETE"))
        assertEquals(0, score(question.track.title))
    }

    @Test fun expertAnswersAreJudgedByHostAndHiddenUntilReveal() {
        var s = start(BlindConfig(expert = true), 2)
        now = s.blind!!.roundStartMs
        val id = s.blind!!.current!!.track.id
        assertEquals(s, logic.apply(s, Cmd.BlindAnswer(0, 0), "1"))
        s = logic.apply(s, Cmd.BlindAnswer(0, -1, "L ETE $id"), "1")
        assertEquals(-1, s.forGuests().blind!!.guesses.single().choice)
        s = logic.apply(s, Cmd.BlindAnswer(0, -1, "été"), "2")
        assertEquals(BlindPhase.REVEAL, s.blind!!.phase)
        assertEquals(listOf(1, 0), s.blind!!.scores.map { it.correct })
    }

    @Test fun deathEndsOnFirstMissButSkipsUnreadableClips() {
        var s = start(BlindConfig(suddenDeath = true))
        s = logic.blindFailed(s, s.anchor.item!!.uid)
        assertEquals(1, s.blind!!.round)
        now = s.blind!!.deadlineMs
        s = logic.blindTick(s)
        assertTrue(s.blind!!.eliminated)
        now = s.blind!!.deadlineMs
        assertEquals(BlindPhase.DONE, logic.blindTick(s).blind!!.phase)
    }

    @Test fun artistChoicesTeamsAndProgressiveDeadlines() {
        var s = start(BlindConfig(artistOnly = true, faster = true, teams = true), 4)
        val game = s.blind!!
        assertEquals(listOf("1", "3"), game.team(0).map { it.memberId })
        game.rounds.forEach {
            assertEquals(4, it.choices.distinct().size)
            assertEquals(it.track.artist, it.choices[it.correct])
        }
        now = game.deadlineMs
        s = logic.blindTick(s)
        now = s.blind!!.deadlineMs
        val next = logic.blindTick(s).blind!!
        assertEquals(18_000L, next.deadlineMs - next.roundStartMs)
        assertEquals(3_000L, game.config.duration(50))
    }

    @Test fun blitzEndsAfterThirtySecondsOfGuessing() {
        var s = start(BlindConfig(challenge = "blitz"))
        repeat(6) {
            assertEquals(5000L, s.blind!!.durationMs)
            now = s.blind!!.deadlineMs
            s = logic.blindTick(s)
            now = s.blind!!.deadlineMs
            s = logic.blindTick(s)
        }
        assertEquals(30_000L, s.blind!!.blitzUsedMs)
        assertEquals(BlindPhase.DONE, s.blind!!.phase)
    }

    @Test fun survivalStopsAfterThreeTimeouts() {
        var s = start(BlindConfig(challenge = "survival"), 2)
        repeat(3) { i ->
            assertEquals(20_000L - i * 2000, s.blind!!.durationMs)
            now = s.blind!!.deadlineMs
            s = logic.blindTick(s)
            assertEquals(2 - i, s.blind!!.lives("1"))
            now = s.blind!!.deadlineMs
            s = logic.blindTick(s)
        }
        assertEquals(BlindPhase.DONE, s.blind!!.phase)
    }

    @Test fun pixelUsesFourDifferentAlbumsWithArtwork() {
        val songs = tracks.map { it.copy(album = "Album " + it.id, cover = it.id) }
        val s = SessionSnapshot(members = listOf(Member("1", "Host", 1, isHost = true)))
        val config = BlindConfig(challenge = "pixel")
        assertNull(start(config).blind)
        val g = logic.apply(s, Cmd.BlindStart(songs, config), "1").blind!!
        g.rounds.forEach {
            assertEquals(4, it.choices.distinct().size)
            assertEquals(it.track.album, it.choices[it.correct])
        }
    }
}
