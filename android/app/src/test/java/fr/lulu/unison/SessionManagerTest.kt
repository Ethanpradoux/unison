package fr.lulu.unison

import fr.lulu.unison.session.SessionManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SessionManager.blocksControl] est la condition que [SessionManager.control] regarde pour refuser de piloter un
 * autre appareil, et que AppGraph regarde aussi pour savoir quand réessayer : les deux doivent s'accorder.
 */
class SessionManagerTest {
    @Test fun controlIsBlockedByAGuestASharedSessionOrAPendingInvite() {
        assertFalse(SessionManager.blocksControl(guest = false, shared = false, hasJoinInfo = false))
        assertTrue(SessionManager.blocksControl(guest = true, shared = false, hasJoinInfo = false))
        assertTrue(SessionManager.blocksControl(guest = false, shared = true, hasJoinInfo = false))
        assertTrue(SessionManager.blocksControl(guest = false, shared = false, hasJoinInfo = true))
    }

    /** Un appareil qui ne fait que relayer un autre (listenHere faux) ne joue pas « localement », même seul. */
    @Test fun aDeviceMirroringAnotherDoesNotPlayLocally() {
        assertTrue(SessionManager.playsLocally(shared = false, blindTest = false, guest = false, listenHere = true))
        assertFalse(SessionManager.playsLocally(shared = false, blindTest = false, guest = false, listenHere = false))
        // Mais un appareil qui en pilote un autre garde sa propre file : il doit pouvoir revenir ici ou en changer.
        assertTrue(SessionManager.playsLocally(shared = false, blindTest = false, guest = false, listenHere = false, controlling = true))
        assertFalse(SessionManager.playsLocally(shared = true, blindTest = false, guest = false, listenHere = false, controlling = true))
        assertFalse(SessionManager.playsLocally(shared = true, blindTest = false, guest = false, listenHere = true))
        assertFalse(SessionManager.playsLocally(shared = false, blindTest = true, guest = false, listenHere = true))
        assertFalse(SessionManager.playsLocally(shared = false, blindTest = false, guest = true, listenHere = true))
    }

    @Test fun pausingKeepsWhereTheSoundReallyStopped() = kotlinx.coroutines.runBlocking {
        var heard: Pair<String, Long>? = null
        val host = fr.lulu.unison.session.HostSession(fr.lulu.unison.model.Member("h", "Hôte", 0, isHost = true), playerPosition = { heard })
        host.send(fr.lulu.unison.session.Cmd.PlayTracks(listOf(fr.lulu.unison.model.Track("a", "A", "B", durationMs = 600_000))))
        host.send(fr.lulu.unison.session.Cmd.Seek(300_000)) // l'ancre a continué pendant l'appel
        heard = host.snapshot.value.anchor.item!!.uid to 12_000L
        host.send(fr.lulu.unison.session.Cmd.Pause)
        val kept = host.snapshot.value.anchor.positionMs
        org.junit.Assert.assertTrue("$kept", kept in 12_000L..13_000L)
        host.close()
    }
}
