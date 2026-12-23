package fr.lulu.unison.account

import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/** Le serveur des comptes. La clé « publishable » est faite pour être distribuée : ce sont les règles de la base qui protègent les données. */
object Backend {
    const val URL = "https://oyoweptpwkgniigkcdbh.supabase.co"
    const val KEY = "sb_publishable_u46OHm0s-qYBXXLep1ih-g_TJ1EPFyc"
    /** Page the confirmation email lands on; it hands the session back to the app (App Link or unison://auth). */
    const val EMAIL_REDIRECT = "https://unison.lthb.fr/auth/confirm/"
}

@Serializable
data class AccountSession(
    val userId: String,
    val email: String,
    val accessToken: String,
    val refreshToken: String,
    /** Fin de validité du jeton d'accès, en millisecondes. */
    val expiresAt: Long,
)

sealed interface AccountResult {
    data object SignedIn : AccountResult
    /** Compte créé : il faut cliquer sur le lien reçu par e-mail avant de se connecter. */
    data object ConfirmEmail : AccountResult
    data class Failed(val message: String) : AccountResult
}

/**
 * Compte Unison (e-mail et mot de passe, via Supabase Auth). Le mot de passe n'est jamais gardé : seuls les jetons
 * le sont, dans un fichier exclu des sauvegardes.
 */
