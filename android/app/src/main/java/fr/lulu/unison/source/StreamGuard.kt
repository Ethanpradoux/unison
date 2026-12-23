package fr.lulu.unison.source

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/** Requête refusée par les règles de sécurité des sources. */
class SourceRefusedException(message: String) : IOException(message)

/**
 * Garde posée sur le client HTTP du lecteur et des téléchargements. Les flux YouTube passent sans changement ;
 * pour un flux donné par une source importée (hôte enregistré par [allow]), chaque étape de la requête,
 * redirections comprises, est vérifiée : schéma, hôte, puis adresse IP réellement jointe (ce qui couvre aussi
 * un nom de domaine qui pointerait vers le réseau local).
 */
class StreamGuard {
    private val rules = ConcurrentHashMap<String, SourcePolicy.HostRule>()

    /** Les flux de l'hôte [host] suivront [rule]. */
    fun allow(host: String, rule: SourcePolicy.HostRule) {
        rules[host.lowercase()] = rule
    }

    /**
     * Le flux ouvert à l'adresse [parent] (un manifeste) mène à [target] : vrai si la règle de sa source le permet.
     * L'hôte de [target] suit alors la même règle, redirections et adresse IP comprises.
     */
    fun follow(parent: String, target: String): Boolean {
        val rule = parent.toHttpUrlOrNull()?.let { rules[it.host.lowercase()] } ?: return false
        val url = target.toHttpUrlOrNull() ?: return false
        val own = rule.forStream(url)
        if (!own.allows(url)) return false
        rules.putIfAbsent(url.host.lowercase(), own)
        return true
    }

    /** Intercepteur réseau : il voit chaque redirection et la connexion établie. */
    val interceptor = Interceptor { chain ->
        val origin = chain.call().request().url
        val rule = rules[origin.host.lowercase()] ?: return@Interceptor chain.proceed(chain.request())
        check(chain, rule)
    }

    companion object {
        /** Intercepteur réseau qui applique toujours [rule] (client d'une source). */
        fun interceptorFor(rule: SourcePolicy.HostRule) = Interceptor { chain -> check(chain, rule) }

        private fun check(chain: Interceptor.Chain, rule: SourcePolicy.HostRule): Response {
            val url = chain.request().url
            if (!rule.allows(url)) throw SourceRefusedException(tr(R.string.address_blocked_by_source_security))
            val address = (chain.connection()?.route()?.socketAddress as? InetSocketAddress)?.address
            if (address != null && !rule.allowsAddress(address, url.host)) {
                throw SourceRefusedException(tr(R.string.local_network_address_refused))
            }
            return chain.proceed(chain.request())
        }
    }
}
