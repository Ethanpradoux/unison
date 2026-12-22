package fr.lulu.unison.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import fr.lulu.unison.UnisonApp

/** Reçoit le résultat de PackageInstaller : confirmation à afficher, succès ou échec. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as UnisonApp).graph
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
            return
        }
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        if (intent.getStringExtra(TARGET) == ApkTarget.MICROG.name) graph.microG.onInstallStatus(status, message)
        else graph.updates.onInstallStatus(status, message)
    }

    companion object { const val TARGET = "fr.lulu.unison.INSTALL_TARGET" }
}
