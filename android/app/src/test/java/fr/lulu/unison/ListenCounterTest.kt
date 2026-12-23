package fr.lulu.unison

import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.Track
import fr.lulu.unison.playback.ListenCounter
import fr.lulu.unison.playback.ListenCounter.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenCounterTest {
    private val counter = ListenCounter()
    private var clock = 1_000_000L
    private fun item(uid: String, ms: Long = 180_000) = QueueItem(uid, Track("t-$uid", uid, "Artiste", durationMs = ms), "me")

    /** Joue [seconds] secondes à partir de [from], relevées deux fois par seconde comme dans l'app. */
    private fun play(item: QueueItem, seconds: Int, from: Long = 0, durationMs: Long = 180_000): List<Event> =
        (1..seconds * 2).flatMap { i ->
            clock += 500
            counter.update(item, true, 500, from + i * 500L, durationMs, clock)
        }
    private fun idle(item: QueueItem?, here: Boolean = true, position: Long = 0) = counter.update(item, here, 0, position, 180_000, clock)

    @Test fun aRestoredPausedTrackNeverCounts() {
        idle(item("a"))
        clock += 3_600_000
        assertTrue(idle(item("a")).isEmpty())
        // Lancer autre chose ne le note pas « passé » non plus.
        assertTrue(idle(item("b")).isEmpty())
    }

    @Test fun onlyPlayedTimeCounts() {
        val a = item("a")
        assertTrue(play(a, 1).isEmpty())
        clock += 600_000 // en pause
        idle(a, position = 1_000)
        assertEquals(listOf(Event.Heard(a)), play(a, 1, from = 1_000))
        assertTrue(play(a, 27, from = 2_000).isEmpty())
        assertEquals(1, play(a, 1, from = 29_000).filterIsInstance<Event.Listened>().size)
        assertTrue(play(a, 60, from = 30_000).isEmpty())
    }

    @Test fun aListenStartsWhenTheSoundDoes() {
        val a = item("a")
        idle(a)
        clock += 50_000
        val start = clock
        assertEquals(start, play(a, 30).filterIsInstance<Event.Listened>().single().startedAt)
    }

    @Test fun aTrackLeftEarlyIsSkipped() {
        val a = item("a")
        play(a, 10)
        assertEquals(listOf(Event.Skipped(a)), idle(item("b")))
    }

    @Test fun aRepeatedTrackCountsEachTime() {
        val a = item("a", 60_000)
        val events = (1..20).flatMap { play(a, 60, durationMs = 60_000) }
        assertEquals(20, events.filterIsInstance<Event.Listened>().size)
        assertEquals(20, events.filterIsInstance<Event.Heard>().size)
        assertTrue(events.none { it is Event.Skipped })
    }

    @Test fun goingBackInsideATrackIsNotANewListen() {
        val a = item("a")
        play(a, 100)
        assertTrue(play(a, 60).isEmpty())
    }

    @Test fun movingToAnotherDeviceIsNotASkip() {
        val a = item("a")
        play(a, 10)
        assertTrue(idle(item("z"), here = false).isEmpty())
        assertTrue(idle(item("b")).isEmpty())
    }

    @Test fun thePlayerFillsInAMissingDuration() {
        val a = item("a", ms = 0)
        assertEquals(200_000L, play(a, 30, durationMs = 200_000).filterIsInstance<Event.Listened>().single().track.durationMs)
    }
}
