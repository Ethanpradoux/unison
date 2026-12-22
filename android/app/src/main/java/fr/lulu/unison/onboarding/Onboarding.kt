package fr.lulu.unison.onboarding

import fr.lulu.unison.youtube.ArtistItem

/** Les écrans de la présentation, dans l'ordre. */
enum class OnboardingStep { WELCOME, PROFILE, IMPORT, ARTISTS, DONE }

/** La présentation entière au premier lancement, ou seulement le choix des artistes depuis l'accueil. */
enum class OnboardingFlow(val steps: List<OnboardingStep>) {
    FULL(OnboardingStep.entries),
    SHORT(listOf(OnboardingStep.ARTISTS, OnboardingStep.DONE)),
}

/** Ce qu'on fait de la présentation à l'ouverture de l'app. */
enum class OnboardingStart { OPEN, LATER, NEVER }

/** Règles de la présentation, sans Android ni réseau, pour être testées. */
object Onboarding {
    const val ENOUGH_ARTISTS = 3
    private const val ENOUGH_HISTORY = 5
    private const val ENOUGH_FAVORITES = 3
    private const val SIMILAR = 2
    private const val LOCAL_EVERY = 4
    /** Artistes tirés d'un import : proposés, et cochés d'avance. */
    const val IMPORTED = 12
    private const val PRECHECKED = 6

    /** Le classement de l'utilisateur, puis ceux qui servent à trouver les artistes connus partout. */
    const val LOCAL_CHART = "FR"
    val WORLD_CHARTS = listOf("US", "GB", "DE", "AU", "NL", "SE")

    /**
     * L'accueil manque-t-il de quoi deviner les goûts ? Les playlists ne comptent pas : les recommandations ne
     * partent que des écoutes, des favoris et des artistes suivis (voir Recommend.seeds).
     */
    fun needsTaste(followed: Int, history: Int, favorites: Int): Boolean =
        followed < ENOUGH_ARTISTS && history < ENOUGH_HISTORY && favorites < ENOUGH_FAVORITES

    /** Une bibliothèque déjà remplie (mise à jour de l'app) n'a pas besoin de présentation ; un lien reçu passe devant. */
    fun start(done: Boolean, libraryEmpty: Boolean, openedByLink: Boolean): OnboardingStart = when {
        done || !libraryEmpty -> OnboardingStart.NEVER
        openedByLink -> OnboardingStart.LATER
        else -> OnboardingStart.OPEN
    }

    /**
     * Les premiers artistes proposés : ceux qui figurent dans les classements d'au moins deux pays, les plus partagés
     * d'abord, et un artiste de [local] sur quatre. Le classement mondial de YouTube, lui, suit le nombre d'habitants
     * plus que la notoriété : une vingtaine de ses quarante artistes ne sont connus qu'en Inde.
     */
    fun starters(local: List<ArtistItem>, world: List<List<ArtistItem>>): List<ArtistItem> {
        class Entry(val artist: ArtistItem) { var countries = 0; var best = Int.MAX_VALUE }
        val entries = LinkedHashMap<String, Entry>()
        for (chart in world) chart.forEachIndexed { rank, a ->
            val e = entries.getOrPut(a.browseId) { Entry(a) }
            e.countries++
            e.best = minOf(e.best, rank)
        }
        val shared = entries.values.filter { it.countries >= 2 }.sortedWith(compareByDescending<Entry> { it.countries }.thenBy { it.best }).map { it.artist }
        val known = shared.mapTo(HashSet()) { it.browseId }
        val stars = ArrayDeque(shared)
        val locals = ArrayDeque(local.filter { it.browseId !in known })
        return buildList {
            while (stars.isNotEmpty() || locals.isNotEmpty()) {
                val turn = (size + 1) % LOCAL_EVERY == 0
                add(if ((turn && locals.isNotEmpty()) || stars.isEmpty()) locals.removeFirst() else stars.removeFirst())
            }
        }.distinctBy { it.browseId }
    }

    /**
     * Les artistes de l'import à cocher maintenant : les premiers de [imported], six en tout avec ceux déjà cochés
     * d'office ([checked]). Jamais ceux qu'on a décochés ([refused]), même quand l'import avance.
     */
    fun precheck(imported: List<ArtistItem>, picks: Set<String>, checked: Set<String>, refused: Set<String>): List<ArtistItem> =
        imported.take(PRECHECKED).filter { it.browseId !in picks && it.browseId !in checked && it.browseId !in refused }
            .take((PRECHECKED - checked.size).coerceAtLeast(0))

    /** Titre du dernier écran. Le profil porte le nom du téléphone tant qu'on n'en a pas choisi un : on ne l'appelle pas ainsi. */
    fun doneTitle(name: String, model: String?): String {
        val clean = name.trim()
        val phone = clean.isEmpty() || clean == "Mon téléphone" || clean == model?.take(24)?.trim()
        return if (phone) "C'est prêt\u00A0!" else "C'est prêt, $clean"
    }

    /** [grid] avec deux artistes proches juste après [picked] ; aucun n'y figure deux fois. */
    fun insertSimilar(grid: List<ArtistItem>, picked: String, similar: List<ArtistItem>, exclude: Set<String> = emptySet()): List<ArtistItem> {
        val at = grid.indexOfFirst { it.browseId == picked }
        if (at < 0) return grid
        val shown = grid.mapTo(HashSet()) { it.browseId }
        val fresh = similar.filter { it.browseId !in shown && it.browseId !in exclude }.distinctBy { it.browseId }.take(SIMILAR)
        return grid.take(at + 1) + fresh + grid.drop(at + 1)
    }
}
