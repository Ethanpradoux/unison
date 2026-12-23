package fr.lulu.unison.playback

import fr.lulu.unison.library.Frecency
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.Track

/**
 * Décide ce qui compte comme une écoute sur ce téléphone, d'après le temps réellement joué : un titre restauré en
 * pause au lancement, ou qui attend le réseau, ne compte pas. Un titre répété compte à chaque passage. Sans horloge
 * ni base, pour être testé.
 */
class ListenCounter {
    sealed interface Event {
        /** Le titre a joué assez longtemps pour entrer dans l'historique. */
        data class Heard(val item: QueueItem) : Event
        /** Le titre a joué assez longtemps pour compter ; [track] porte la durée connue du lecteur. */
        data class Listened(val item: QueueItem, val track: Track, val startedAt: Long) : Event
        /** Entré dans l'historique, puis remplacé par un autre avant de compter. */
        data class Skipped(val item: QueueItem) : Event
    }

    private enum class Stage { NEW, HEARD, LISTENED }

    private var item: QueueItem? = null
    private var stage = Stage.NEW
    private var playedMs = 0L
    private var startedAt = 0L
    private var lastPositionMs = 0L

    /**
     * [current] : le titre en cours, null s'il n'y en a pas ou s'il ne compte pas (blind test).
     * [here] : le son sort de ce téléphone. [playedMs] : temps joué depuis l'appel précédent.
     */
    fun update(current: QueueItem?, here: Boolean, playedMs: Long, positionMs: Long, durationMs: Long, at: Long): List<Event> {
        val out = mutableListOf<Event>()
        if (!here) { reset(null); return out }
        val previous = item
        if (current?.uid != previous?.uid) {
            if (previous != null && current != null && stage == Stage.HEARD) out += Event.Skipped(previous)
            reset(current)
        } else if (looped(positionMs, durationMs)) {
            reset(current)
        }
        lastPositionMs = positionMs
        if (current == null || playedMs <= 0) return out
        if (this.playedMs == 0L) startedAt = at - playedMs
        this.playedMs += playedMs
        if (stage == Stage.NEW && this.playedMs >= Frecency.HEARD_MS) {
            stage = Stage.HEARD
            out += Event.Heard(current)
        }
        if (stage == Stage.HEARD && this.playedMs >= Frecency.listenMs(durationMs)) {
            stage = Stage.LISTENED
            // Un titre lancé d'une page d'artiste arrive sans durée : le lecteur, lui, la connaît.
            val track = current.track
            out += Event.Listened(current, if (track.durationMs <= 0 && durationMs > 0) track.copy(durationMs = durationMs) else track, startedAt)
        }
        return out
    }

    /** Titre répété : la position est revenue au début après avoir atteint la fin. Un simple retour en arrière ne compte pas. */
    private fun looped(positionMs: Long, durationMs: Long): Boolean {
        if (stage != Stage.LISTENED || durationMs <= 0) return false
        val end = minOf(END_MS, durationMs / 4)
        return lastPositionMs >= durationMs - end && positionMs <= end
    }

    private fun reset(next: QueueItem?) {
        item = next
        stage = Stage.NEW
        playedMs = 0
        startedAt = 0
        lastPositionMs = 0
    }

    private companion object {
        /** Marge autour du début et de la fin : la position n'est relevée que de temps en temps. */
        const val END_MS = 5_000L
    }
}
