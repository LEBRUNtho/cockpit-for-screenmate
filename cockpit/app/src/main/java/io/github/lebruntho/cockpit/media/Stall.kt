package io.github.lebruntho.cockpit.media

import io.github.lebruntho.cockpit.AppCatalog

/**
 * Chien de garde « YouTube charge à l'infini » (passe 4, 07/12/2026) : partie PURE, testée sur JVM.
 *
 * YouTube ReVanced 20.40.45 peut rester en chargement sans fin quand le flux qu'il lit est refusé par YouTube (blocage
 * connu « à 1:00 »). On le voit dans sa session média : état BUFFERING qui ne finit pas. Règle :
 * - seulement la session de YouTube ReVanced ;
 * - chargement ININTERROMPU depuis [STALL_MS] → une relance (la vidéo rouverte à la même position, ce qui refait la
 *   demande de flux) ;
 * - au plus [MAX_RELANCES] relances par vidéo, espacées d'au moins [STALL_MS] ; le compteur repart quand la lecture a
 *   tenu [OK_MS] ou quand la vidéo change ;
 * - rien si la voiture n'a pas de réseau (l'appelant le dit) : un chargement sans réseau n'est pas un blocage.
 */
class Stall {
    companion object {
        const val STALL_MS = 20_000L
        const val OK_MS = 60_000L
        const val MAX_RELANCES = 2
    }

    private var titre: String? = null
    private var since = -1L          // début du chargement en cours, -1 = pas en chargement
    private var playingSince = -1L
    private var lastRelance = -1L
    var relances = 0; private set

    /**
     * Relevé de la session active à l'instant monotone [now] ; vrai = relancer maintenant.
     * [buffering] : état BUFFERING ; [playing] : état PLAYING ; [reseau] : réseau validé.
     */
    fun update(pkg: String?, titre: String?, buffering: Boolean, playing: Boolean, reseau: Boolean, now: Long): Boolean {
        if (pkg !in AppCatalog.YOUTUBE) { reset(null); return false }
        if (titre != this.titre) reset(titre)
        if (playing) {
            since = -1L
            if (playingSince < 0) playingSince = now
            if (now - playingSince >= OK_MS) relances = 0
            return false
        }
        playingSince = -1L
        if (!buffering) { since = -1L; return false }
        if (since < 0) since = now
        if (!reseau || relances >= MAX_RELANCES) return false
        if (now - since < STALL_MS) return false
        if (lastRelance >= 0 && now - lastRelance < STALL_MS) return false
        relances++; lastRelance = now; since = now
        return true
    }

    private fun reset(t: String?) { titre = t; since = -1L; playingSince = -1L; lastRelance = -1L; relances = 0 }
}
