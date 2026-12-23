package fr.lulu.unison.session

import android.util.Log
import fr.lulu.unison.R
import fr.lulu.unison.i18n.WireText
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.model.Track
import fr.lulu.unison.model.JoinInfo
import fr.lulu.unison.model.Member
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.TransportKind
import fr.lulu.unison.net.ClientTransport
import fr.lulu.unison.net.Connection
import fr.lulu.unison.net.HostTransport
import fr.lulu.unison.net.TransportException
import fr.lulu.unison.sync.ClockSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.concurrent.ConcurrentHashMap

sealed interface LinkStatus {
    data object Connected : LinkStatus
    data class Reconnecting(val attempt: Int) : LinkStatus
    data class Lost(val reason: String) : LinkStatus
}

/** Ce que le reste de l'app voit du lecteur, qu'on écoute seul, qu'on invite ou qu'on soit invité. */
interface SessionHandle {
    val me: Member
    val isHost: Boolean
    /** Non nul quand d'autres téléphones peuvent rejoindre (ou qu'on a rejoint quelqu'un). */
    val joinInfo: StateFlow<JoinInfo?>
    val snapshot: StateFlow<SessionSnapshot>
    val status: StateFlow<LinkStatus>
    fun hostNow(): Long
    fun send(cmd: Cmd)
}

/**
 * La file de ce téléphone, dont il est la source de vérité. Elle existe toujours : seule par défaut,
 * elle s'ouvre aux invités avec [share] sans que la musique s'interrompe, et se referme avec [unshare].
 */