class Account(
    private val file: File,
    private val http: OkHttpClient,
    private val baseUrl: String = Backend.URL,
    private val key: String = Backend.KEY,
    /** Faux dans la version FOSS : aucune session n'est relue, donc ni synchro ni contrôle à distance. */
    enabled: Boolean = true,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _session = MutableStateFlow(if (enabled) runCatching { json.decodeFromString<AccountSession>(file.readText()) }.getOrNull() else null)
    val session: StateFlow<AccountSession?> = _session.asStateFlow()
    private val lock = Mutex()
    private val pendingFile = File(file.parentFile, "${file.name}.pending")

    suspend fun signIn(email: String, password: String): AccountResult =
        authenticate("token?grant_type=password", email, password)

    suspend fun signUp(email: String, password: String): AccountResult {
        val result = authenticate("signup?redirect_to=${URLEncoder.encode(Backend.EMAIL_REDIRECT, "UTF-8")}", email, password)
        // Remember who signed up here: only that address may complete sign-in from an email link.
        if (result == AccountResult.ConfirmEmail) runCatching { pendingFile.writeText(email.trim().lowercase()) }
        return result
    }

    /**
     * Completes sign-in from the confirmation link (https://unison.lthb.fr/auth/confirm#… opened as an App Link,
     * or unison://auth/callback?… handed over by that page). The tokens are checked with the server, and the
     * account must be the one created on this phone, so a crafted link cannot sign the phone into someone else's account.
     */
    suspend fun completeEmailLink(link: String): AccountResult = lock.withLock {
        val params = EmailLink.params(link) ?: return@withLock AccountResult.Failed(tr(R.string.unreadable_confirmation_link))
        params["error_code"]?.let { code ->
            return@withLock AccountResult.Failed(
                if (code == "otp_expired") tr(R.string.this_link_has_expired_or_was_already)
                else tr(R.string.confirmation_failed, params["error_description"] ?: code)
            )
        }
        val pending = runCatching { pendingFile.readText().trim() }.getOrNull()
        try {
            var access = params["access_token"]
            var refresh = params["refresh_token"]
            var seconds = params["expires_in"]?.toLongOrNull() ?: 3600
            // The email link now stays on our own domain (?token_hash=…&type=…): the one-time token is exchanged here.
            val tokenHash = params["token_hash"]
            if (access == null && tokenHash != null) {
                val type = params["type"]?.takeIf { it in OTP_TYPES }
                    ?: return@withLock AccountResult.Failed(tr(R.string.incomplete_confirmation_link))
                val (code, body) = post("verify", buildJsonObject { put("type", type); put("token_hash", tokenHash) })
                if (body.string("error_code") == "otp_expired" || code == 403) {
                    return@withLock AccountResult.Failed(tr(R.string.this_link_has_expired_or_was_already))
                }
                if (code !in 200..299) return@withLock AccountResult.Failed(explain(code, body))
                access = body.string("access_token")
                refresh = body.string("refresh_token")
                seconds = runCatching { body["expires_in"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: 3600
            }
            if (access == null || refresh == null) return@withLock AccountResult.Failed(tr(R.string.incomplete_confirmation_link))
            val (code, user) = get("user", access)
            if (code == 401 || code == 403) return@withLock AccountResult.Failed(tr(R.string.this_link_has_expired_sign_in_with))
            if (code !in 200..299) return@withLock AccountResult.Failed(explain(code, user))
            val id = user.string("id") ?: return@withLock AccountResult.Failed(tr(R.string.unexpected_server_response))
            val email = user.string("email").orEmpty()
            if (pending == null || !email.equals(pending, ignoreCase = true)) {
                return@withLock AccountResult.Failed(tr(R.string.this_link_doesnt_match_the_account))
            }
            save(AccountSession(id, email, access, refresh, now() + seconds * 1000))
            runCatching { pendingFile.delete() }
            AccountResult.SignedIn
        } catch (e: IOException) {
            AccountResult.Failed(tr(R.string.cant_reach_the_server_check_your))
        }
    }

    private suspend fun authenticate(path: String, email: String, password: String): AccountResult = lock.withLock {
        try {
            val (code, body) = post(path, buildJsonObject { put("email", email.trim()); put("password", password) })
            if (code !in 200..299) return@withLock AccountResult.Failed(explain(code, body))
            val session = body.toSession() ?: return@withLock AccountResult.ConfirmEmail
            save(session)
            AccountResult.SignedIn
        } catch (e: IOException) {
            AccountResult.Failed(tr(R.string.cant_reach_the_server_check_your))
        }
    }

    /**
     * Un jeton d'accès valide pour parler à la base, renouvelé s'il expire bientôt. Null si l'on n'est pas connecté,
     * ou si le renouvellement est impossible pour l'instant.
     */
    suspend fun accessToken(): String? = lock.withLock {
        val current = _session.value ?: return@withLock null
        if (current.expiresAt - now() > REFRESH_MARGIN_MS) return@withLock current.accessToken
        try {
            val (code, body) = post("token?grant_type=refresh_token", buildJsonObject { put("refresh_token", current.refreshToken) })
            val renewed = if (code in 200..299) body.toSession() else null
            when {
                renewed != null -> { save(renewed); renewed.accessToken }
                // Jeton refusé (compte supprimé, session révoquée) : il faudra se reconnecter.
                code == 400 || code == 401 || code == 403 -> { save(null); null }
                else -> null
            }
        } catch (e: IOException) {
            null
        }
    }

    /** Déconnecte ce téléphone. La session est oubliée ici même si le serveur est injoignable. */
    suspend fun signOut() = lock.withLock {
        val current = _session.value ?: return@withLock
        save(null)
        try {
            post("logout?scope=local", buildJsonObject {}, current.accessToken)
        } catch (e: IOException) {
            // Offline: the server session simply expires.
        }
        Unit
    }

    /**
     * Deletes the account and everything synced with it (GDPR right to erasure), then forgets it on this phone.
     * The server function only ever deletes the signed-in account.
     */
    suspend fun deleteAccount(): AccountResult {
        val token = accessToken() ?: return AccountResult.Failed(tr(R.string.sign_in_again_to_delete_your_account))
        return lock.withLock {
            try {
                val (code, body) = post("/rest/v1/rpc/delete_my_account", buildJsonObject {}, token)
                if (code !in 200..299) return@withLock AccountResult.Failed(explain(code, body))
                save(null)
                AccountResult.SignedIn
            } catch (e: IOException) {
                AccountResult.Failed(tr(R.string.cant_reach_the_server_check_your))
            }
        }
    }

    private fun save(session: AccountSession?) {
        _session.value = session
        runCatching {
            // Écrit à côté puis renommé : une app tuée au milieu garde la session précédente au lieu d'un fichier coupé.
            val tmp = File(file.parentFile, "${file.name}.tmp")
            if (session == null) { tmp.delete(); file.delete(); return@runCatching }
            tmp.writeText(json.encodeToString(AccountSession.serializer(), session))
            check(tmp.renameTo(file))
        }
    }

    private suspend fun get(path: String, token: String): Pair<Int, JsonObject> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/auth/v1/$path")
            .header("apikey", key)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            response.code to (runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap()))
        }
    }

    /** `path` is relative to the Auth API (`/auth/v1/`), or to the server root when it starts with `/`. */
    private suspend fun post(path: String, body: JsonObject, token: String? = null): Pair<Int, JsonObject> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(if (path.startsWith("/")) "$baseUrl$path" else "$baseUrl/auth/v1/$path")
            .header("apikey", key)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            response.code to (runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap()))
        }
    }

    private fun JsonObject.string(name: String) = runCatching { this[name]?.jsonPrimitive?.contentOrNull }.getOrNull()

    /** La réponse contient une session seulement si l'adresse est déjà confirmée. */
    private fun JsonObject.toSession(): AccountSession? {
        val access = string("access_token") ?: return null
        val refresh = string("refresh_token") ?: return null
        val user = runCatching { this["user"]!!.jsonObject }.getOrNull() ?: return null
        val seconds = runCatching { this["expires_in"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: 3600
        return AccountSession(user.string("id") ?: return null, user.string("email").orEmpty(), access, refresh, now() + seconds * 1000)
    }

    private fun explain(code: Int, body: JsonObject): String = when (body.string("error_code")) {
        "invalid_credentials" -> tr(R.string.wrong_email_or_password)
        "email_not_confirmed" -> tr(R.string.first_confirm_your_address_with_the)
        "user_already_exists", "email_exists" -> tr(R.string.an_account_already_exists_with_this)
        "weak_password" -> tr(R.string.password_too_weak_choose_a_longer_one)
        "email_address_invalid", "validation_failed" -> tr(R.string.invalid_email_address_or_password)
        "over_email_send_rate_limit", "over_request_rate_limit" -> tr(R.string.too_many_attempts_try_again_in_a)
        "signup_disabled", "email_provider_disabled" -> tr(R.string.account_creation_is_closed_for_now)
        "user_banned" -> tr(R.string.this_account_is_suspended)
        "captcha_failed" -> tr(R.string.anti_bot_check_failed_try_again)
        "email_address_not_authorized" -> tr(R.string.this_address_cant_receive_a)
        "session_not_found", "refresh_token_not_found" -> tr(R.string.session_expired_sign_in_again)
        else -> tr(R.string.the_server_refused_the_request_error, code)
    }

    private companion object {
        const val REFRESH_MARGIN_MS = 60_000L
    }
}

/** Links that finish an email confirmation, and the parameters Supabase put in them. */
/** Types of one-time token an email link may carry. */
private val OTP_TYPES = setOf("signup", "recovery", "email", "invite", "magiclink", "email_change")

object EmailLink {
    private const val WEB = "https://unison.lthb.fr/auth/confirm"
    private const val APP = "unison://auth/callback"

    fun matches(text: String): Boolean = text.startsWith(WEB) || text.startsWith(APP)

    /** Parameters from the fragment (App Link) or the query string (unison://), or null for another link or a damaged one. */
    fun params(link: String): Map<String, String>? {
        if (!matches(link)) return null
        val raw = link.substringAfter('#', "").ifEmpty { link.substringAfter('?', "") }
        return try {
            raw.split('&').mapNotNull { pair ->
                val name = pair.substringBefore('=', "")
                if (name.isEmpty()) null else name to java.net.URLDecoder.decode(pair.substringAfter('='), "UTF-8")
            }.toMap()
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
