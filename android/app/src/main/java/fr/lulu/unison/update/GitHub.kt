package fr.lulu.unison.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
internal data class GhAsset(val name: String = "", val size: Long = 0, val browser_download_url: String = "", val digest: String? = null) {
    val sha256: String? get() = digest?.removePrefix("sha256:")?.takeIf { it.length == 64 }
}

@Serializable
internal data class GhRelease(
    val tag_name: String = "", val body: String? = null, val draft: Boolean = false,
    val prerelease: Boolean = false, val assets: List<GhAsset> = emptyList(),
)

/** La dernière version publiée d'un dépôt GitHub, ou null s'il n'y en a pas (brouillons et préversions exclus). */
internal object GitHub {
    private val json = Json { ignoreUnknownKeys = true }

    fun latest(http: OkHttpClient, repo: String): GhRelease? {
        val req = Request.Builder().url("https://api.github.com/repos/$repo/releases/latest").header("Accept", "application/vnd.github+json").build()
        val gh = http.newCall(req).execute().use { r ->
            if (r.code == 404) return null
            check(r.isSuccessful) { "HTTP ${r.code}" }
            json.decodeFromString<GhRelease>(r.body.string())
        }
        return gh.takeUnless { it.draft || it.prerelease }
    }

    fun downloads(repo: String) = "https://github.com/$repo/releases/download/"
}
