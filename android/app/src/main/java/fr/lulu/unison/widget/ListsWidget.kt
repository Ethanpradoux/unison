package fr.lulu.unison.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.ui.screens.icon

/** « Tes playlists » : les favoris et les playlists intelligentes ; toucher une tuile lance la musique. */
class ListsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context) { drawLists() }
}

/** Une tuile : [key] dit à [WidgetActions] ce qu'il faut lancer. */
data class ListTile(val key: String, @param:StringRes val title: Int, @param:DrawableRes val icon: Int, @param:DrawableRes val background: Int) {
    companion object {
        const val FAVORITES = "favorites"

        fun all(hasFavorites: Boolean, smart: Collection<SmartPlaylist>): List<ListTile> = buildList {
            if (hasFavorites) add(ListTile(FAVORITES, R.string.favorites, R.drawable.ic_heart_fill, R.drawable.widget_tile_favorites))
            smart.forEach { add(ListTile(it.id, it.title, it.icon, it.background)) }
        }

        private val SmartPlaylist.background: Int
            get() = when (this) {
                SmartPlaylist.Month -> R.drawable.widget_tile_month
                SmartPlaylist.Forgotten -> R.drawable.widget_tile_forgotten
                SmartPlaylist.Discoveries -> R.drawable.widget_tile_discoveries
                SmartPlaylist.Classics -> R.drawable.widget_tile_classics
                SmartPlaylist.Night -> R.drawable.widget_tile_night
                SmartPlaylist.Unplayed -> R.drawable.widget_tile_unplayed
            }
    }
}

internal object ListsWidgetViews {
    private const val TILE_WIDTH = 120f
    private const val TILE_HEIGHT = 56f

    fun build(context: Context, tiles: List<ListTile>): RemoteViews {
        if (tiles.isEmpty()) return grid(context, emptyList(), 1)
        val sizes = LinkedHashMap<SizeF, RemoteViews>()
        for (columns in 1..3) for (rows in 1..4) {
            // Pas de grille plus grande que le nombre de tuiles : elle ne montrerait rien de plus.
            if (columns > tiles.size || (rows - 1) * columns >= tiles.size) continue
            sizes[SizeF(columns * TILE_WIDTH - 10, rows * TILE_HEIGHT - 6)] = grid(context, tiles.take(columns * rows), columns)
        }
        return RemoteViews(sizes)
    }

    private fun grid(context: Context, tiles: List<ListTile>, columns: Int) = RemoteViews(context.packageName, R.layout.widget_lists).apply {
        setOnClickPendingIntent(android.R.id.background, WidgetActions.openApp(context))
        setTextViewText(R.id.widget_empty, tr(R.string.widget_lists_empty))
        setViewVisibility(R.id.widget_empty, if (tiles.isEmpty()) View.VISIBLE else View.GONE)
        removeAllViews(R.id.widget_rows)
        for (line in tiles.chunked(columns)) {
            val row = RemoteViews(context.packageName, R.layout.widget_lists_row)
            row.removeAllViews(R.id.widget_tiles)
            for (tile in line) row.addView(R.id.widget_tiles, view(context, tile))
            addView(R.id.widget_rows, row)
        }
    }

    private fun view(context: Context, tile: ListTile) = RemoteViews(context.packageName, R.layout.widget_lists_tile).apply {
        setInt(R.id.widget_tile, "setBackgroundResource", tile.background)
        setImageViewResource(R.id.widget_tile_icon, tile.icon)
        setImageViewResource(R.id.widget_tile_ghost, tile.icon)
        setTextViewText(R.id.widget_tile_title, tr(tile.title))
        setOnClickPendingIntent(R.id.widget_tile, WidgetActions.intent(context, WidgetActions.PLAY_LIST, tile.key))
    }
}
