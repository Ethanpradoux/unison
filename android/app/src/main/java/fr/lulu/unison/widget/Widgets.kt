package fr.lulu.unison.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.util.LruCache
import android.widget.RemoteViews
import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.library.Library
import fr.lulu.unison.library.SmartPlaylistStore
import fr.lulu.unison.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Tient les widgets à jour tant que l'app tourne. Sans widget posé, rien n'est calculé ni chargé. */
@OptIn(ExperimentalCoroutinesApi::class)
class Widgets(
    private val context: Context,
    private val sessions: SessionManager,
    private val library: Library,
    private val smart: SmartPlaylistStore,
    private val scope: CoroutineScope,
) {
    private val manager: AppWidgetManager? = AppWidgetManager.getInstance(context)
    private val covers = LruCache<String, Bitmap>(12)
    private var backdrop: Pair<String, Bitmap>? = null

    /** Un widget de chaque sorte est-il posé ? Relu quand Android demande un premier dessin. */
    private val playerPlaced = MutableStateFlow(false)
    private val listsPlaced = MutableStateFlow(false)

    private val player: Flow<PlayerWidgetState> =
        combine(sessions.snapshot, library.favoriteIds) { s, favorites -> PlayerWidgetState.of(s, favorites) }.distinctUntilChanged()
    private val tiles: Flow<List<ListTile>> =
        combine(library.favoriteIds, smart.lists) { favorites, lists -> ListTile.all(favorites.isNotEmpty(), lists.keys) }.distinctUntilChanged()

    fun start() {
        checkPlaced()
        follow(playerPlaced, player, ::showPlayer)
        follow(listsPlaced, tiles, ::showLists)
    }

    private fun <T> follow(placed: Flow<Boolean>, states: Flow<T>, show: suspend (T) -> Unit) = scope.launch {
        combine(placed.flatMapLatest { if (it) states else emptyFlow() }, Texts.locale) { state, _ -> state }.collectLatest { state ->
            try {
                show(state)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "mise à jour", e)
            }
        }
    }

    private fun checkPlaced() {
        playerPlaced.value = count(PlayerWidget::class.java) > 0
        listsPlaced.value = count(ListsWidget::class.java) > 0
    }

    private fun count(widget: Class<*>) = runCatching { manager?.getAppWidgetIds(ComponentName(context, widget))?.size }.getOrNull() ?: 0

    /** Android demande un dessin : widget qu'on vient de poser, téléphone redémarré, app mise à jour. */
    suspend fun drawPlayer() { checkPlaced(); showPlayer(player.first()) }
    suspend fun drawLists() { checkPlaced(); showLists(tiles.first()) }

    private fun push(widget: Class<*>, views: RemoteViews) {
        // Le dernier widget a pu être retiré entre-temps.
        if (count(widget) == 0) return checkPlaced()
        manager?.updateAppWidget(ComponentName(context, widget), views)
    }

    private fun showLists(tiles: List<ListTile>) = push(ListsWidget::class.java, ListsWidgetViews.build(context, tiles))

    private suspend fun showPlayer(state: PlayerWidgetState) {
        // Les boutons suivent tout de suite ; une pochette lente à venir (réseau) arrive ensuite.
        val quick = withTimeoutOrNull(QUICK_MS) { art(state) }
        push(PlayerWidget::class.java, PlayerWidgetViews.build(context, state, quick ?: ready(state)))
        if (quick == null) push(PlayerWidget::class.java, PlayerWidgetViews.build(context, state, withTimeoutOrNull(SLOW_MS) { art(state) } ?: ready(state)))
    }

    private suspend fun art(state: PlayerWidgetState): PlayerWidgetArt = coroutineScope {
        val main = async {
            val url = state.track?.cover ?: return@async
            val cover = load(url, COVER_PX) ?: return@async
            if (backdrop?.first != url) backdrop = url to WidgetArt.backdrop(cover)
        }
        state.next.map { async { load(it.track.cover, THUMB_PX) } }.awaitAll()
        main.await()
        ready(state)
    }

    /** Ce qui est déjà chargé, sans attendre. */
    private fun ready(state: PlayerWidgetState): PlayerWidgetArt {
        val url = state.track?.cover.orEmpty()
        return PlayerWidgetArt(
            cover = covers["$COVER_PX $url"],
            backdrop = backdrop?.takeIf { it.first == url }?.second,
            next = state.next.mapNotNull { n -> covers["$THUMB_PX ${n.track.cover}"]?.let { n.track.cover to it } }.toMap(),
        )
    }

    private suspend fun load(url: String, px: Int): Bitmap? {
        val key = "$px $url"
        return covers[key] ?: WidgetArt.cover(context, url, px)?.also { covers.put(key, it) }
    }

    private companion object {
        const val TAG = "UnisonWidget"
        /** Un widget est envoyé au lanceur avec ses images : assez grandes pour être nettes, pas plus. */
        const val COVER_PX = 480
        const val THUMB_PX = 120
        const val QUICK_MS = 400L
        const val SLOW_MS = 10_000L
    }
}
