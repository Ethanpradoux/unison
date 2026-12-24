package fr.lulu.unison.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.R
import fr.lulu.unison.UnisonApp
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.importer.ImportArtists
import fr.lulu.unison.library.SubscriptionRow
import fr.lulu.unison.onboarding.Onboarding
import fr.lulu.unison.onboarding.OnboardingFlow
import fr.lulu.unison.onboarding.OnboardingStart
import fr.lulu.unison.onboarding.OnboardingStep
import fr.lulu.unison.youtube.ArtistItem
import fr.lulu.unison.youtube.SearchFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

sealed interface OnboardingGate {
    /** On ne sait pas encore s'il faut la montrer : l'accueil reste caché, pour ne pas apparaître un instant. */
    data object Undecided : OnboardingGate
    data object Closed : OnboardingGate
    data class Open(val flow: OnboardingFlow) : OnboardingGate
}

/** La présentation de l'app : l'écran en cours et les artistes choisis, gardés si Android ferme l'app entre-temps. */
class OnboardingViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as UnisonApp).graph
    private val artistsSerializer = ListSerializer(ArtistItem.serializer())

    private val _gate = MutableStateFlow(
        saved.get<String>(FLOW)?.let { OnboardingGate.Open(OnboardingFlow.valueOf(it)) } ?: OnboardingGate.Undecided,
    )
    val gate: StateFlow<OnboardingGate> = _gate.asStateFlow()

    private val _step = MutableStateFlow(saved.get<String>(STEP)?.let(OnboardingStep::valueOf) ?: OnboardingStep.WELCOME)
    val step: StateFlow<OnboardingStep> = _step.asStateFlow()

    /** Pochette du lecteur choisie, pas encore enregistrée ; null : le réglage actuel. */
    val fullCover: StateFlow<Boolean?> = saved.getStateFlow<Boolean?>(COVER, null)
    fun pickCover(full: Boolean) { saved[COVER] = full }

    private val _picks = MutableStateFlow(restorePicks())
    val picks: StateFlow<List<ArtistItem>> = _picks.asStateFlow()

    private val _grid = MutableStateFlow(_picks.value)
    val grid: StateFlow<List<ArtistItem>> = _grid.asStateFlow()

    /** Artistes suivis avant d'ouvrir la présentation : inutile de les proposer de nouveau. */
    private val _followed = MutableStateFlow<Set<String>>(emptySet())
    val followed: StateFlow<Set<String>> = _followed.asStateFlow()

    /** Résultats de la recherche ; null tant qu'on n'a rien cherché. */
    private val _results = MutableStateFlow<Load<List<ArtistItem>>?>(null)
    val results: StateFlow<Load<List<ArtistItem>>?> = _results.asStateFlow()
    private var searchJob: Job? = null
    private val similar = HashSet<String>()
    private var decided = false

    /** À l'ouverture de l'app. [openedByLink] : un lien reçu passe devant, la présentation attendra la prochaine fois. */
    fun decide(openedByLink: Boolean) {
        if (decided || _gate.value != OnboardingGate.Undecided) return
        decided = true
        viewModelScope.launch {
            val flow = try {
                // Seule la présentation a besoin de lire la bibliothèque avant le premier affichage.
                if (Onboarding.start(graph.prefs.onboardingDone.first(), openedByLink) != OnboardingStart.OPEN) {
                    _gate.value = OnboardingGate.Closed
                    return@launch
                }
                val followed = graph.library.allSubscriptions().size
                val history = graph.library.history.first().size
                val empty = followed == 0 && history == 0 && graph.library.entries().isEmpty()
                Onboarding.flowFor(empty, Onboarding.needsTaste(followed, history, graph.library.favorites.first().size))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "présentation ignorée", e)
                null
            }
            if (flow == null) _gate.value = OnboardingGate.Closed else open(flow)
        }
    }

    fun open(flow: OnboardingFlow) {
        saved[COVER] = null
        setPicks(emptyList())
        _grid.value = emptyList()
        similar.clear()
        setChecked(emptySet())
        setRefused(emptySet())
        clearSearch()
        go(flow.steps(BuildConfig.FOSS).first())
        saved[FLOW] = flow.name
        _gate.value = OnboardingGate.Open(flow)
        if (OnboardingStep.ARTISTS in flow.steps(BuildConfig.FOSS)) loadArtists()
    }

    fun next() {
        val steps = (_gate.value as? OnboardingGate.Open)?.flow?.steps(BuildConfig.FOSS) ?: return
        if (_step.value == OnboardingStep.ARTISTS) follow()
        go(steps.getOrNull(steps.indexOf(_step.value) + 1) ?: return close())
    }

    /** « Passer » : aux artistes, ceux qui étaient cochés ne sont pas suivis. */
    fun skip() {
        if (_step.value == OnboardingStep.ARTISTS) setPicks(emptyList())
        next()
    }

    /** Écran précédent. Depuis la fin ou le premier écran d'une version courte, on sort. */
    fun back() {
        val steps = (_gate.value as? OnboardingGate.Open)?.flow?.steps(BuildConfig.FOSS) ?: return
        val i = steps.indexOf(_step.value)
        if (_step.value == OnboardingStep.DONE || i <= 0) close() else go(steps[i - 1])
    }

    /** Déjà un compte : sa bibliothèque arrive par la synchro, il ne manque que les artistes, gardés sur chaque appareil. */
    fun signedIn() {
        if (_step.value != OnboardingStep.WELCOME) return
        saved[FLOW] = OnboardingFlow.SIGNED_IN.name
        _gate.value = OnboardingGate.Open(OnboardingFlow.SIGNED_IN)
        next()
    }

    fun close() {
        saved.remove<String>(FLOW)
        _gate.value = OnboardingGate.Closed
        viewModelScope.launch { graph.prefs.setOnboardingDone() }
    }

    /** Un lien reçu passe devant : la présentation reviendra à la prochaine ouverture si elle n'a jamais été finie. */
    fun postpone() {
        if (_gate.value == OnboardingGate.Closed) return
        decided = true
        saved.remove<String>(FLOW)
        _gate.value = OnboardingGate.Closed
    }

    private fun go(step: OnboardingStep) {
        saved[STEP] = step.name
        _step.value = step
    }

    // --- Artistes ---

    private val _loading = MutableStateFlow(false)
    /** Les premiers artistes arrivent ; sinon, une grille vide veut dire qu'ils n'ont pas pu être chargés. */
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** Demandés dès l'ouverture : ils sont prêts quand on arrive à leur écran. */
    fun loadArtists() {
        if (_loading.value) return
        _loading.value = true
        viewModelScope.launch {
            try {
                _followed.value = graph.library.allSubscriptions().mapTo(HashSet()) { it.browseId }
                offerImported()
                val charts = withTimeoutOrNull(CHARTS_MS) { graph.catalog.chartArtists(listOf(Onboarding.LOCAL_CHART) + Onboarding.WORLD_CHARTS) } ?: return@launch
                val artists = Onboarding.starters(charts.first(), charts.drop(1)).filter { it.browseId !in _followed.value }
                _grid.update { g -> (g + artists).distinctBy { it.browseId }.take(GRID_MAX) }
            } finally { _loading.value = false }
        }
    }

    fun toggle(artist: ArtistItem) {
        if (_picks.value.any { it.browseId == artist.browseId }) {
            setPicks(_picks.value.filterNot { it.browseId == artist.browseId })
            setRefused(refused + artist.browseId)
            return
        }
        setRefused(refused - artist.browseId)
        setPicks(_picks.value + artist)
        // Trouvé par la recherche : il rejoint le début de la grille, où l'on revient.
        if (_grid.value.none { it.browseId == artist.browseId }) _grid.update { listOf(artist) + it }
        clearSearch()
        if (!similar.add(artist.browseId)) return
        viewModelScope.launch {
            val close = try {
                graph.catalog.artist(artist.browseId).sections.flatMap { it.items }.filterIsInstance<ArtistItem>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Seulement des suggestions en plus : rien à signaler, un nouvel appui réessaiera.
                Log.i(TAG, "artistes proches indisponibles (${e::class.simpleName})")
                similar.remove(artist.browseId)
                return@launch
            }
            _grid.update { Onboarding.insertSimilar(it, artist.browseId, close, _followed.value) }
        }
    }

    fun search(query: String) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.isEmpty()) { _results.value = null; return }
        searchJob = viewModelScope.launch {
            delay(300)
            _results.value = Load.Loading
            _results.value = try {
                Load.Ready(graph.catalog.search(q, SearchFilter.ARTISTS).filterIsInstance<ArtistItem>().filter { it.browseId !in _followed.value })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Load.Failed(tr(R.string.check_your_connection_then_try_again))
            }
        }
    }

    // --- Artistes de l'import ---

    private val imported = MutableStateFlow<List<ArtistItem>>(emptyList())
    private val foundByName = HashMap<String, ArtistItem>()
    /** Cochés d'office, et décochés à la main. */
    private var checked: Set<String> = saved.get<ArrayList<String>>(CHECKED).orEmpty().toSet()
    private var refused: Set<String> = saved.get<ArrayList<String>>(REFUSED).orEmpty().toSet()

    init {
        viewModelScope.launch {
            graph.importer.artistCounts.collect { counts ->
                val names = ImportArtists.top(counts, Onboarding.IMPORTED)
                graph.subscriptions.findArtists(names.filter { it !in foundByName }).forEach { (name, a) -> if (a != null) foundByName[name] = a }
                imported.value = names.mapNotNull { foundByName[it] }.distinctBy { it.browseId }
                offerImported()
            }
        }
        // Un fichier peut contenir des artistes suivis : l'import les suit lui-même, inutile de les proposer.
        viewModelScope.launch {
            graph.library.subscriptions.collect { rows ->
                if (!choosing()) return@collect
                _followed.value = rows.mapTo(HashSet()) { it.browseId }
                _grid.update { g -> g.filter { a -> a.browseId !in _followed.value || _picks.value.any { it.browseId == a.browseId } } }
            }
        }
    }

    private fun choosing() = _gate.value is OnboardingGate.Open && _step.value != OnboardingStep.DONE

    /** En tête de la grille, les premiers déjà cochés. */
    private fun offerImported() {
        val fresh = imported.value.filter { it.browseId !in _followed.value }
        if (fresh.isEmpty() || !choosing()) return
        _grid.update { g -> (fresh + g).distinctBy { it.browseId } }
        val more = Onboarding.precheck(fresh, _picks.value.mapTo(HashSet()) { it.browseId }, checked, refused)
        if (more.isEmpty()) return
        setChecked(checked + more.map { it.browseId })
        setPicks(_picks.value + more)
    }

    private fun setChecked(ids: Set<String>) { checked = ids; saved[CHECKED] = ArrayList(ids) }
    private fun setRefused(ids: Set<String>) { refused = ids; saved[REFUSED] = ArrayList(ids) }

    // Reprise après la mort de l'app : la grille n'est pas gardée, seulement les choix.
    init { if ((_gate.value as? OnboardingGate.Open)?.flow?.steps(BuildConfig.FOSS)?.contains(OnboardingStep.ARTISTS) == true) loadArtists() }

    private fun clearSearch() { searchJob?.cancel(); _results.value = null }

    /** En une seule écriture : l'accueil se recalcule à chaque changement de la liste. */
    private fun follow() {
        val rows = _picks.value.map { SubscriptionRow(it.browseId, it.title, it.thumbnail, 0) }
        if (rows.isNotEmpty()) viewModelScope.launch { graph.library.subscribe(rows) }
    }

    private fun setPicks(list: List<ArtistItem>) {
        _picks.value = list
        saved[PICKS] = Json.encodeToString(artistsSerializer, list)
    }

    private fun restorePicks(): List<ArtistItem> =
        saved.get<String>(PICKS)?.let { runCatching { Json.decodeFromString(artistsSerializer, it) }.getOrNull() }.orEmpty()

    private companion object {
        const val TAG = "UnisonOnboarding"
        const val FLOW = "onboarding_flow"
        const val STEP = "onboarding_step"
        const val PICKS = "onboarding_picks"
        const val COVER = "onboarding_full_cover"
        const val CHECKED = "onboarding_checked"
        const val REFUSED = "onboarding_refused"
        const val GRID_MAX = 60
        const val CHARTS_MS = 15_000L
    }
}