class HostSession(
    me: Member,
    initial: SessionSnapshot = SessionSnapshot(),
    private val logic: SessionLogic = SessionLogic(),
    /** Position réelle du lecteur local (uid du titre, position), pour repartir d'une ancre juste. */
    private val playerPosition: () -> Pair<String, Long>? = { null },
) : SessionHandle {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow(initial.solo(me))
    private val peers = ConcurrentHashMap<String, Connection>() // memberId -> lien
    private val _joinInfo = MutableStateFlow<JoinInfo?>(null)
    private var transport: HostTransport? = null
    private var accepting: Job? = null

    @Volatile
    override var me: Member = me
        private set
    override val isHost = true
    override val joinInfo: StateFlow<JoinInfo?> = _joinInfo.asStateFlow()
    override val snapshot: StateFlow<SessionSnapshot> = state.asStateFlow()
    override val status: StateFlow<LinkStatus> = MutableStateFlow(LinkStatus.Connected)

    /** Faux quand ce téléphone ne joue pas le son lui-même : l'enchaînement se fait alors à la durée annoncée. */
    @Volatile
    var localPlayback: Boolean = true

    /** « Suivant » au bout de la file : vrai si la suite est en route et que le saut se fera à son arrivée. */
    @Volatile
    var holdSkip: (SessionSnapshot) -> Boolean = { false }

    init {
        scope.launch {
            state.distinctUntilChangedBy { it.version }.collect { s ->
                if (peers.isEmpty()) return@collect
                val common = if (s.blind?.config?.impostor == true) null else Msg.State(s.forGuests())
                peers.entries.forEach { (id, peer) ->
                    val msg = common ?: Msg.State(s.forGuests(id))
                    launch { runCatching { peer.send(msg) } }
                }
            }
        }
        // Filet de sécurité : si le lecteur local ne signale pas la fin du titre, on enchaîne quand même. Seulement
        // pendant la lecture ou un blind test : à l'arrêt, rien ne peut arriver à échéance, inutile de se réveiller.
        scope.launch {
            state.map { it.anchor.playing || it.blind != null }.distinctUntilChanged().collectLatest { running ->
                while (running && isActive) {
                    delay(200)
                    if (state.value.blind != null) mutate { logic.blindTick(it) }
                    val margin = if (localPlayback) OVERDUE_WITH_PLAYER_MS else 250L
                    if (logic.isOverdue(state.value, margin)) mutate { if (logic.isOverdue(it, margin)) logic.advance(it) else it }
                }
            }
        }
    }

    override fun hostNow() = System.currentTimeMillis()

    /**
     * Retire un titre à suivre, ou toute la file ; rend de quoi annuler. L'annulation est refusée si la file a été
     * modifiée depuis ; la radio automatique, la pause ou un déplacement dans le titre ne comptent pas.
     */
    fun removePending(cmd: Cmd): (() -> Boolean)? {
        require(cmd is Cmd.Remove || cmd == Cmd.Clear)
        val before = state.value
        val after = logic.apply(before, cmd, me.id)
        if (after == before || !state.compareAndSet(before, after)) return null
        return {
            var restored = false
            mutate { now ->
                restored = onlyRadioSince(after, now)
                if (restored) now.copy(queue = before.queue, queueOrder = before.queueOrder, version = now.version + 1) else now
            }
            restored
        }
    }

    /** Vrai si, depuis [after], la file n'a reçu que des titres de la radio automatique. */
    private fun onlyRadioSince(after: SessionSnapshot, now: SessionSnapshot): Boolean {
        val kept = after.queue.map { it.uid }
        return now.blind == null && now.sessionId == after.sessionId && now.shuffle == after.shuffle &&
            now.anchor.item?.uid == after.anchor.item?.uid &&
            now.queue.filter { it.addedBy != QueueItem.AUTO || it.uid in kept }.map { it.uid } == kept
    }

    override fun send(cmd: Cmd) = command(cmd, me.id)

    private fun command(cmd: Cmd, by: String) {
        // Le son a pu s'arrêter avant l'ancre (appel, erreur) : la pause garde l'endroit entendu.
        if (cmd == Cmd.Pause) playerPosition()?.let { (uid, pos) -> reanchor(uid, pos) }
        mutate { if (cmd == Cmd.Skip && holdSkip(it)) it else logic.apply(it, cmd, by) }
    }

    /**
     * Lance [track] directement à [positionMs], pour reprendre l'écoute d'un autre appareil. Seulement en écoute
     * seul : à plusieurs, la file est celle de tout le monde.
     */
    fun playAt(track: Track, positionMs: Long) = mutate {
        if (it.shared || it.blind != null) it else {
            val next = logic.apply(it, Cmd.PlayTracks(listOf(track)), me.id)
            next.copy(anchor = next.anchor.copy(positionMs = positionMs.coerceAtLeast(0)))
        }
    }

    /** Continue ici la lecture d'un autre appareil : sa file remplace la nôtre, à la position donnée par l'ancre. */
    fun take(from: SessionSnapshot) = mutate {
        if (it.shared || it.blind != null) it else it.copy(
            queue = from.queue, history = from.history, anchor = from.anchor.copy(hostTimeMs = hostNow()),
            repeat = from.repeat, shuffle = from.shuffle, autoplay = from.autoplay, queueOrder = from.queueOrder, round = from.round,
            version = it.version + 1,
        )
    }

    /** Le lecteur de ce téléphone a terminé le titre [uid]. */
    fun trackEnded(uid: String) = mutate { logic.ended(it, uid) }

    /** Le titre [uid] est illisible : on passe au suivant. */
    fun trackFailed(uid: String) = mutate {
        when {
            it.blind != null -> logic.blindFailed(it, uid)
            it.anchor.item?.uid == uid -> logic.advance(it, manual = true)
            else -> it
        }
    }

    /** Recale l'ancre sur la position réelle du lecteur (sans effet à plusieurs). */
    fun reanchor(uid: String, positionMs: Long) = mutate { logic.reanchor(it, uid, positionMs) }

    fun updateMe(member: Member) {
        val old = me
        me = member.copy(isHost = true)
        mutate { s -> s.copy(members = s.members.map { if (it.id == old.id) me else it }, hostName = me.name, version = s.version + 1) }
    }

    @Synchronized
    private fun mutate(f: (SessionSnapshot) -> SessionSnapshot) = state.update(f)

    /** Ouvre la file aux invités. */
    suspend fun share(transport: HostTransport, info: JoinInfo) {
        unshare()
        this.transport = transport
        mutate { it.copy(sessionId = info.sessionId, hostName = info.hostName, transport = info.transport, version = it.version + 1) }
        _joinInfo.value = info
        accepting = scope.launch { for (conn in transport.connections) launch { handle(conn, info) } }
    }

    suspend fun unshare() {
        val t = transport ?: return
        transport = null
        accepting?.cancel(); accepting = null
        _joinInfo.value = null
        withContext(NonCancellable) {
            peers.values.forEach { runCatching { it.send(Msg.Bye); it.close() } }
            peers.clear()
            runCatching { t.stop() }
        }
        mutate { it.solo(me).copy(version = it.version + 1) }
    }

    private suspend fun handle(conn: Connection, info: JoinInfo) {
        val hello = try {
            withTimeout(10_000) { conn.incoming.receive() } as? Msg.Hello
        } catch (_: Throwable) { null }
        if (hello == null || hello.secret != info.secret) {
            runCatching { conn.send(Msg.Rejected(WireText.BAD_CODE)); conn.close() }; return
        }
        if (hello.v != JoinInfo.PROTOCOL) {
            runCatching { conn.send(Msg.Rejected(WireText.OUTDATED)); conn.close() }; return
        }
        // Une copie de l'app garde l'identifiant de l'original : l'accepter remplacerait l'hôte dans la liste.
        if (hello.deviceId == me.id) {
            runCatching { conn.send(Msg.Rejected(WireText.SAME_ID)); conn.close() }; return
        }
        val member = Member(hello.deviceId, hello.name.take(24).ifBlank { tr(R.string.guest) }, hello.color)
        // Tant qu'on était seul, l'ancre suivait le lecteur de loin : on la remet d'aplomb avant de la partager.
        playerPosition()?.let { (uid, pos) -> reanchor(uid, pos) }
        mutate { s ->
            val others = s.members.filterNot { it.id == member.id }
            s.copy(members = others + member, version = s.version + 1)
        }
        // Le Welcome part avant toute diffusion d'état vers ce lien.
        conn.send(Msg.Welcome(member.id, state.value.forGuests(member.id)))
        peers.put(member.id, conn)?.let { old -> scope.launch { old.close() } }
        conn.send(Msg.State(state.value.forGuests(member.id))) // rattrape un éventuel changement entre-temps
        try {
            for (msg in conn.incoming) when (msg) {
                is Msg.Command -> command(msg.cmd, member.id)
                is Msg.Ping -> conn.send(Msg.Pong(msg.clientTime, System.currentTimeMillis()))
                Msg.Bye -> break
                else -> Unit
            }
        } finally {
            if (peers.remove(member.id, conn)) {
                mutate { s -> s.copy(members = s.members.filterNot { it.id == member.id }, version = s.version + 1) }
            }
            runCatching { conn.close() }
        }
    }

    suspend fun close() {
        unshare()
        scope.cancel()
    }

    private fun SessionSnapshot.solo(me: Member) =
        copy(sessionId = "", hostName = me.name, transport = TransportKind.LOCAL, members = listOf(me.copy(isHost = true)))

    private companion object {
        const val OVERDUE_WITH_PLAYER_MS = 4_000L
    }
}

