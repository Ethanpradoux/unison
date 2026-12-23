package fr.lulu.unison.youtube

import android.content.Context
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.update.ApkInstaller
import fr.lulu.unison.update.ApkTarget
import fr.lulu.unison.update.GhRelease
import fr.lulu.unison.update.GitHub
import fr.lulu.unison.update.Release
import fr.lulu.unison.update.hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.security.MessageDigest

sealed interface MicroGState {
    data object Absent : MicroGState
    data class Downloading(val progress: Float) : MicroGState
    /** Le fichier est prêt, mais Android n'autorise pas encore Unison à installer des apps. */
    data object NeedsPermission : MicroGState
    /** Android demande confirmation, puis installe. */
    data object Installing : MicroGState
    data object Installed : MicroGState
    data class Failed(val message: String) : MicroGState
}

/** Ce qu'on accepte d'installer comme microG RE. Sans Android, pour être testé. */
internal object MicroGRelease {
    const val REPO = "MorpheApp/MicroG-RE"
    const val PAGE = "https://github.com/$REPO/releases/latest"
    const val PACKAGE = "app.revanced.android.gms"
    /** Certificat de signature de MorpheApp, relevé sur la version 7.6.2 (décembre 2026). */
    const val CERTIFICATE = "0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7"

    /**
     * Le fichier fait pour le processeur [abi], sinon celui qui convient à tous (plus lourd). Null si aucun n'est
     * sûr : il doit venir de la page officielle, avec son empreinte.
     */
    fun pick(gh: GhRelease, abi: String): Release? {
        val safe = gh.assets.filter { it.browser_download_url.startsWith(GitHub.downloads(REPO)) && it.sha256 != null }
        val apk = safe.firstOrNull { it.name == "microg-${gh.tag_name}-icon-$abi.apk" }
            ?: safe.firstOrNull { it.name == "microg-${gh.tag_name}.apk" } ?: return null
        return Release(gh.tag_name, "", apk.browser_download_url, apk.size, apk.sha256)
    }

    /** Signé par MorpheApp, et par personne d'autre. */
    fun isTrusted(certificates: List<ByteArray>, expected: String = CERTIFICATE): Boolean =
        certificates.size == 1 && MessageDigest.getInstance("SHA-256").digest(certificates.single()).hex() == expected
}

