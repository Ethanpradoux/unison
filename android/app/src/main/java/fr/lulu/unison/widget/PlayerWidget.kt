package fr.lulu.unison.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.graphics.Bitmap
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.model.QueueItem
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.model.Track
import fr.lulu.unison.playback.Gapless

/** « Lecture en cours » : la pochette, les commandes, et la suite de la file quand il y a la place. */
class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context) { drawPlayer() }
}

/** Ce que montre le widget de lecture. */
data class PlayerWidgetState(
    val track: Track? = null,
    val playing: Boolean = false,
    val favorite: Boolean = false,
    val canSkip: Boolean = false,
    val next: List<QueueItem> = emptyList(),
    /** Un blind test est en cours : montrer le titre donnerait la réponse. */
    val blind: Boolean = false,
) {
    companion object {
        const val MAX_NEXT = 4

        fun of(s: SessionSnapshot, favorites: Set<String>): PlayerWidgetState {
            if (s.blind != null) return PlayerWidgetState(blind = true)
            val track = s.anchor.item?.track ?: return PlayerWidgetState()
            return PlayerWidgetState(track, s.anchor.playing, track.id in favorites, Gapless.canSkip(s), s.queue.take(MAX_NEXT))
        }
    }
}

/** Images déjà prêtes ; ce qui manque est remplacé par le dessin de l'app. */
class PlayerWidgetArt(val cover: Bitmap? = null, val backdrop: Bitmap? = null, val next: Map<String, Bitmap> = emptyMap())

