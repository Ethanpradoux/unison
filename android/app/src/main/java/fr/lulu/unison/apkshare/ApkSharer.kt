package fr.lulu.unison.apkshare

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Partage l'APK d'Unison pour que les invités puissent l'installer. */
object ApkSharer {
    private fun copy(context: Context) = File(File(context.cacheDir, "share"), "Unison.apk")

    /** Efface la copie du dernier partage ; au lancement, car l'app qui la reçoit peut la lire longtemps. */
    fun clean(context: Context) { copy(context).delete() }

    /** Faux si la copie n'a pas pu être faite (stockage plein). */
    suspend fun share(context: Context): Boolean {
        val file = withContext(Dispatchers.IO) {
            val out = copy(context)
            try {
                out.parentFile?.mkdirs()
                File(context.applicationInfo.sourceDir).copyTo(out, overwrite = true)
            } catch (_: IOException) {
                out.delete()
                null
            }
        } ?: return false
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, tr(R.string.install_unison_to_listen_to_music))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("Unison.apk", uri)
        context.startActivity(Intent.createChooser(send, tr(R.string.share_unison)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