/** Installe microG RE depuis sa page GitHub officielle, après l'accord de l'utilisateur et la confirmation d'Android. */
class MicroGInstaller(private val context: Context, private val http: OkHttpClient, private val apk: ApkInstaller) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir get() = File(context.cacheDir, "microg").apply { mkdirs() }
    /** N'existe qu'une fois téléchargé en entier et son empreinte contrôlée. */
    private fun file(release: Release) = File(dir, "microg-${release.version}.apk")
    private var job: Job? = null
    private var waiting: Job? = null

    private val _state = MutableStateFlow(if (MicroG.installed(context)) MicroGState.Installed else MicroGState.Absent)
    val state: StateFlow<MicroGState> = _state.asStateFlow()

    private var latest: Release? = null
    private val _sizeBytes = MutableStateFlow<Long?>(null)
    /** Taille du fichier à télécharger pour ce téléphone, une fois connue. */
    val sizeBytes: StateFlow<Long?> = _sizeBytes.asStateFlow()

    /** Cherche la dernière version, pour annoncer sa taille avant de l'installer. Un échec se verra à l'installation. */
    fun lookUp() {
        if (latest != null || _state.value != MicroGState.Absent) return
        scope.launch { runCatching { find() }.onFailure { Log.i(TAG, "version de microG inconnue (${it::class.simpleName})") } }
    }

    private fun find(): Release = latest ?: run {
        val gh = GitHub.latest(http, MicroGRelease.REPO)
        val release = gh?.let { MicroGRelease.pick(it, Build.SUPPORTED_ABIS.first()) } ?: error(tr(R.string.no_safe_version_of_microg_re_was))
        release.also { latest = it; _sizeBytes.value = it.sizeBytes }
    }

    /** microG a pu être installé ou retiré hors d'Unison. */
    fun refresh() {
        val installed = MicroG.installed(context)
        val s = _state.value
        waiting?.cancel()
        // De retour dans l'app sans réponse d'Android : sa demande a pu disparaître. Une installation acceptée se termine
        // en quelques secondes ; passé ce délai, on rend la main (un succès tardif sera quand même noté).
        if (!installed && s == MicroGState.Installing) waiting = scope.launch {
            delay(INSTALL_WAIT_MS)
            _state.compareAndSet(MicroGState.Installing, MicroGState.Failed(tr(R.string.the_installation_didnt_complete)))
        }
        if (installed) { if (s != MicroGState.Installed) finished() } else if (s == MicroGState.Installed) _state.value = MicroGState.Absent
    }

    fun install() {
        if (job?.isActive == true) return
        _state.value = MicroGState.Downloading(0f)
        job = scope.launch {
            try {
                val release = find()
                val file = file(release)
                if (!file.exists()) ApkInstaller.download(http, release.apkUrl, release.sizeBytes, checkNotNull(release.sha256), file) { _state.value = MicroGState.Downloading(it) }
                commit(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun cancel() {
        val running = job
        job = scope.launch {
            // Attendre l'arrêt : le dernier morceau reçu remettrait sinon l'écran en téléchargement.
            running?.cancelAndJoin()
            clean()
            _state.value = MicroGState.Absent
        }
    }

    fun permissionIntent() = apk.permissionIntent()

    /** Au retour des réglages d'Android : l'installation reprend si l'autorisation est accordée. */
    fun resumeAfterPermission() {
        if (_state.value != MicroGState.NeedsPermission || !apk.canInstall()) return
        install()
    }

    private suspend fun commit(file: File) {
        verify(file)
        if (!apk.canInstall()) { _state.value = MicroGState.NeedsPermission; return }
        _state.value = MicroGState.Installing
        apk.install(file, MicroGRelease.PACKAGE, ApkTarget.MICROG, askUser = true)
    }

    private fun verify(file: File) {
        val info = context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
        check(info != null && info.packageName == MicroGRelease.PACKAGE) { tr(R.string.this_file_isnt_microg_re) }
        check(MicroGRelease.isTrusted(info.signingInfo?.apkContentsSigners.orEmpty().map { it.toByteArray() })) { tr(R.string.microg_res_signature_isnt_the_expected) }
    }

    /** Résultat renvoyé par le système (voir [fr.lulu.unison.update.UpdateInstallReceiver]). */
    internal fun onInstallStatus(status: Int, message: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> finished()
            // Le fichier reste là : réessayer ne le télécharge pas de nouveau.
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = MicroGState.Failed(tr(R.string.the_installation_was_canceled))
            else -> {
                Log.w(TAG, "installation refusée ($status) : $message")
                clean()
                _state.value = MicroGState.Failed(tr(R.string.android_refused_the_installation))
            }
        }
    }

    /** Android met un instant à connaître le nouveau type de compte : sans lui, on ne peut pas encore se connecter. */
    private fun finished() {
        job?.cancel()
        job = scope.launch {
            clean()
            repeat(20) {
                if (MicroG.installed(context)) { _state.value = MicroGState.Installed; return@launch }
                delay(500)
            }
            _state.value = MicroGState.Failed(tr(R.string.microg_re_is_installed_but_not))
        }
    }

    private fun fail(e: Exception) {
        Log.w(TAG, "microG", e)
        clean()
        latest = null
        _state.value = MicroGState.Failed((e as? IllegalStateException)?.message ?: tr(R.string.download_failed_check_your_connection))
    }

    private fun clean() { runCatching { dir.listFiles()?.forEach { it.delete() } } }

    private companion object {
        const val TAG = "UnisonMicroG"
        const val INSTALL_WAIT_MS = 45_000L
    }
}