/** On pilote un autre appareil du compte : sa file s'affiche ici, et nos demandes lui sont envoyées. */
class RemoteSession(
    override val me: Member,
    override val snapshot: StateFlow<SessionSnapshot>,
    private val forward: (Cmd) -> Unit,
) : SessionHandle {
    override val isHost = false
    override val joinInfo: StateFlow<JoinInfo?> = MutableStateFlow(null)
    override val status: StateFlow<LinkStatus> = MutableStateFlow(LinkStatus.Connected)
    override fun hostNow() = System.currentTimeMillis()
    override fun send(cmd: Cmd) = forward(cmd)
}

/** Invité : reflète l'état de l'hôte et lui envoie ses demandes. */
class ClientSession private constructor(
    override val me: Member,
    private val info: JoinInfo,
    private val transport: ClientTransport,
    welcome: Msg.Welcome,
    private var conn: Connection,
) : SessionHandle {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = ClockSync()
    private val state = MutableStateFlow(welcome.snapshot)
    private val _status = MutableStateFlow<LinkStatus>(LinkStatus.Connected)
    private var leaving = false
    override val isHost = false
    override val joinInfo: StateFlow<JoinInfo?> = MutableStateFlow(info)
    override val snapshot: StateFlow<SessionSnapshot> = state.asStateFlow()
    override val status: StateFlow<LinkStatus> = _status.asStateFlow()

    init {
        run(conn)
        scope.launch {
            repeat(8) { ping(); delay(150) }
            while (isActive) { delay(10_000); ping() }
        }
    }

    override fun hostNow() = clock.hostNow()

    private suspend fun ping() {
        try {
            conn.send(Msg.Ping(System.currentTimeMillis()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Lien en train de tomber : la boucle de réception s'occupe de la reconnexion.
        }
    }

    private fun run(c: Connection) = scope.launch {
        for (msg in c.incoming) when (msg) {
            // L'hôte envoie chaque état à part : deux états rapprochés peuvent arriver dans le désordre. Un état plus
            // ancien que celui qu'on a (même session) est ignoré, sinon l'invité resterait sur une file périmée.
            is Msg.State -> if (msg.snapshot.sessionId != state.value.sessionId || msg.snapshot.version >= state.value.version) state.value = msg.snapshot
            is Msg.Pong -> clock.addSample(msg.clientTime, msg.hostTime, System.currentTimeMillis())
            is Msg.Rejected -> { _status.value = LinkStatus.Lost(WireText.localized(msg.reason)); return@launch }
            Msg.Bye -> { _status.value = LinkStatus.Lost(tr(R.string.ended_the_session, info.hostName)); return@launch }
            else -> Unit
        }
        if (!leaving) reconnect()
    }

    private suspend fun reconnect() {
        for (attempt in 1..6) {
            _status.value = LinkStatus.Reconnecting(attempt)
            delay(1_000L * attempt)
            try {
                val (c, w) = handshake(transport, info, me)
                conn = c
                state.value = w.snapshot
                _status.value = LinkStatus.Connected
                run(c)
                repeat(4) { ping(); delay(150) }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("UnisonClient", "reconnexion $attempt", t)
            }
        }
        _status.value = LinkStatus.Lost(tr(R.string.lost_connection_to, info.hostName))
    }

    override fun send(cmd: Cmd) {
        scope.launch { runCatching { conn.send(Msg.Command(cmd)) } }
    }

    suspend fun leave() {
        leaving = true
        withContext(NonCancellable) {
            runCatching { conn.send(Msg.Bye); conn.close() }
            runCatching { transport.shutdown() }
        }
        scope.cancel()
    }

    companion object {
        private suspend fun handshake(t: ClientTransport, info: JoinInfo, me: Member): Pair<Connection, Msg.Welcome> {
            val c = t.connect(info, me.name)
            c.send(Msg.Hello(me.id, me.name, me.color, info.secret, JoinInfo.PROTOCOL))
            val reply = try {
                withTimeout(10_000) {
                    var m = c.incoming.receive()
                    while (m !is Msg.Welcome && m !is Msg.Rejected) m = c.incoming.receive()
                    m
                }
            } catch (e: Throwable) {
                c.close(); throw TransportException(tr(R.string.isnt_responding, info.hostName), e)
            }
            return when (reply) {
                is Msg.Welcome -> c to reply
                is Msg.Rejected -> { c.close(); throw TransportException(WireText.localized(reply.reason)) }
                else -> { c.close(); throw TransportException(tr(R.string.unexpected_response_from_the_host)) }
            }
        }

        suspend fun join(transport: ClientTransport, info: JoinInfo, me: Member): ClientSession {
            val (c, w) = handshake(transport, info, me)
            return ClientSession(me.copy(id = w.memberId), info, transport, w, c)
        }
    }
}
