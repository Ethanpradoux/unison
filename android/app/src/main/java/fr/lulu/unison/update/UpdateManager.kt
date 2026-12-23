package fr.lulu.unison.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float?) : UpdateState
    /** L'APK est prêt mais Android n'autorise pas encore Unison à installer des apps. */
    data class NeedsPermission(val release: Release) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release? = null) : UpdateState
}

/**
 * Mises à jour depuis les releases GitHub : recherche, téléchargement vérifié,
 * puis installation via PackageInstaller (Android demande une confirmation).
 */
class UpdateManager(
    private val context: Context,
    private val http: OkHttpClient,
    private val apk: ApkInstaller,
    private val currentVersion: String = BuildConfig.VERSION_NAME,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir get() = File(context.cacheDir, "update").apply { mkdirs() }

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var job: Job? = null

    /** Cherche une version plus récente. [manual] : affiche aussi « à jour » et les erreurs réseau. */
    fun check(manual: Boolean = false) {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        job = scope.launch {
            _state.value = UpdateState.Checking
            _state.value = try {
                val release = fetchLatest()
                if (release != null && Versions.isNewer(release.version, currentVersion)) UpdateState.Available(release)
                else if (manual) UpdateState.UpToDate else UpdateState.Idle
            } catch (t: Throwable) {
                Log.w(TAG, "recherche de mise à jour", t)
                if (manual) UpdateState.Failed(tr(R.string.cant_reach_github_check_your_connection)) else UpdateState.Idle
            }
        }
    }

    private fun fetchLatest(): Release? {
        val gh = GitHub.latest(http, REPO) ?: return null
        val name = apkName(gh.tag_name, BuildConfig.FOSS)
        val apk = gh.assets.firstOrNull { it.name == name && it.browser_download_url.startsWith(GitHub.downloads(REPO)) } ?: return null
        return Release(
            version = gh.tag_name.removePrefix("v"),
            notes = gh.body.orEmpty().trim(),
            apkUrl = apk.browser_download_url,
            sizeBytes = apk.size,
            sha256 = apk.sha256,
        )
    }

    /** Télécharge puis lance l'installation. */
    fun download(release: Release) {
        if (_state.value is UpdateState.Downloading) return
        job = scope.launch {
            try {
                val file = downloadTo(release)
                install(release, file)
            } catch (t: Throwable) {
                if (!isActive) return@launch
                Log.w(TAG, "téléchargement", t)
                _state.value = UpdateState.Failed(t.message ?: tr(R.string.download_failed), release)
            }
        }
    }

    private suspend fun downloadTo(release: Release): File {
        _state.value = UpdateState.Downloading(release, null)
        val target = File(dir, "Unison-${release.version}.apk")
        ApkInstaller.download(http, release.apkUrl, release.sizeBytes, release.sha256, target) { _state.value = UpdateState.Downloading(release, it) }
        verifyApk(target, release)
        return target
    }

    /** Refuse tout fichier qui n'est pas une version plus récente de cette même app. */
    private fun verifyApk(file: File, release: Release) {
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        check(info != null && info.packageName == context.packageName) { tr(R.string.this_file_isnt_unison) }
        val current = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        check(info.longVersionCode > current) { tr(R.string.this_version_isnt_newer) }
    }

    fun canInstall() = apk.canInstall()
    fun permissionIntent(): Intent = apk.permissionIntent()

    /** À appeler au retour des réglages : reprend l'installation si l'autorisation est accordée. */
    fun resumeAfterPermission() {
        val s = _state.value as? UpdateState.NeedsPermission ?: return
        if (!canInstall()) return
        val file = File(dir, "Unison-${s.release.version}.apk")
        if (file.exists()) job = scope.launch { install(s.release, file) } else download(s.release)
    }

    private suspend fun install(release: Release, file: File) = withContext(Dispatchers.IO) {
        if (!canInstall()) { _state.value = UpdateState.NeedsPermission(release); return@withContext }
        _state.value = UpdateState.Installing(release)
        apk.install(file, context.packageName, ApkTarget.UNISON, askUser = false)
    }

    /** Résultat renvoyé par le système (voir [UpdateInstallReceiver]). */
    internal fun onInstallStatus(status: Int, message: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> { _state.value = UpdateState.Idle; clean() }
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.update { s ->
                (s as? UpdateState.Installing)?.let { UpdateState.Available(it.release) } ?: s
            }
            else -> _state.update { s ->
                UpdateState.Failed(message ?: tr(R.string.installation_failed), (s as? UpdateState.Installing)?.release)
            }
        }
    }

    fun dismiss() {
        val s = _state.value
        if (s is UpdateState.Downloading || s is UpdateState.Installing) return
        _state.value = UpdateState.Idle
    }

    fun cancelDownload() {
        if (_state.value !is UpdateState.Downloading) return
        val running = job
        job = scope.launch {
            // Attendre l'arrêt : le dernier morceau reçu remettrait sinon l'écran en téléchargement.
            running?.cancelAndJoin()
            _state.update { (it as? UpdateState.Downloading)?.let { d -> UpdateState.Available(d.release) } ?: it }
        }
    }

    /** Supprime les APK déjà téléchargés. */
    fun clean() { runCatching { dir.listFiles()?.forEach { it.delete() } } }

    companion object {
        private const val TAG = "UnisonUpdate"
        private const val REPO = "LuckyTheCookie/unison"

        /** Le fichier de chaque version dans la release [tag] : la version FOSS ne doit pas installer l'autre. */
        internal fun apkName(tag: String, foss: Boolean) = if (foss) "Unison-$tag.fdroid.apk" else "Unison-$tag.apk"
    }
}
