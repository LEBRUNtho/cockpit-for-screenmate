package io.github.lebruntho.cockpit.ui

/**
 * Débit moyen de l'image Tesla sur une fenêtre longue ([windowMs]), pour le journal : la mesure se lit alors par
 * `logcat -s Cockpit`, SANS afficher les infos de contrôle (leur fond translucide agrandit la zone de la fenêtre de
 * Cockpit que la puce graphique doit mélanger à l'image Tesla : la mesure à l'écran pèse sur ce qu'elle mesure).
 * Logique pure, testée sur JVM.
 */
class FpsMeter(private val windowMs: Long = 10_000L) {
    private var startAt = 0L
    private var startFrames = 0L

    /** À appeler régulièrement avec le compteur d'images. Rend le débit (i/s) quand une fenêtre se termine, sinon null. */
    fun sample(frames: Long, now: Long): Float? {
        if (startAt == 0L || frames < startFrames || now < startAt) { startAt = now; startFrames = frames; return null }
        if (now - startAt < windowMs) return null
        val fps = (frames - startFrames) * 1000f / (now - startAt)
        startAt = now; startFrames = frames
        return fps
    }
}
