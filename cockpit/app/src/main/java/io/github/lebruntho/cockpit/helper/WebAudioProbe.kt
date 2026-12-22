package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.audio.WebAudio
import io.github.lebruntho.cockpit.emu.Emu
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Commande « WEB_AUDIO » de l'assistant : état du son par le navigateur Tesla, en LECTURE SEULE (aucun fichier écrit,
 * aucune commande lancée, aucun réglage du fabricant touché). Voir [WebAudio] pour les critères.
 * Sur émulateur seulement ([Emu.ON]) : état simulé par la propriété debug.cockpit.emu.webaudio (off, ap, client, ok).
 */
object WebAudioProbe {
    fun read(): String {
        if (Emu.ON) return WebAudio.encode(WebAudio.emu(Emu.prop("debug.cockpit.emu.webaudio")))
        val ap = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { ni ->
                ni.inetAddresses.toList().any { it is Inet4Address && it.hostAddress == WebAudio.BOX_IP }
            }
        }.getOrDefault(false)
        fun text(path: String) = runCatching { File(path).readText() }.getOrDefault("")
        val tcp = text("/proc/net/tcp") + "\n" + text("/proc/net/tcp6")
        return WebAudio.encode(WebAudio.state(ap, text("/proc/net/arp"), tcp))
    }
}
