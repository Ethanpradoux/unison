package fr.lulu.unison.library

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.importer.ImportMatch
import fr.lulu.unison.model.Track
import kotlin.math.pow

/** Types d'endroits d'où l'on lance une écoute. */
object ContextKind {
    const val PLAYLIST = "playlist"
    const val ALBUM = "album"
    /** Playlist YouTube Music (pas une playlist de la bibliothèque). */
    const val YT_PLAYLIST = "ytplaylist"
    const val ARTIST = "artist"
    const val FAVORITES = "favorites"
    const val MOST_PLAYED = "most"
    const val DOWNLOADS = "downloads"
    /** Playlist intelligente (voir [SmartPlaylist]). */
    const val SMART = "smart"
}

/**
 * D'où vient une écoute : une playlist, un album, un artiste, les favoris… [key] l'identifie (« p:12 », « c:MPRE… »,
 * « a:UC… », « fav »…), le reste sert à l'afficher.
 */
data class PlayContext(
    val key: String,
    val kind: String,
    val title: String,
    val subtitle: String = "",
    val thumbnail: String = "",
) {
    /** Une simple marque (« ~… »), qui n'est pas un endroit à montrer sur l'accueil. */
    val isMark: Boolean get() = key.startsWith("~")

    /**
     * Nom à afficher. [title] est gardé sur le téléphone avec l'écoute : pour les endroits que l'app nomme elle-même,
     * il serait resté dans la langue d'alors.
     */
    val displayTitle: String
        get() = when (key) {
            "fav" -> tr(R.string.favorites)
            "most" -> tr(R.string.most_played)
            "dl" -> tr(R.string.download_channel)
            "~hot" -> tr(R.string.on_repeat)
            "~discover" -> tr(R.string.discover)
            "~mix" -> tr(R.string.your_mix)
            "~missed" -> tr(R.string.its_been_a_while)
            "~loved" -> tr(R.string.songs_you_love)
            else -> SmartPlaylist.of(key.substringAfter("s:", "").ifEmpty { null })?.let { tr(it.title) } ?: title
        }

    /** Identifiant de la page (pid d'une playlist, browseId d'un album ou d'un artiste). */
    val id: String get() = key.substringAfter(':')

    companion object {
        fun playlist(pid: Long, name: String, cover: String? = null, subtitle: String = "") =
            PlayContext("p:$pid", ContextKind.PLAYLIST, name, subtitle, cover.orEmpty())

        fun collection(browseId: String, title: String, subtitle: String, thumbnail: String, isAlbum: Boolean) =
            PlayContext("c:$browseId", if (isAlbum) ContextKind.ALBUM else ContextKind.YT_PLAYLIST, title, subtitle, thumbnail)

        fun artist(browseId: String, name: String, thumbnail: String) = PlayContext("a:$browseId", ContextKind.ARTIST, name, "", thumbnail)

        val Favorites get() = PlayContext("fav", ContextKind.FAVORITES, tr(R.string.favorites))
        val MostPlayed get() = PlayContext("most", ContextKind.MOST_PLAYED, tr(R.string.most_played))
        val Downloads get() = PlayContext("dl", ContextKind.DOWNLOADS, tr(R.string.download_channel))

        fun smart(kind: SmartPlaylist, cover: String? = null, subtitle: String = "") =
            PlayContext("s:${kind.id}", ContextKind.SMART, tr(kind.title), subtitle, cover.orEmpty())

        /** Marque des titres venus de la radio automatique : ni d'un contexte, ni lancés seuls. */
        const val RADIO = "~radio"

        /** Marque des titres écoutés sur un autre appareil : on ne sait pas d'où ils ont été lancés. */
        const val ELSEWHERE = "~device"

        /**
         * Le reste d'une file lancée sans endroit précis (mix, suggestions, résultats de recherche) : ces titres
         * se sont enchaînés, personne ne les a lancés seuls.
         */
        val Queue = mark("queue", "")

        /** File lancée d'un mix ou d'une rangée de suggestions : elle a un nom, mais pas de page. */
        fun mark(name: String, title: String) = PlayContext("~$name", "queue", title)
    }
}

/**
 * Score « récent et fréquent » : une chaleur qui gagne 1 à chaque écoute et perd la moitié de sa valeur chaque
 * semaine. Une seule valeur et sa date suffisent, sans garder chaque écoute.
 */
object Frecency {
    const val HALF_LIFE_MS = 7 * 24 * 3_600_000L

    /** Deux écoutes d'un même contexte à moins de ce délai n'en font qu'une (une playlist enchaînée compte une fois). */
    const val SESSION_GAP_MS = 30 * 60_000L

