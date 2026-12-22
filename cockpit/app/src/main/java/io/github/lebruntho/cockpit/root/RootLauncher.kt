package io.github.lebruntho.cockpit.root

import android.content.Context
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.security.SecureRandom

/**
 * Lance l'assistant root en passant par l'adbd local du boîtier (127.0.0.1:5555), qui tourne en root.
 * L'appli utilise SA PROPRE clé ADB (dossier privé) : la première connexion affiche à l'écran la
 * demande « Autoriser le débogage ? » — cocher « Toujours autoriser ».
 */
class RootLauncher(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "adb").apply { mkdirs() }
    private val tokenFile = File(ctx.filesDir, "helper_token")

    /**
     * Secret partagé du canal appli ↔ assistant (256 bits, créé une fois, stockage privé de l'appli).
     * Il sert de clé HMAC ([Auth]) : il n'est jamais envoyé sur le réseau, même local.
     */
    @Synchronized
    fun token(): String {
        if (!tokenFile.exists() || tokenFile.length() < 32) {
            val b = ByteArray(32).also { SecureRandom().nextBytes(it) }
            tokenFile.writeText(b.joinToString("") { "%02x".format(it) })
        }
        return tokenFile.readText().trim()
    }

    private fun keyPair(): AdbKeyPair {
        val priv = File(dir, "adbkey")
        val pub = File(dir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        return AdbKeyPair.read(priv, pub)
    }

    /**
     * Démarre l'assistant (bloquant : à appeler hors du fil principal). Bloque aussi tant que la
     * demande d'autorisation ADB n'a pas été acceptée à l'écran. Renvoie la sortie de la commande.
     *
     * [killOld] : tuer d'abord un assistant existant. À ne demander QUE s'il ne répond plus : un
     * assistant qui répond se quitte par « QUIT » sur le canal authentifié (il rend alors l'écran
     * Tesla natif avant de sortir si son gardien est armé), ce qu'un kill ne lui laisse pas faire.
     */
    fun startHelper(allowCarActions: Boolean = false, killOld: Boolean = false, systemTweaks: Boolean = false): String {
        token()
        val apk = ctx.applicationInfo.sourceDir
        val flags = (if (allowCarActions) " --allow-car-actions" else "") + (if (systemTweaks) " --system-tweaks" else "")
        // pidof (nom exact du processus) et non « pkill -f », qui tuerait aussi ce shell-ci.
        val kill = if (killOld) "for p in \$(pidof ${Protocol.NICE_NAME}) ; do kill \$p ; done ; sleep 0.2 ; " else ""
        val cmd = kill +
            "CLASSPATH='$apk' setsid app_process /system/bin --nice-name=${Protocol.NICE_NAME} " +
            "${Protocol.HELPER_CLASS} --token-file '${tokenFile.absolutePath}' --port ${Protocol.PORT} " +
            "--client-uid ${android.os.Process.myUid()} --log-file ${Protocol.LOG_FILE}$flags " +
            // Rien d'autre ici : un processus de plus lancé dans ce shell (la veille, 17/12) le gardait ouvert,
            // adb.shell() ne rendait jamais la main et Cockpit restait sur « Cockpit démarre… ».
            "> ${Protocol.BOOT_LOG_FILE} 2>&1 < /dev/null & sleep 0.3 ; echo lancé"
        Dadb.create("127.0.0.1", 5555, keyPair()).use { adb ->
            val r = adb.shell(cmd)
            return (r.output + r.errorOutput).trim()
        }
    }
}
