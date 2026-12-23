package fr.lulu.unison.playback

import android.util.Log
import fr.lulu.unison.R
import fr.lulu.unison.artists.RadioMix
import fr.lulu.unison.artists.Subscriptions
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.LocalTrackId
import fr.lulu.unison.library.LibraryMix
import fr.lulu.unison.library.Recommend
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.RepeatMode
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.model.Track
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.session.HostSession
import fr.lulu.unison.source.SourceTrackId
import fr.lulu.unison.source.TrackMatcher
import fr.lulu.unison.youtube.Explored
import fr.lulu.unison.youtube.SearchFilter
import fr.lulu.unison.youtube.SongItem
import fr.lulu.unison.youtube.MusicCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/**
 * Radio automatique : quand la file locale arrive au bout, on la prolonge avec des titres proches
 * de ce qu'on a choisi d'écouter, et (si on le souhaite) environ un sur quatre d'un artiste suivi.
 * C'est l'hôte qui s'en charge, les invités reçoivent la file comme d'habitude.
 *
 * Les titres se cherchent un peu avant la fin et n'entrent dans la file qu'au dernier titre : un ajout fait
 * entre-temps passe devant. « Suivant » demandé avant leur arrivée les attend, au lieu d'arrêter la musique.
 */
class AutoQueue(
    private val session: HostSession,
    private val catalog: MusicCatalog,
    private val scope: CoroutineScope,
    private val subscriptions: Subscriptions? = null,
    private val hidden: () -> Set<String> = { emptySet() },
    private val hiddenArtists: () -> Set<String> = { emptySet() },
    /** Le réseau : une suite introuvable pendant une coupure est redemandée à son retour. */
    private val online: Flow<Boolean> = emptyFlow(),
    /** « Privilégier mes artistes » (réglages). */
    private val preferMyArtists: () -> Boolean = { false },
) {
    /** Suite du titre [uid], cherchée une seule fois ; [found] reste nul tant qu'elle n'est pas là. */
    private class Batch(val uid: String) {
        var job: Job? = null
        @Volatile var found: Found? = null
        @Volatile var used = false
    }
    private class Found(val radio: List<Track>, val mine: List<Track>)

    @Volatile private var batch: Batch? = null
    /** Titre dont la suite n'a pas pu être cherchée : « suivant » ne l'attend plus. */
    @Volatile private var failedUid: String? = null
    private var failedAt = 0L
    /** Titre qu'on veut quitter dès que la suite est là. */
    @Volatile private var leaving: String? = null

    fun start() {
        session.holdSkip = ::holdSkip
        scope.launch { session.snapshot.collect { prepare(it); deliver() } }
        scope.launch {
            online.distinctUntilChanged().filter { it }.collect {
                if (failedUid == null) return@collect
                failedUid = null
                prepare(session.snapshot.value)
            }
        }
    }

    private fun extends(s: SessionSnapshot) = s.anchor.item != null && s.blind == null && s.autoplay && s.repeat == RepeatMode.OFF

    /** Lance la recherche si la fin approche. Changer de titre ne l'arrête pas, tant que le dernier de la file reste le même. */
    private fun prepare(s: SessionSnapshot) {
        // Des titres choisis ont remplacé la suite déjà donnée (retrait annulé) : il en faudra une autre après eux.
        if (batch?.used == true && s.queue.isNotEmpty() && s.queue.none { it.addedBy == QueueItem.AUTO }) batch = null
        if (!extends(s) || s.queue.size > AHEAD) return
        val last = s.queue.lastOrNull() ?: s.anchor.item ?: return
        if (batch?.uid == last.uid) return
        if (failedUid == last.uid && System.nanoTime() / 1_000_000 - failedAt < RETRY_MS) return
        batch?.job?.cancel()
        val next = Batch(last.uid)
        batch = next
        next.job = scope.launch {
            val found = try {
                withTimeout(TIMEOUT_MS) { find(s) }
            } catch (e: Exception) {
                // Remplacée par une autre recherche : ce n'est pas une panne.
                ensureActive()
                Log.w("UnisonRadio", "radio indisponible (${e::class.simpleName})")
                failedAt = System.nanoTime() / 1_000_000
                failedUid = last.uid
                if (batch === next) batch = null
                null
            }
            next.found = found
            deliver()
        }
    }

    /** Titres proches de ce qu'on a choisi d'écouter (voir [RadioTheme]). Une radio qui manque n'empêche pas les autres. */
    private suspend fun find(s: SessionSnapshot): Found {
        val start = RadioTheme.start(s)
        val all = start.chosen + start.heard
        val gate = Semaphore(3)
        val radios = coroutineScope {
            all.map { t ->
                async {
                    gate.withPermit {
                        try { Result.success(catalog.radio(seedFor(t))) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
                    }
                }
            }.awaitAll()
        }
        if (radios.all { it.isFailure }) throw radios.first().exceptionOrNull()!!
        val seeds = all.zip(radios).mapNotNull { (t, r) ->
            r.getOrNull()?.takeIf { it.isNotEmpty() }?.let { Recommend.Seed(t, t.artist, Explored(radio = it)) }
        }
        val (chosen, heard) = seeds.partition { it.track in start.chosen }
        val radio = RadioTheme.merge(RadioTheme.coherent(chosen, heard)).filterNot { Recommend.isHiddenArtist(it, hiddenArtists()) }
        val mine = if (subscriptions != null && preferMyArtists() && radio.isNotEmpty()) {
            try { subscriptions.radioPicks(all.first(), radio, known(s), BATCH / MINE_EVERY) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        } else emptyList()
        return Found(radio, mine)
    }

    private fun known(s: SessionSnapshot) = (s.history + listOfNotNull(s.anchor.item) + s.queue).map { it.track.id }.toSet()

    /** Au dernier titre, ajoute la suite si elle est prête, puis fait le saut resté en attente. */
    private fun deliver() {
        val s = session.snapshot.value
        val current = s.anchor.item
        if (leaving != null && leaving != current?.uid) leaving = null
        if (current == null || !extends(s) || s.queue.isNotEmpty()) return
        val ready = batch?.takeIf { it.uid == current.uid && !it.used }
        val found = ready?.found
        if (found != null) {
            ready.used = true
            // Déjà entendu sous un autre identifiant (clip, réédition) : c'est le même morceau.
            val songs = (s.history + current).mapTo(HashSet()) { Recommend.songKey(it.track) }
            val tracks = LibraryMix.spreadArtists(RadioMix.mix(found.radio.filter { Recommend.songKey(it) !in songs }, found.mine, known(s) + hidden(), BATCH, MINE_EVERY))
            if (tracks.isNotEmpty()) session.send(Cmd.AddTracks(tracks, auto = true))
        } else if (failedUid != current.uid) return
        if (leaving == current.uid) { leaving = null; session.send(Cmd.Skip) }
    }

    /** Vrai si « suivant » doit attendre la suite du dernier titre. Sans suite possible, la file se termine comme avant. */
    private fun holdSkip(s: SessionSnapshot): Boolean {
        val current = s.anchor.item ?: return false
        if (!extends(s) || s.queue.isNotEmpty() || failedUid == current.uid) return false
        if (batch?.let { it.uid == current.uid && it.used } == true) return false
        leaving = current.uid
        scope.launch { deliver() }
        return true
    }

    /**
     * Identifiant YouTube Music d'où partir : le titre lui-même, ou pour un titre d'une source importée ou
     * un fichier du téléphone, le même enregistrement retrouvé sur YouTube Music.
     */
    private suspend fun seedFor(track: Track): String {
        if (!SourceTrackId.isSource(track.id) && !LocalTrackId.isLocal(track.id)) return track.id
        val target = TrackMatcher.Candidate(track.title, track.artist, track.durationMs)
        val found = catalog.search("${track.title} ${track.artist}", SearchFilter.SONGS).filterIsInstance<SongItem>().map { it.track }
        // À défaut du même enregistrement, le premier titre trouvé donne une radio proche.
        return (TrackMatcher.best(target, found) { TrackMatcher.Candidate(it.title, it.artist, it.durationMs) } ?: found.firstOrNull())?.id
            ?: error(tr(R.string.no_youtube_music_track_to_start_the))
    }

    private companion object {
        const val BATCH = 20
        /** Titres restants à partir desquels la suite se prépare : assez pour ne pas la rattraper en sautant vite. */
        const val AHEAD = 3
        const val TIMEOUT_MS = 10_000L
        /** Après une panne, on n'insiste pas à chaque mouvement de la file. */
        const val RETRY_MS = 10_000L
        /** Un titre sur quatre vient d'un artiste suivi. */
        const val MINE_EVERY = 4
    }
}