    /** Temps passé sur un titre avant qu'il entre dans l'historique. */
    const val HEARD_MS = 2_000L

    /** Temps passé sur un titre avant qu'il compte comme écouté. */
    const val LISTEN_MS = 30_000L

    /** Temps à passer sur un titre de [durationMs] pour qu'il compte : la moitié d'un titre court, 30 s si la durée est inconnue (0). */
    fun listenMs(durationMs: Long): Long = if (durationMs <= 0) LISTEN_MS else (durationMs / 2).coerceIn(HEARD_MS, LISTEN_MS)

    fun at(heat: Double, heatAt: Long, now: Long): Double {
        if (heat <= 0.0) return 0.0
        val age = (now - heatAt).coerceAtLeast(0L).toDouble()
        return heat * 0.5.pow(age / HALF_LIFE_MS)
    }

    /** Un titre que la radio automatique a enchaîné dit moins de choses qu'un titre choisi. */
    const val RADIO_GAIN = 0.3

    /** Ce que perd un titre passé avant d'avoir été vraiment écouté. */
    const val SKIP_COST = 0.5

    fun bump(heat: Double, heatAt: Long, now: Long, gain: Double = 1.0): Double = at(heat, heatAt, now) + gain

    fun skip(heat: Double, heatAt: Long, now: Long): Double = (at(heat, heatAt, now) - SKIP_COST).coerceAtLeast(0.0)

    /**
     * Nouvel état d'un contexte qu'on vient d'écouter : sa date avance toujours, sa chaleur seulement si la
     * précédente écoute date de plus de [SESSION_GAP_MS].
     */
    fun touch(row: PlayContextRow?, ctx: PlayContext, now: Long): PlayContextRow {
        if (row == null) return PlayContextRow(ctx.key, ctx.kind, ctx.title, ctx.subtitle, ctx.thumbnail, now, 1.0, now)
        val fresh = now - row.lastAt >= SESSION_GAP_MS
        return row.copy(
            kind = ctx.kind, title = ctx.title, subtitle = ctx.subtitle, thumbnail = ctx.thumbnail, lastAt = now,
            heat = if (fresh) bump(row.heat, row.heatAt, now) else row.heat,
            heatAt = if (fresh) now else row.heatAt,
        )
    }
}

/** Ce que montre « Réécouter » : un endroit (album, playlist, artiste) ou un titre lancé seul. */
sealed interface RewindItem {
    val at: Long
    val key: String

    data class Place(val context: PlayContext, override val at: Long) : RewindItem {
        override val key get() = context.key
    }

    data class Song(val track: Track, override val at: Long) : RewindItem {
        override val key get() = "t:" + track.id
    }
}

/** Choix de l'accueil à partir de ce qu'on écoute : sans réseau ni base, pour être testé. */
object HomeRank {
    /** Les contextes qui restent valables même sans figurer dans la bibliothèque (un album écouté sans l'enregistrer). */
    private val standalone = setOf(ContextKind.ALBUM, ContextKind.YT_PLAYLIST, ContextKind.ARTIST)

    /**
     * Contextes encore valables, avec les informations à jour de [live] (nom d'une playlist renommée, nombre de
     * titres). Une playlist supprimée ou des favoris vidés disparaissent.
     */
    fun valid(rows: List<PlayContextRow>, live: Map<String, PlayContext>): List<Pair<PlayContext, PlayContextRow>> =
        rows.mapNotNull { row ->
            val ctx = live[row.key] ?: if (row.kind in standalone) row.toContext() else null
            ctx?.let { it to row }
        }

    /**
     * Raccourcis du haut de l'accueil : les plus chauds, avec toujours les [recent] derniers écoutés,
     * du plus récent au plus ancien. Sans assez d'écoutes, [cold] complète dans son ordre.
     * Un artiste essayé une seule fois n'y a pas sa place, sauf s'il est suivi ([followed], des browseId).
     */
    fun shortcuts(
        rows: List<PlayContextRow>,
        live: Map<String, PlayContext>,
        cold: List<PlayContext>,
        now: Long,
        followed: Set<String> = emptySet(),
        slots: Int = 6,
        recent: Int = 2,
    ): List<PlayContext> {
        val heard = valid(rows, live).filter { (ctx, row) -> ctx.kind != ContextKind.ARTIST || ctx.id in followed || cameBack(row) }
        val latest = heard.sortedByDescending { it.second.lastAt }.take(recent)
        val hottest = heard.sortedByDescending { Frecency.at(it.second.heat, it.second.heatAt, now) }
        val chosen = (latest + hottest).distinctBy { it.first.key }.take(slots)
            .sortedByDescending { it.second.lastAt }.map { it.first }
        val keys = chosen.mapTo(HashSet()) { it.key }
        return chosen + cold.filter { keys.add(it.key) }.take(slots - chosen.size)
    }

