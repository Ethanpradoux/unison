package fr.lulu.unison.net

import android.content.Context

/** Nearby est une bibliothèque de Google : la version FOSS ne l'a pas, et ses écrans ne la proposent pas. */
private const val MISSING = "Nearby n'existe pas dans la version FOSS"

fun nearbyHost(context: Context, hostName: String, sessionId: String): HostTransport = error(MISSING)

fun nearbyClient(context: Context): ClientTransport = error(MISSING)
