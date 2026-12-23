package fr.lulu.unison.net

import android.content.Context
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr

/** Nearby est une bibliothèque de Google : la version FOSS ne l'a pas, et ses écrans ne la proposent pas. */
private val MISSING get() = tr(R.string.nearby_isnt_available_in_the_foss)

fun nearbyHost(context: Context, hostName: String, sessionId: String): HostTransport = error(MISSING)

fun nearbyClient(context: Context): ClientTransport = error(MISSING)
