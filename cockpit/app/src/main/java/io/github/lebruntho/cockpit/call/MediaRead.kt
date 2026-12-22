package io.github.lebruntho.cockpit.call

/**
 * Relecture des sessions média HORS du fil principal (logique pure, testée sur JVM). Avant, la carte « Reprendre »
 * relisait toutes les sessions chaque seconde sur le fil principal (plusieurs appels au système par session, vignette
 * comprise). Ici : une seule relecture à la fois ; une demande arrivée pendant une relecture n'en empile pas une
 * autre, elle en fait repartir UNE à la fin (le dernier état est donc toujours lu).
 */
class LatestOnly {
    private var running = false
    private var again = false

    /** Demande de relecture. Vrai : la lancer maintenant. Faux : une relecture est en cours, elle sera suivie d'une autre. */
    @Synchronized fun request(): Boolean {
        if (running) { again = true; return false }
        running = true
        return true
    }

    /** Relecture finie. Vrai : une demande est arrivée entre-temps, il faut en relancer une ([request]). */
    @Synchronized fun done(): Boolean {
        running = false
        return again.also { again = false }
    }
}

/**
 * Vignette déjà lue pour le titre en cours de chaque appli : tant que le titre ne change pas (et que la session n'a
 * pas annoncé de nouvelles données, voir [forget]), l'image n'est pas redemandée ni redécodée à chaque relecture.
 * Une vignette absente n'est jamais retenue : elle arrive souvent après le titre.
 */
class MediaArtCache<T : Any> {
    private val byPkg = HashMap<String, Pair<String?, T>>()

    /** Vignette de [pkg] pour [title] : celle déjà lue si le titre est le même, sinon [fetch] (retenue si non nulle). */
    @Synchronized fun get(pkg: String, title: String?, fetch: () -> T?): T? {
        byPkg[pkg]?.let { (t, art) -> if (t == title) return art }
        val art = fetch()
        if (art != null) byPkg[pkg] = title to art else byPkg.remove(pkg)
        return art
    }

    /** La session de [pkg] annonce de nouvelles données : sa vignette sera relue (même titre, autre image). */
    @Synchronized fun forget(pkg: String) { byPkg.remove(pkg) }

    /** Ne garde que les applis de [pkgs] (sessions fermées : leur image est rendue). */
    @Synchronized fun keep(pkgs: Collection<String>) { byPkg.keys.retainAll(pkgs.toSet()) }

    @Synchronized fun clear() = byPkg.clear()
}
