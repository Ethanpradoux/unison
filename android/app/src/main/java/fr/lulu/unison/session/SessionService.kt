package fr.lulu.unison.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import fr.lulu.unison.MainActivity
import fr.lulu.unison.R
import fr.lulu.unison.UnisonApp
import fr.lulu.unison.i18n.Texts
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Garde le lien avec les autres téléphones en vie, écran éteint, tant qu'on écoute ensemble. */
class SessionService : LifecycleService() {
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel())
        startForeground(ID, build("Unison", tr(R.string.group_listening)), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        // Changer la langue de l'app renomme aussi la catégorie de notifications.
        lifecycleScope.launch { Texts.locale.collect { nm.createNotificationChannel(channel()) } }

        wifiLock = getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "unison:session")
            .apply { setReferenceCounted(false); acquire() }

        val manager = (application as UnisonApp).graph.sessions
        lifecycleScope.launch {
            combine(manager.snapshot, manager.status, Texts.locale) { s, st, _ -> s to st }.collect { (s, st) ->
                val title = if (manager.isHost) trn(R.plurals.n_your_session_people_short, s.members.size) else trn(R.plurals.n_session_of_people_short, s.members.size, s.hostName)
                val text = when (st) {
                    is LinkStatus.Reconnecting -> tr(R.string.reconnecting)
                    is LinkStatus.Lost -> st.reason
                    LinkStatus.Connected -> if (manager.isHost && s.members.size < 2) tr(R.string.waiting_for_guests) else tr(R.string.playing_in_sync)
                }
                nm.notify(ID, build(title, text))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LEAVE) {
            lifecycleScope.launch { (application as UnisonApp).graph.sessions.leave() }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun channel() =
        NotificationChannel(CHANNEL, tr(R.string.group_listening), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }

    private fun build(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val leave = PendingIntent.getService(
            this, 1, Intent(this, SessionService::class.java).setAction(ACTION_LEAVE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, tr(R.string.leave), leave)
            .build()
    }

    override fun onDestroy() {
        wifiLock?.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "session"
        /** Le 7 est pris par les téléchargements (voir [fr.lulu.unison.offline.OfflineDownloadService]). */
        private const val ID = 8
        private const val ACTION_LEAVE = "fr.lulu.unison.LEAVE"
    }
}
