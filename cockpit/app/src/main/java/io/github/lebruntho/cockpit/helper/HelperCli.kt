package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.root.HelperClient
import io.github.lebruntho.cockpit.root.Protocol
import java.io.File
import kotlin.system.exitProcess

/**
 * Petit client en ligne de commande pour les essais (remplace « nc » : le canal exige maintenant la
 * poignée de main HMAC). À lancer en root sur le boîtier :
 *   CLASSPATH=<apk> app_process /system/bin io.github.lebruntho.cockpit.helper.HelperCli \
 *       --token-file /data/user/10/io.github.lebruntho.cockpit/files/helper_token "PING" "VD_INFO" …
 */
object HelperCli {
    @JvmStatic
    fun main(args: Array<String>) {
        var tokenFile: String? = null
        var port = Protocol.PORT
        val cmds = ArrayList<String>()
        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--token-file" -> tokenFile = args[++i]
                "--port" -> port = args[++i].toInt()
                else -> cmds += args[i]
            }
            i++
        }
        val token = runCatching { File(tokenFile!!).readText().trim() }.getOrNull()
        if (token == null) { System.err.println("usage : HelperCli --token-file <fichier> [--port N] CMD…"); exitProcess(2) }
        var code = 0
        HelperClient(token, port).use { c ->
            c.connect(1000)
            for (cmd in cmds) {
                try { println("$cmd → OK ${c.request(cmd)}") } catch (e: Exception) { println("$cmd → ERR ${e.message}"); code = 1 }
            }
        }
        exitProcess(code)
    }
}
