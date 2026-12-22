package io.github.lebruntho.cockpit.notif

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Écouteur de notifications de Cockpit. Autorisé par l'assistant root (NOTIF_LISTENER_ALLOW →
 * « cmd notification allow_listener »), sans passer par l'écran des réglages Android.
 *
 * Il ne fait que LIRE : chaque notification qui aurait alerté sous Android ([NotifFilter]) est relayée à
 * l'écran de Cockpit ([NotifHub]), qui l'affiche dans sa zone — les bandeaux « tête haute » d'Android,
 * eux, sont coupés (HEADS_UP_OFF). Seule écriture : retirer du volet une notification « auto-cancel »
 * que l'utilisateur vient d'ouvrir depuis Cockpit.
 */
class NotifListener : NotificationListenerService() {
    /** Clés déjà vues (pour reconnaître une mise à jour), bornées. */
    private val seen = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 300
    }

    override fun onListenerConnected() {
        NotifHub.listener = this
        Log.i(TAG, "écouteur de notifications connecté")
    }

    override fun onListenerDisconnected() {
        if (NotifHub.listener === this) NotifHub.listener = null
        Log.w(TAG, "écouteur de notifications déconnecté : nouvelle liaison demandée")
        runCatching { requestRebind(ComponentName(this, NotifListener::class.java)) }
    }

    override fun onDestroy() {
        if (NotifHub.listener === this) NotifHub.listener = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        try {
            val n = sbn.notification ?: return
            val update = seen.put(sbn.key, true) != null
            val title = text(n.extras.getCharSequence(Notification.EXTRA_TITLE)
                ?: n.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))
            val body = text(n.extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: n.tickerText)
            val r = Ranking()
            val ranked = rankingMap?.getRanking(sbn.key, r) == true
            val facts = NotifFacts(
                pkg = sbn.packageName,
                ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0,
                foregroundService = n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
                groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                onlyAlertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
                update = update,
                importance = if (ranked) r.importance else NotifFilter.IMPORTANCE_UNKNOWN,
                passesDnd = !ranked || r.matchesInterruptionFilter(),
                suspended = ranked && r.isSuspended,
                call = n.category == Notification.CATEGORY_CALL,
                hasContent = title.isNotEmpty() || body.isNotEmpty(),
            )
            if (!NotifFilter.accept(facts)) return
            val pm = packageManager
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() }
                .getOrDefault(sbn.packageName)
            // Icône de l'APPLI (jamais l'image ou la vidéo de la notification).
            val icon = runCatching { io.github.lebruntho.cockpit.AppCatalog.iconOf(pm, sbn.packageName) }.getOrNull()
                ?: runCatching { io.github.lebruntho.cockpit.ui.IconTile.of(n.smallIcon?.loadDrawable(this)) }.getOrNull()
            NotifHub.emit(NotifHub.Event.Posted(NotifItem(
                key = sbn.key, pkg = sbn.packageName, label = label,
                title = title, text = body, icon = icon,
                contentIntent = n.contentIntent,
                autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
                // Message d'une personne : seul cas où le titre (expéditeur) reste affiché en roulant.
                message = NotifFilter.isMessage(n.category, n.extras.getString(Notification.EXTRA_TEMPLATE)),
            )))
        } catch (e: Throwable) {
            Log.w(TAG, "notification ${sbn.key}", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        seen.remove(sbn.key)
        NotifHub.emit(NotifHub.Event.Removed(sbn.key))
    }

    private fun text(c: CharSequence?): String =
        c?.toString()?.replace(Regex("\\s+"), " ")?.trim()?.take(400) ?: ""

    companion object { const val TAG = "CockpitNotif" }
}
