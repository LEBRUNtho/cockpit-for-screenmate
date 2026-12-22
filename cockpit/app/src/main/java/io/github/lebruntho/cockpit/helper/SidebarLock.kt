package io.github.lebruntho.cockpit.helper

/**
 * Barre latérale du Screenmate maintenue masquée (Settings.Global screenmate_sidebar_visible = 0).
 * Raison de sécurité : l'interrupteur matériel « Active Control » est sur ON et cette barre contient des
 * commandes CAN (sélecteur de rapport…). Vérifié toutes les ~5 s ; tout changement est remis à 0 et tracé.
 *
 * Lecture DIRECTE ([read], fournisseur de réglages d'Android, sans lancer de processus) depuis le 05/12/2026 ; la
 * commande « settings » (un processus app_process complet à chaque fois) ne sert plus qu'à confirmer une valeur à
 * remettre à 0, à l'écrire, et à relire si la lecture directe échoue ou se contredit (elle est alors abandonnée pour
 * de bon : jamais de doute sur la barre).
 */
class SidebarLock(
    private val log: (String) -> Unit,
    private val read: (() -> String?)? = ::readDirect,
    private val settings: (Array<String>) -> Shell.Result = { Shell.run("settings", *it, timeoutMs = 3000) },
) {
    /** Lecture directe encore en service. */
    var direct = read != null; private set

    fun enforce() {
        var v = if (direct) readDirectOrGiveUp() else null
        if (v == null || needsReset(v)) {
            // Pas de lecture directe, ou valeur à corriger : la commande settings fait foi.
            val r = settings(arrayOf("get", "global", KEY))
            if (r.code != 0) return                   // lecture impossible : on ne conclut rien, nouvel essai dans 5 s
            val s = r.out.trim()
            if (v != null && !needsReset(s)) {
                direct = false
                log("barre latérale Screenmate : lecture directe contredite (« $v » au lieu de « $s »), retour à la commande settings")
            }
            v = s
        }
        if (!needsReset(v)) return
        val w = settings(arrayOf("put", "global", KEY, "0"))
        log("barre latérale Screenmate : valeur « $v » remise à 0 (${if (w.code == 0) "fait" else "ÉCHEC : " + w.out.trim()})")
    }

    /** Valeur lue directement (« null » = clé absente) ; null = lecture impossible, et lecture directe abandonnée. */
    private fun readDirectOrGiveUp(): String? {
        val r = runCatching { read!!.invoke() ?: "null" }
        if (r.isSuccess) return r.getOrThrow()
        direct = false
        log("barre latérale Screenmate : lecture directe impossible (${r.exceptionOrNull()}), retour à la commande settings")
        return null
    }

    companion object {
        const val KEY = "screenmate_sidebar_visible"
        /** Toute valeur autre que « 0 » (y compris clé absente « null ») doit être ramenée à 0. */
        fun needsReset(value: String): Boolean = value.trim() != "0"

        /**
         * Settings.Global lu dans le processus de l'assistant, par le fournisseur « settings » lui-même (appel
         * « GET_global », comme scrcpy en root) : un ContentResolver sur le contexte système d'app_process est refusé
         * (« Unable to find app for caller », vu sur le banc le 05/12/2026). Même mécanisme que la surface de Cockpit
         * ([VirtualScreen.fetchSurface]). Valeur nulle = clé absente.
         */
        private fun readDirect(): String? {
            val iam = Class.forName("android.app.IActivityManager")
            val am = android.app.ActivityManager::class.java.getMethod("getService").invoke(null)!!
            val token = android.os.Binder()
            val get = iam.methods.first { it.name == "getContentProviderExternal" && it.parameterTypes.size == 4 }
            val holder = unwrap { get.invoke(am, AUTHORITY, 0, token, "cockpit_helper") }
                ?: throw IllegalStateException("fournisseur de réglages introuvable")
            try {
                val provider = holder.javaClass.getField("provider").get(holder)!!
                val icp = Class.forName("android.content.IContentProvider")
                val call = icp.getMethod("call", android.content.AttributionSource::class.java, String::class.java,
                    String::class.java, String::class.java, android.os.Bundle::class.java)
                val attr = android.content.AttributionSource.Builder(android.os.Process.myUid()).setPackageName("root").build()
                val b = unwrap { call.invoke(provider, attr, AUTHORITY, "GET_global", KEY, null) } as android.os.Bundle?
                return b?.getString("value")
            } finally {
                runCatching { iam.methods.first { it.name == "removeContentProviderExternalAsUser" }.invoke(am, AUTHORITY, token, 0) }
            }
        }

        private const val AUTHORITY = "settings"

        private inline fun unwrap(f: () -> Any?): Any? =
            try { f() } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException ?: e }
    }
}
