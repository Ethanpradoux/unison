package fr.lulu.unison.playback

import android.os.Handler
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Titre dont le format (fichier unique ou DASH) n'est connu qu'une fois son flux trouvé : [choose] le cherche hors
 * du fil de lecture, puis la vraie source prend le relais. Refait à chaque préparation : après une erreur, le titre
 * peut donc repartir sur une autre source, dans un autre format.
 */
internal class ResolvedMediaSource(
    private val item: MediaItem,
    private val scope: CoroutineScope,
    private val choose: suspend (MediaItem) -> MediaSource,
) : CompositeMediaSource<Int>() {
    private var child: MediaSource? = null
    private var job: Job? = null
    /** Numéro de la préparation en cours : une réponse arrivée après un arrêt est ignorée. */
    private var generation = 0

    override fun getMediaItem(): MediaItem = item

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val handler: Handler = Util.createHandlerForCurrentLooper()
        val mine = ++generation
        job = scope.launch(Dispatchers.IO) {
            val source = choose(item)
            handler.post {
                if (mine != generation) return@post
                child = source
                prepareChildSource(mine, source)
            }
        }
    }

    override fun onChildSourceInfoRefreshed(childSourceId: Int, mediaSource: MediaSource, newTimeline: Timeline) =
        refreshSourceInfo(object : ForwardingTimeline(newTimeline) {
            // Le lecteur reconnaît un titre à son élément d'origine, pas à l'adresse du manifeste.
            override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window =
                super.getWindow(windowIndex, window, defaultPositionProjectionUs).also { it.mediaItem = item }
        })

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        checkNotNull(child).createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) { child?.releasePeriod(mediaPeriod) }

    override fun releaseSourceInternal() {
        generation++
        job?.cancel(); job = null
        super.releaseSourceInternal()
        child = null
    }
}
