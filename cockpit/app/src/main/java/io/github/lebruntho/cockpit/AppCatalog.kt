package io.github.lebruntho.cockpit

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import io.github.lebruntho.cockpit.root.PackagePolicy
import java.util.concurrent.Executors

/**
 * Applis lançables du boîtier (tuiles et tiroir « Toutes les applis »), limitées à celles que
 * l'assistant accepte dans l'écran virtuel ([PackagePolicy.allowedInPane]).
 *
 * Charger toutes les icônes prend du temps : le catalogue complet est chargé HORS du fil principal et
 * gardé en cache ([load]) ; [find] ne lit qu'un paquet, sans icône.
 */
object AppCatalog {
    /** [system] : appli d'origine du système ; [updatedSystem] : appli système mise à jour (Play Store). Tri du tiroir. */
    data class App(val label: String, val component: ComponentName, val icon: Drawable? = null,
                   val system: Boolean = false, val updatedSystem: Boolean = false,
                   /** Jeu ou émulateur ([GameApps]) : rangé dans le dossier « Jeux » de l'accueil, pas dans « Toutes ». */
                   val game: Boolean = false)

    const val CARPLAY = "co.screenmate.carplay"
    const val YOUTUBE_OFFICIEL = "com.google.android.youtube"
    const val YOUTUBE_REVANCED = "app.revanced.android.youtube"
    /** YouTube : ReVanced (SponsorBlock, sans pub) de préférence s'il est installé, sinon l'appli officielle. */
    val YOUTUBE = listOf(YOUTUBE_REVANCED, YOUTUBE_OFFICIEL)
    const val APPLE_MUSIC = "com.apple.android.music"
    /** Jellyfin : Findroid de préférence, sinon le client officiel. */
    val JELLYFIN = listOf("dev.jdtech.jellyfin", "org.jellyfin.mobile")
    const val MESSENGER = "com.facebook.orca"
    const val GMAIL = "com.google.android.gm"

    private val exec = Executors.newSingleThreadExecutor { Thread(it, "catalogue").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** Dernier catalogue complet chargé (null = jamais chargé). */
    @Volatile var cached: List<App>? = null; private set

    /** (Re)charge le catalogue complet hors du fil principal ; [cb] reçoit la liste sur le fil principal. */
    fun load(ctx: Context, cb: (List<App>) -> Unit) {
        val app = ctx.applicationContext
        exec.execute {
            val l = runCatching { all(app) }.getOrElse { cached ?: emptyList() }
            // Mêmes applis qu'au relevé précédent (noms et composants) : on REND la liste déjà connue, avec ses icônes
            // déjà chargées dans la puce graphique. Sinon chaque ouverture de « Toutes » rechargeait toutes les icônes
            // et reconstruisait tuiles, tiroir et en-tête (images saccadées mesurées le 05/12/2026).
            val old = cached
            val same = old != null && old.size == l.size && old.indices.all { old[it].label == l[it].label && old[it].component == l[it].component }
            val out = if (same) old!! else l
            cached = out
            main.post { cb(out) }
        }
    }

    /**
     * Icône affichée pour un paquet. YouTube ReVanced prend l'icône de YouTube officiel quand l'appli officielle est
     * installée (30/11/2026 : « logo YouTube officiel préféré »).
     */
    fun iconOf(pm: android.content.pm.PackageManager, pkg: String, own: Drawable? = null): Drawable? {
        if (pkg == YOUTUBE_REVANCED) runCatching { pm.getApplicationIcon(YOUTUBE_OFFICIEL) }.getOrNull()?.let { return it }
        // Icône « nue » (glyphe sur fond transparent) : posée sur une tuile, voir [io.github.lebruntho.cockpit.ui.IconTile].
        return io.github.lebruntho.cockpit.ui.IconTile.of(own ?: runCatching { pm.getApplicationIcon(pkg) }.getOrNull())
    }

    /** Nom affiché : YouTube ReVanced s'appelle simplement « YouTube ». */
    fun labelOf(pkg: String, own: String): String = if (pkg == YOUTUBE_REVANCED) "YouTube" else own

    /** Lent (icônes) : à n'appeler que hors du fil principal. */
    private fun all(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != ctx.packageName && PackagePolicy.allowedInPane(it.activityInfo.packageName) }
            .map {
                val flags = it.activityInfo.applicationInfo?.flags ?: 0
                App(labelOf(it.activityInfo.packageName, it.loadLabel(pm).toString()), ComponentName(it.activityInfo.packageName, it.activityInfo.name), iconOf(pm, it.activityInfo.packageName, it.loadIcon(pm)),
                    system = flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    updatedSystem = flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                    game = GameApps.isGame(it.activityInfo.packageName,
                        declared = it.activityInfo.applicationInfo?.category == ApplicationInfo.CATEGORY_GAME))
            }
            .sortedBy { it.label.lowercase() }
    }

    /** Activité de lancement d'un paquet (rapide, sans icône) ; null si absent ou exclu de la zone. */
    fun find(ctx: Context, pkg: String): App? {
        if (pkg == ctx.packageName || !PackagePolicy.allowedInPane(pkg)) return null
        val pm = ctx.packageManager
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return null
        val info = pm.resolveActivity(intent, 0)?.activityInfo
        val c = intent.component ?: info?.let { ComponentName(it.packageName, it.name) } ?: return null
        return App(info?.loadLabel(pm)?.toString() ?: pkg, c)
    }
}
