package fr.lulu.unison.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.DefaultDashChunkSource
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.source.SourceRefusedException
import fr.lulu.unison.source.StreamGuard
import fr.lulu.unison.source.StreamInfo
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/**
 * Lecture des flux DASH d'une source importée. Le manifeste est lui aussi une donnée non fiable : chaque adresse
 * qu'il contient passe par [guard] avant d'être ouverte.
 *
 * @param network lit le manifeste, sans cache (ses adresses sont souvent temporaires).
 * @param cached lit les segments, avec le cache de lecture (clé : l'adresse complète du segment).
 */
class DashStreams(
    private val guard: StreamGuard,
    private val network: DataSource.Factory,
    private val cached: () -> DataSource.Factory,
) {
    fun mediaSource(item: MediaItem, stream: StreamInfo): MediaSource =
        DashMediaSource.Factory(DefaultDashChunkSource.Factory(guarded(cached(), stream)), guarded(network, stream))
            .setManifestParser(AudioManifestParser())
            .createMediaSource(item.buildUpon().setUri(Uri.parse(stream.url)).build())

    /** Lit et vérifie le manifeste de [stream] sans rien jouer ; lève une exception s'il n'est pas lisible. */
    fun check(stream: StreamInfo) {
        ParsingLoadable.load(guarded(network, stream).createDataSource(), AudioManifestParser(), Uri.parse(stream.url), C.DATA_TYPE_MANIFEST)
    }

    private fun guarded(upstream: DataSource.Factory, stream: StreamInfo) = ResolvingDataSource.Factory(upstream) { spec ->
        if (!guard.follow(stream.url, spec.uri.toString())) throw SourceRefusedException(tr(R.string.manifest_address_blocked_by_source))
        spec.withAdditionalHeaders(stream.headers)
    }
}

/** N'accepte qu'un titre complet, en clair et avec du son : un direct ou un flux protégé (DRM) est refusé dès le manifeste. */
internal class AudioManifestParser : DashManifestParser() {
    override fun parse(uri: Uri, inputStream: InputStream): DashManifest = super.parse(uri, inputStream).also { m ->
        if (m.dynamic) throw refused("direct")
        val audio = (0 until m.periodCount).all { p -> m.getPeriod(p).adaptationSets.any { it.type == C.TRACK_TYPE_AUDIO } }
        if (m.periodCount == 0 || !audio) throw refused(tr(R.string.no_audio_track))
    }

    override fun parseContentProtection(xpp: XmlPullParser) = throw refused(tr(R.string.encrypted_drm))

    private fun refused(why: String) = ParserException.createForMalformedManifest(tr(R.string.dash_stream_rejected, why), null)
}
