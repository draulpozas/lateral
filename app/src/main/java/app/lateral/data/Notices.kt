package app.lateral.data

import android.app.Notification
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.lateral.App

/** Qué apps tienen notificaciones. Solo mira de qué app son; el contenido no se lee ni se guarda. */
class Notices : NotificationListenerService() {
    private val seen = HashMap<String, Pair<String, UserHandle>>()
    private val store get() = (application as App).store

    override fun onListenerConnected() {
        seen.clear()
        try {
            activeNotifications?.forEach(::note)
            publish(currentRanking)
        } catch (e: RuntimeException) {
            Log.w("Lateral", "Notificaciones", e)
        }
    }

    override fun onListenerDisconnected() {
        seen.clear()
        store.onNotices(emptySet())
    }

    override fun onNotificationPosted(n: StatusBarNotification, ranking: RankingMap?) {
        note(n)
        publish(ranking)
    }

    override fun onNotificationRemoved(n: StatusBarNotification, ranking: RankingMap?) {
        seen.remove(n.key)
        publish(ranking)
    }

    override fun onNotificationRankingUpdate(ranking: RankingMap?) = publish(ranking)

    /** Las permanentes (música, descargas) no piden atención, y la cabecera de un grupo repite a las suyas. */
    private fun note(n: StatusBarNotification) {
        val group = n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (n.isOngoing || group) seen.remove(n.key) else seen[n.key] = n.packageName to n.user
    }

    /** Respeta las apps a las que se les ha quitado el punto en los ajustes de Android. */
    private fun publish(map: RankingMap?) {
        val r = Ranking()
        store.onNotices(seen.filterKeys { map?.getRanking(it, r) != true || r.canShowBadge() }.values.toSet())
    }
}