internal object PlayerWidgetViews {
    /** Une mise en page par taille : Android choisit la plus proche qui tient, même quand on redimensionne. Il en accepte seize au plus. */
    fun build(context: Context, state: PlayerWidgetState, art: PlayerWidgetArt): RemoteViews {
        val sizes = LinkedHashMap<SizeF, RemoteViews>()
        fun views(layout: Int) = RemoteViews(context.packageName, layout).apply { fill(context, state, art, small = layout == R.layout.widget_player_small) }
        sizes[SizeF(110f, 40f)] = views(R.layout.widget_player_strip).apply { hide(R.id.widget_prev); hide(R.id.widget_next) }
        sizes[SizeF(215f, 40f)] = views(R.layout.widget_player_strip).apply { hide(R.id.widget_prev) }
        sizes[SizeF(290f, 40f)] = views(R.layout.widget_player_strip)
        sizes[SizeF(110f, 100f)] = views(R.layout.widget_player_small)
        // La même en plus large : sans elle, un widget haut mais étroit serait plus proche du bandeau.
        sizes[SizeF(190f, 100f)] = views(R.layout.widget_player_small)
        // La pochette grandit avec le widget, tant qu'il reste la largeur des boutons.
        fun RemoteViews.cover(dp: Float) = apply {
            setViewLayoutWidth(R.id.widget_cover, dp, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutHeight(R.id.widget_cover, dp, TypedValue.COMPLEX_UNIT_DIP)
        }
        sizes[SizeF(NARROW, 104f)] = views(R.layout.widget_player_wide).cover(80f).apply { hide(R.id.widget_prev) }
        sizes[SizeF(312f, 104f)] = views(R.layout.widget_player_wide).cover(80f)
        sizes[SizeF(336f, 128f)] = views(R.layout.widget_player_wide).cover(104f)
        sizes[SizeF(360f, 152f)] = views(R.layout.widget_player_wide).cover(128f)
        for (rows in 1..state.next.size) for (width in listOf(NARROW, 320f)) {
            if (width == NARROW && rows > 3) continue
            sizes[SizeF(width, LARGE_BASE + rows * ROW)] = views(R.layout.widget_player_large).cover(if (width == NARROW) 80f else 86f).apply {
                if (width == NARROW) hide(R.id.widget_prev)
                fillQueue(context, state.next.take(rows), art)
            }
        }
        return RemoteViews(sizes)
    }

    /** Hauteur de la mise en page haute sans aucune ligne, et celle d'une ligne (dp). */
    private const val LARGE_BASE = 144f
    private const val ROW = 50f
    /** Largeur où « précédent » laisse sa place. */
    private const val NARROW = 270f

    private fun RemoteViews.hide(id: Int) = setViewVisibility(id, View.GONE)

    private fun RemoteViews.fill(context: Context, state: PlayerWidgetState, art: PlayerWidgetArt, small: Boolean) {
        setOnClickPendingIntent(android.R.id.background, WidgetActions.openApp(context))
        val track = state.track
        setTextViewText(R.id.widget_title, track?.title ?: tr(if (state.blind) R.string.blind_test else R.string.widget_idle))
        setTextViewText(R.id.widget_artist, track?.artist ?: if (state.blind) "" else tr(R.string.widget_idle_detail))
        // Le lanceur garde les vues d'un dessin à l'autre : tout est redit à chaque fois, même ce qui reprend sa valeur de départ.
        if (art.cover != null) setImageViewBitmap(R.id.widget_cover, art.cover) else setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_empty)
        if (!small) if (art.backdrop != null) setImageViewBitmap(R.id.widget_backdrop, art.backdrop) else setImageViewResource(R.id.widget_backdrop, 0)
        // La platine tourne avec la musique. Comme les boutons plus bas, elle n'existe pas dans toutes les mises en page.
        setViewVisibility(R.id.widget_vinyl_spin, if (state.playing) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_vinyl_still, if (state.playing) View.GONE else View.VISIBLE)
        setImageViewResource(R.id.widget_arm, if (state.playing) R.drawable.widget_arm_on else R.drawable.widget_arm_off)
        // Ces boutons n'existent pas dans toutes les mises en page : Android ignore ceux qui manquent.
        for (id in intArrayOf(R.id.widget_prev, R.id.widget_play, R.id.widget_next, R.id.widget_heart)) {
            setViewVisibility(id, if (track == null) View.GONE else View.VISIBLE)
        }
        if (track == null) return
        setImageViewResource(R.id.widget_play, if (state.playing) R.drawable.ic_pause_fill else R.drawable.ic_play_fill)
        button(context, R.id.widget_play, if (state.playing) R.string.pause else R.string.play, if (state.playing) WidgetActions.PAUSE else WidgetActions.PLAY)
        button(context, R.id.widget_prev, R.string.previous, WidgetActions.PREVIOUS)
        button(context, R.id.widget_next, R.string.next_track, WidgetActions.NEXT)
        setBoolean(R.id.widget_next, "setEnabled", state.canSkip)
        setInt(R.id.widget_next, "setImageAlpha", if (state.canSkip) 255 else 90)
        setImageViewResource(R.id.widget_heart, if (state.favorite) R.drawable.ic_heart_fill else R.drawable.ic_heart_line)
        button(context, R.id.widget_heart, if (state.favorite) R.string.remove_from_favorites else R.string.add_to_favorites, WidgetActions.FAVORITE, track.id)
    }

    private fun RemoteViews.button(context: Context, id: Int, label: Int, action: String, value: String = "") {
        setContentDescription(id, tr(label))
        setOnClickPendingIntent(id, WidgetActions.intent(context, action, value))
    }

    private fun RemoteViews.fillQueue(context: Context, items: List<QueueItem>, art: PlayerWidgetArt) {
        setTextViewText(R.id.widget_next_label, tr(R.string.up_next))
        removeAllViews(R.id.widget_queue)
        for (item in items) {
            val row = RemoteViews(context.packageName, R.layout.widget_player_row)
            row.setTextViewText(R.id.widget_row_title, item.track.title)
            row.setTextViewText(R.id.widget_row_artist, item.track.artist)
            art.next[item.track.cover]?.let { row.setImageViewBitmap(R.id.widget_row_cover, it) }
            val play: PendingIntent = WidgetActions.intent(context, WidgetActions.PLAY_ITEM, item.uid)
            row.setOnClickPendingIntent(R.id.widget_row, play)
            addView(R.id.widget_queue, row)
        }
    }
}
