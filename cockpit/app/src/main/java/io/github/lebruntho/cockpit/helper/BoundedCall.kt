package io.github.lebruntho.cockpit.helper

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Appel borné dans le temps (sans dépendance Android : testé sur JVM). Les lectures voiture (VHAL, service du
 * constructeur) sont des appels binder sans délai : si le service cale, la commande restait bloquée, et avec elle
 * toute la file de commandes de Cockpit (10 s, jusqu'au délai de lecture de l'appli). Même mécanisme que le gardien
 * ([HelperServer.stopped]) : l'appel part sur un fil à part et on ne l'attend que [timeoutMs].
 *
 * Tant qu'un appel abandonné est encore bloqué, les suivants échouent TOUT DE SUITE (le fil est occupé, attendre ne
 * servirait à rien) : un service calé coûte donc [timeoutMs] une fois, puis plus rien, jusqu'à ce qu'il réponde.
 * L'échec est toujours une exception ([TimeoutException]) : jamais une valeur qu'on pourrait prendre pour une lecture.
 */
class BoundedCall(name: String, private val timeoutMs: Long) {
    private val exec = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }
    /** Un appel est parti sur le fil et n'en est pas revenu (remis à faux par le fil lui-même, à son retour). */
    @Volatile private var inFlight = false

    /** Vrai si un appel abandonné occupe encore le fil. */
    val busy: Boolean get() = inFlight

    /**
     * Résultat de [f], ou [TimeoutException] s'il n'est pas arrivé à temps ; une exception de [f] est relancée telle
     * quelle. Un seul appelant à la fois (deux connexions qui lisent en même temps passent l'une après l'autre).
     */
    @Synchronized
    fun <T> call(f: () -> T): T {
        if (inFlight) throw TimeoutException("service occupé (appel précédent toujours sans réponse)")
        inFlight = true
        val fut = try {
            exec.submit(Callable { try { f() } finally { inFlight = false } })
        } catch (e: Throwable) { inFlight = false; throw e }
        try {
            // Pas d'annulation sur délai : un appel binder ne s'interrompt pas, et « inFlight » doit rester vrai
            // jusqu'au retour réel de l'appel.
            return fut.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw TimeoutException("sans réponse après $timeoutMs ms")
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
}
