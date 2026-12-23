package fr.lulu.unison.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import fr.lulu.unison.AppGraph
import fr.lulu.unison.MainActivity
import fr.lulu.unison.UnisonApp
import fr.lulu.unison.library.PlayContext
import fr.lulu.unison.library.SmartPlaylist
import fr.lulu.unison.session.Cmd
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Travail court d'un receveur : le processus est gardé en vie jusqu'à la fin de [work]. */
private fun BroadcastReceiver.background(context: Context, work: suspend AppGraph.() -> Unit) {
    val graph = (context.applicationContext as UnisonApp).graph
    val pending = goAsync()
    graph.scope.launch {
        try {
            withTimeoutOrNull(RECEIVER_MAX_MS) { graph.work() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("UnisonWidget", "widget", e)
        } finally {
            pending.finish()
        }
    }
}

/** Android coupe un receveur au bout de dix secondes. */
private const val RECEIVER_MAX_MS = 8_000L

internal fun BroadcastReceiver.refresh(context: Context, draw: suspend Widgets.() -> Unit) = background(context) { widgets.draw() }

/** Les boutons des widgets. Ils marchent aussi quand l'app est fermée : la file est relue au démarrage du processus. */
class WidgetActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val value = intent.getStringExtra(VALUE).orEmpty()
        background(context) { run(intent.action, value) }
    }

    private suspend fun AppGraph.run(action: String?, value: String) {
        val s = sessions.snapshot.value
        // Pendant un blind test, la partie seule mène la musique.
        if (s.blind != null) return
        when (action) {
            PLAY -> { sessions.send(Cmd.Resume); awaitPlayer() }
            PAUSE -> sessions.send(Cmd.Pause)
            NEXT -> sessions.send(Cmd.Skip)
            PREVIOUS -> sessions.send(Cmd.Previous)
            PLAY_ITEM -> if (s.queue.any { it.uid == value }) { sessions.send(Cmd.PlayNow(value)); awaitPlayer() }
            FAVORITE -> s.anchor.item?.track?.takeIf { it.id == value }?.let { library.setFavorite(it, it.id !in library.favoriteIds.first()) }
            PLAY_LIST -> playList(value)
        }
    }

    private suspend fun AppGraph.playList(key: String) {
        val kind = SmartPlaylist.of(key)
        val tracks = if (kind != null) smartPlaylists.load()[kind].orEmpty() else if (key == ListTile.FAVORITES) library.favorites.first() else emptyList()
        if (tracks.isEmpty()) return widgets.drawLists()
        nowPlaying.set(if (kind != null) PlayContext.smart(kind, tracks.first().cover) else PlayContext.Favorites, tracks.map { it.id })
        sessions.send(Cmd.PlayTracks(tracks))
        awaitPlayer()
    }

    /**
     * Laisse au lecteur le temps de passer au premier plan. Pas plus : tant qu'on attend, les autres touches du widget
     * attendent aussi.
     */
    private suspend fun AppGraph.awaitPlayer() {
        withTimeoutOrNull(START_MS) { playback.state.first { it.playing } }
    }

    companion object {
        const val PLAY = "fr.lulu.unison.widget.PLAY"
        const val PAUSE = "fr.lulu.unison.widget.PAUSE"
        const val NEXT = "fr.lulu.unison.widget.NEXT"
        const val PREVIOUS = "fr.lulu.unison.widget.PREVIOUS"
        const val FAVORITE = "fr.lulu.unison.widget.FAVORITE"
        const val PLAY_ITEM = "fr.lulu.unison.widget.PLAY_ITEM"
        const val PLAY_LIST = "fr.lulu.unison.widget.PLAY_LIST"
        private const val VALUE = "value"
        private const val START_MS = 1_500L

        fun intent(context: Context, action: String, value: String = ""): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            // L'adresse distingue deux lignes de la file : sans elle, Android n'en garderait qu'une.
            Intent(context, WidgetActions::class.java).setAction(action).setData(Uri.fromParts("widget", value, null)).putExtra(VALUE, value)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
