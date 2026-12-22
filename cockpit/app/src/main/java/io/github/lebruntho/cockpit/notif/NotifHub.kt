package io.github.lebruntho.cockpit.notif

import android.app.PendingIntent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper

/** Une notification retenue par [NotifListener], prête à afficher (jamais d'image ni de vidéo : icône d'appli seulement). */
class NotifItem(
    val key: String,
    val pkg: String,
    val label: String,
    val title: String,
    val text: String,
    val icon: Drawable?,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
    /** Message d'une personne ([NotifFilter.isMessage]) : son titre est un expéditeur, gardé en roulant. Faux dans le doute. */
    val message: Boolean = false,
)

/**
 * Relais entre l'écouteur de notifications (service) et l'écran de Cockpit, dans le même processus.
 * Tout est livré sur le fil principal. Sans écran abonné ([sink] null), les notifications sont ignorées
 * (elles restent dans le volet Android).
 */
object NotifHub {
    private val main = Handler(Looper.getMainLooper())

    sealed class Event {
        class Posted(val item: NotifItem) : Event()
        class Removed(val key: String) : Event()
    }

    /** Abonné (MainActivity) ; à remettre à null dans onDestroy. */
    @Volatile var sink: ((Event) -> Unit)? = null
    /** Faux quand l'utilisateur a désactivé « Notifications dans Cockpit » : rien n'est relayé. */
    @Volatile var enabled = true
    @Volatile var listener: NotifListener? = null
        internal set

    val listenerConnected: Boolean get() = listener != null

    internal fun emit(e: Event) {
        if (!enabled) return
        main.post { if (enabled) sink?.invoke(e) }
    }

    /** Retire la notification du volet Android (après ouverture d'une notification « auto-cancel »). */
    fun cancel(key: String) {
        runCatching { listener?.cancelNotification(key) }
    }
}