    /** Lancé lors d'au moins deux séances : la première donne une chaleur de 1, chaque retour en ajoute à ce qu'il en reste. */
    private fun cameBack(row: PlayContextRow): Boolean = row.heat > 1.0

    /**
     * Garde la place des raccourcis déjà affichés ([old], leurs clés) : un raccourci qu'on vient de toucher ne
     * saute pas sous le doigt. Ceux qui disparaissent laissent leur place aux nouveaux, dans l'ordre de [new].
     */
    fun keepOrder(old: List<String>?, new: List<PlayContext>): List<PlayContext> {
        if (old.isNullOrEmpty()) return new
        val byKey = new.associateBy { it.key }
        val fresh = ArrayDeque(new.filter { it.key !in old })
        val out = old.mapNotNull { k -> byKey[k] ?: fresh.removeFirstOrNull() }.toMutableList()
        out += fresh
        return out
    }

    /**
     * « Réécouter » : les endroits écoutés (sauf [exclude], déjà en raccourci) et les titres lancés seuls, du plus
     * récent au plus ancien. Les titres d'une playlist ou de la radio n'y sont pas : ils y seraient par dizaines.
     */
    fun rewind(
        rows: List<PlayContextRow>,
        live: Map<String, PlayContext>,
        history: List<HistoryRow>,
        exclude: Set<String>,
        limit: Int = 12,
    ): List<RewindItem> {
        val places = valid(rows, live)
            .filter { (ctx, _) -> ctx.key !in exclude && ctx.kind in placeKinds }
            .map { (ctx, row) -> RewindItem.Place(ctx, row.lastAt) }
        val songs = history.filter { it.ctx == null }.map { RewindItem.Song(it.track.toTrack(), it.playedAt) }
        return (places + songs).sortedByDescending { it.at }.distinctBy { it.key }.take(limit)
    }

    private val placeKinds = setOf(ContextKind.PLAYLIST, ContextKind.ALBUM, ContextKind.YT_PLAYLIST, ContextKind.ARTIST, ContextKind.SMART)
}

/** Artistes suivis rangés selon ce qu'on écoute d'eux. */
object ArtistRank {
    /**
     * Chaleur de chaque artiste suivi (par browseId) : celle de ses titres dans l'historique, plus celle de sa
     * page quand on l'a lancée.
     */
    fun scores(subs: List<SubscriptionRow>, history: List<HistoryRow>, rows: List<PlayContextRow>, now: Long): Map<String, Double> {
        if (subs.isEmpty()) return emptyMap()
        val byName = subs.groupBy { ImportMatch.norm(it.name) }
        val out = HashMap<String, Double>()
        for (h in history) {
            val heat = Frecency.at(h.heat, h.heatAt, now)
            if (heat <= 0.0) continue
            for (name in ImportMatch.artists(h.track.artist).map { ImportMatch.norm(it) }.distinct()) {
                byName[name]?.forEach { s -> out[s.browseId] = (out[s.browseId] ?: 0.0) + heat }
            }
        }
        for (r in rows) {
            if (r.kind != ContextKind.ARTIST) continue
            val id = r.key.substringAfter(':')
            if (subs.any { it.browseId == id }) out[id] = (out[id] ?: 0.0) + Frecency.at(r.heat, r.heatAt, now)
        }
        return out
    }

    /**
     * Ordre du fil : les plus écoutés d'abord, puis les autres dans l'ordre d'abonnement. [pick] retient les
     * [top] premiers écoutés et complète au hasard, pour la découverte.
     */
    fun order(subs: List<SubscriptionRow>, scores: Map<String, Double>): List<SubscriptionRow> {
        val (heard, rest) = subs.partition { (scores[it.browseId] ?: 0.0) > 0.0 }
        return heard.sortedByDescending { scores[it.browseId] } + rest
    }

    fun pick(subs: List<SubscriptionRow>, scores: Map<String, Double>, max: Int, top: Int = 5, random: kotlin.random.Random = kotlin.random.Random): List<SubscriptionRow> {
        val ordered = order(subs, scores)
        val heard = ordered.filter { (scores[it.browseId] ?: 0.0) > 0.0 }.take(top)
        // Sans écoutes, les plus récemment suivis gardent leur place, comme avant.
        val first = heard.ifEmpty { subs.take(3) }
        return (first + subs.filter { it !in first }.shuffled(random)).take(max)
    }
}

fun PlayContextRow.toContext() = PlayContext(key, kind, title, subtitle, thumbnail)
