package fr.lulu.unison.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Ce qu'on installe : le résultat, donné par Android, revient à qui l'a demandé (voir [UpdateInstallReceiver]). */
enum class ApkTarget { UNISON, MICROG }

/** Télécharge et installe un APK : les mises à jour d'Unison, et microG RE. */
class ApkInstaller(private val context: Context) {
    fun canInstall() = context.packageManager.canRequestPackageInstalls()

    /** Ouvre le réglage Android « Installer des applis inconnues » pour Unison. */
    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** [askUser] : Android demande toujours confirmation ; sinon il peut s'en passer, pour une mise à jour d'Unison. */
    suspend fun install(file: File, packageName: String, target: ApkTarget, askUser: Boolean) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setRequireUserAction(if (askUser) PackageInstaller.SessionParams.USER_ACTION_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) }
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName).putExtra(UpdateInstallReceiver.TARGET, target.name)
            val pi = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pi.intentSender)
        }
    }

    companion object {
        /** Télécharge [url] dans [target] et contrôle son empreinte ([sha256] ; null : pas de contrôle). */
        suspend fun download(http: OkHttpClient, url: String, sizeBytes: Long, sha256: String?, target: File, onProgress: (Float) -> Unit) {
            val part = File(target.parentFile, "download.part")
            val sha = MessageDigest.getInstance("SHA-256")
            http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build().newCall(Request.Builder().url(url).build()).execute().use { r ->
                check(r.isSuccessful) { tr(R.string.download_refused_http, r.code) }
                val body = r.body
                val total = body.contentLength().takeIf { it > 0 } ?: sizeBytes
                var done = 0L
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); sha.update(buf, 0, n)
                            done += n
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (sha256 != null && !sha256.equals(sha.digest().hex(), ignoreCase = true)) {
                part.delete()
                error(tr(R.string.corrupted_file_checksum_mismatch))
            }
            target.delete()
            check(part.renameTo(target)) { tr(R.string.couldnt_save_the_file) }
        }
    }
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
