package io.github.lebruntho.cockpit

import android.content.Context
import android.graphics.Rect
import io.github.lebruntho.cockpit.home.ResumeCard
import io.github.lebruntho.cockpit.media.ResumePoint
import io.github.lebruntho.cockpit.ui.ThemePref

/** Réglages persistants de Cockpit. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("cockpit", Context.MODE_PRIVATE)

    /**
     * Rectangle de la carte Tesla dans l'image 1920×1200 (mesuré sur une capture réelle :
     * panneau gauche 0…739, barre du bas 1100…1199). C'est là que se pose la fenêtre Android.
     */
    var mapRect: Rect
        get() = parseRect(sp.getString("map_rect", null), stripHeight) ?: Rect(DEFAULT_MAP)
        set(v) = sp.edit().putString("map_rect", "${v.left},${v.top},${v.right},${v.bottom}").apply()

    /**
     * Hauteur (px) de l'en-tête de Cockpit en haut du rectangle (accueil, retour, récents, ⤢, ⚙). 64 px depuis la
     * refonte du 30/11/2026 ; un 84 enregistré (ancienne valeur par défaut) est lu comme 64. Elle fixe aussi la
     * hauteur de l'écran virtuel et la résolution CarPlay fixe ([MainActivity.carPlayRes]).
     */
    var stripHeight: Int
        get() = stripFromSaved(if (sp.contains("strip_height")) sp.getInt("strip_height", STRIP_H) else null)
        set(v) = sp.edit().putInt("strip_height", v.coerceIn(56, 200)).apply()

    var mode: Mode
        get() = runCatching { Mode.valueOf(sp.getString("mode", null) ?: "") }.getOrDefault(Mode.CONDUITE)
        set(v) = sp.edit().putString("mode", v.name).apply()

    /** ⚙ > Avancé « Mesures de débit » (journal radio de l'assistant, [io.github.lebruntho.cockpit.helper.RadioLog]). */
    var radioTests: Boolean
        get() = sp.getBoolean("radio_tests", false)
        set(v) = sp.edit().putBoolean("radio_tests", v).apply()

    /** Avertissement du premier lancement accepté : avant, aucun assistant root ni service réseau n'est démarré. */
    var accepted: Boolean
        get() = sp.getBoolean("accepted_v1", false)
        set(v) = sp.edit().putBoolean("accepted_v1", v).apply()

    /**
     * Réglages du système que l'assistant modifie pour la fluidité (voir docs/SYSTEM-CHANGES.md) : ÉTEINT par défaut.
     * Lu au lancement de l'assistant, donc pris en compte au prochain démarrage du boîtier.
     */
    var systemTweaks: Boolean
        get() = sp.getBoolean("system_tweaks", false)
        set(v) = sp.edit().putBoolean("system_tweaks", v).apply()

    /** Code d'association de l'iPhone ([io.github.lebruntho.cockpit.media.Pairing]), tiré au hasard au premier besoin. */
    var pairingCode: String
        get() = sp.getString("pairing_code", null) ?: io.github.lebruntho.cockpit.media.Pairing.newCode().also { pairingCode = it }
        set(v) = sp.edit().putString("pairing_code", v).apply()

    var debugOverlay: Boolean
        get() = sp.getBoolean("debug", false)
        set(v) = sp.edit().putBoolean("debug", v).apply()

    /**
     * « Notifications dans Cockpit » (actif par défaut) : les bandeaux tête haute d'Android sont coupés
     * et Cockpit affiche lui-même les notifications dans sa zone. Désactivé : réglage Android d'origine rendu.
     */
    /**
     * Tactile vers la Tesla : 0 coupé, 1 panneau gauche seul, 2 tout l'écran sauf la zone de Cockpit. Coupé
     * par défaut dans la version publique ; en 2, l'interface Tesla s'utilise normalement sans jamais quitter le Screenmate ;
     * Cockpit n'est qu'une appli de plus qu'on ouvre et qu'on ferme). Non nul : l'assistant est lancé avec les actions voiture (gardien réel compris).
     */
    var teslaTouch: Int
        get() = sp.getInt("tesla_touch", 0).coerceIn(0, 2)
        set(v) = sp.edit().putInt("tesla_touch", v.coerceIn(0, 2)).apply()

    /** À l'arrêt, ramener la carte Tesla à droite (glissement simulé du constructeur) quand la voiture occupe tout l'écran. */
    var splitInPark: Boolean
        get() = sp.getBoolean("split_in_park", false)
        set(v) = sp.edit().putBoolean("split_in_park", v).apply()

    /** Cockpit s'efface tant qu'une fenêtre Tesla est ouverte derrière lui (lu dans l'image), puis revient. */
    var teslaWindowClose: Boolean
        get() = sp.getBoolean("tesla_window_close", true)
        set(v) = sp.edit().putBoolean("tesla_window_close", v).apply()

    /**
     * Clignotant en roulant : Cockpit s'efface (caméra d'angle mort de la Tesla), puis revient ([io.github.lebruntho.cockpit.drive.TurnWatch]).
     * ÉTEINT par défaut depuis le 08/12/2026 : sa vignette d'angle mort est réglée à GAUCHE dans la Tesla, hors de
     * la zone de Cockpit. Nouvelle clé pour que l'ancienne valeur enregistrée (« turn_hide », vraie) ne s'applique plus.
     */
    var turnHide: Boolean
        get() = sp.getBoolean("turn_hide_v2", false)
        set(v) = sp.edit().putBoolean("turn_hide_v2", v).apply()

    /** Applis récentes de l'en-tête (paquets, la plus récente en tête). */
    var recents: String?
        get() = sp.getString("recents", null)
        set(v) = sp.edit().putString("recents", v).apply()

    /** Applis épinglées sur l'accueil ([io.github.lebruntho.cockpit.home.HomePins]) ; null = liste par défaut. */
    var pins: String?
        get() = sp.getString("pins", null)
        set(v) = sp.edit().putString("pins", v).apply()

    /** Applis masquées du tiroir « Toutes » ([io.github.lebruntho.cockpit.home.HiddenApps]) ; null = liste par défaut. */
    var hiddenApps: String?
        get() = sp.getString("hidden_apps", null)
        set(v) = sp.edit().putString("hidden_apps", v).apply()

    /** Dernier média lu (carte « Reprendre » quand plus aucune session n'existe) : paquet, titre, sous-titre. */
    var lastMedia: ResumeCard?
        get() {
            val pkg = sp.getString("media_pkg", null) ?: return null
            val title = sp.getString("media_title", null) ?: return null
            return ResumeCard(pkg, title, sp.getString("media_sub", null), playing = false, live = false)
        }
        set(v) = sp.edit().apply {
            if (v == null) { remove("media_pkg"); remove("media_title"); remove("media_sub") }
            else { putString("media_pkg", v.pkg); putString("media_title", v.title); putString("media_sub", v.subtitle) }
        }.apply()

    /**
     * Point de reprise du dernier média (identifiant YouTube, position, durée), écrit par [io.github.lebruntho.cockpit.media.ResumeMemory].
     * Rapporté à une clé « appli|titre » : une carte d'un autre titre l'ignore. Absent (cartes d'avant le 19/12) = null.
     */
    var resumePoint: ResumePoint?
        get() {
            val key = sp.getString("media_point_key", null) ?: return null
            return ResumePoint(key, sp.getString("media_video_id", null),
                sp.getLong("media_pos", -1L).takeIf { it >= 0 }, sp.getLong("media_dur", -1L).takeIf { it > 0 },
                sp.getLong("media_point_at", 0L))
        }
        set(v) = sp.edit().apply {
            if (v == null) { remove("media_point_key"); remove("media_video_id"); remove("media_pos"); remove("media_dur"); remove("media_point_at") }
            else {
                putString("media_point_key", v.key)
                if (v.videoId == null) remove("media_video_id") else putString("media_video_id", v.videoId)
                putLong("media_pos", v.positionMs ?: -1L); putLong("media_dur", v.durationMs ?: -1L); putLong("media_point_at", v.updatedAt)
            }
        }.apply()

    /** Clé (« appli|titre ») de la vignette gardée dans files/reprendre.png ; null = aucune. */
    var lastMediaArt: String?
        get() = sp.getString("media_art", null)
        set(v) = sp.edit().apply { if (v == null) remove("media_art") else putString("media_art", v) }.apply()

    /** Tactile vers la Tesla aussi en roulant (défaut de la version publique : non). */
    var teslaTouchDriving: Boolean
        get() = sp.getBoolean("tesla_touch_driving", false)
        set(v) = sp.edit().putBoolean("tesla_touch_driving", v).apply()

    var notifInCockpit: Boolean
        get() = sp.getBoolean("notif_in_cockpit", true)
        set(v) = sp.edit().putBoolean("notif_in_cockpit", v).apply()

    /**
     * « CarPlay connecté en arrière-plan » : null tant que l'utilisateur ne l'a jamais mis en service (rien ne
     * démarre alors tout seul) ; vrai dès le premier allumage de l'interrupteur CarPlay — la session est
     * ensuite démarrée à chaque lancement de Cockpit et au démarrage du boîtier ; faux quand il l'éteint.
     */
    var carPlayBackground: Boolean?
        get() = if (sp.contains("carplay_background")) sp.getBoolean("carplay_background", false) else null
        set(v) = sp.edit().apply { if (v == null) remove("carplay_background") else putBoolean("carplay_background", v) }.apply()

    /**
     * Résolution CarPlay fixe, calée sur la zone du mode Conduite (défaut). Faux : résolution adaptative
     * du constructeur (image à la taille exacte de la zone, mais session relancée — écran noir et son
     * coupé quelques secondes — à chaque passage Conduite ↔ Plein écran).
     */
    /**
     * Réglage ⚙ « Taille des applis » : densité de l'écran virtuel (05/12/2026). 0 = Normale (240 : 778 dp de large,
     * les applis prennent leur mise en page TABLETTE, petite), 1 = Grande (320 : 584 dp, mise en page téléphone, gros
     * boutons ; défaut), 2 = Très grande (360 : 519 dp ; Apple Music y tronque ses libellés).
     */
    var appScale: Int
        get() = sp.getInt("app_scale", 1).coerceIn(0, APP_DPI.size - 1)
        set(v) = sp.edit().putInt("app_scale", v.coerceIn(0, APP_DPI.size - 1)).apply()
    val appDpi: Int get() = APP_DPI[appScale]

    /**
     * Densité de l'écran virtuel quand [pkg] est affichée. YouTube (07/12/2026 : « pleine largeur,
     * boutons moyens ») : au-delà de « Normale », 256 au lieu de 320/360. À 256 la zone 1168×960 fait 730×600 dp,
     * soit la présentation TABLETTE de YouTube (plus petit côté ≥ 600 dp) sur toute la largeur, sans les bandes de la
     * zone carrée ni le plein écran forcé de la présentation téléphone en paysage ([io.github.lebruntho.cockpit.call.CarPlayRes]).
     */
    fun dpiFor(pkg: String?): Int =
        if (appScale >= 1 && (pkg in io.github.lebruntho.cockpit.call.CarPlayRes.SQUARE_APPS || pkg in WideApps.ALL)) YOUTUBE_DPI else appDpi

    var carPlayFixedRes: Boolean
        get() = sp.getBoolean("carplay_fixed_res", true)
        set(v) = sp.edit().putBoolean("carplay_fixed_res", v).apply()

    /** Réglage ⚙ « Thème » : suivre la Tesla (défaut), clair ou sombre. */
    var themePref: ThemePref
        get() = runCatching { ThemePref.valueOf(sp.getString("theme_pref", null) ?: "") }.getOrDefault(ThemePref.TESLA)
        set(v) = sp.edit().putString("theme_pref", v.name).apply()

    /** Dernier mode sombre lu sur la Tesla (VHAL 557843047) ; null = jamais lu. Sert quand la propriété est indisponible. */
    var teslaDark: Boolean?
        get() = if (sp.contains("tesla_dark")) sp.getBoolean("tesla_dark", true) else null
        set(v) = sp.edit().apply { if (v == null) remove("tesla_dark") else putBoolean("tesla_dark", v) }.apply()

    companion object {
        val DEFAULT_MAP = Rect(740, 52, 1920, 1100)
        /** Hauteur de l'en-tête (px) depuis la refonte du 30/11/2026 ; [LEGACY_STRIP_H] = ancienne valeur par défaut. */
        val APP_DPI = intArrayOf(240, 320, 360)
        /** Densité de YouTube en « Grande » et « Très grande » : voir [dpiFor]. */
        const val YOUTUBE_DPI = 256
        const val STRIP_H = 80
        const val LEGACY_STRIP_H = 84

        /** Hauteur d'en-tête à partir de la valeur enregistrée (null = jamais enregistrée). */
        fun stripFromSaved(saved: Int?): Int = when (saved) {
            null, LEGACY_STRIP_H, 64 -> STRIP_H   // 84 puis 64 : anciennes valeurs par défaut
            else -> saved.coerceIn(56, 200)
        }
        /** Limites de l'assistant pour l'écran virtuel (VD_ATTACH : largeur ≥ 320, hauteur ≥ 240). */
        const val MIN_PANE_W = 320
        const val MIN_PANE_H = 240
        const val TESLA_W = 1920
        const val TESLA_H = 1200

        /** « l,t,r,b » sans contrôle de bornes (zones vidéo renvoyées par l'assistant). */
        fun parseAnyRect(s: String?): Rect? {
            val p = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return null
            return if (p.size == 4) Rect(p[0], p[1], p[2], p[3]) else null
        }

        /**
         * Rectangle de la carte « l,t,r,b » dans l'image 1920×1200. La zone d'applis (rectangle moins le
         * bandeau de [stripHeight]) doit respecter les limites de l'assistant, sinon VD_ATTACH serait refusé.
         */
        fun parseRect(s: String?, stripHeight: Int): Rect? {
            val p = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return null
            if (p.size != 4) return null
            val r = Rect(p[0], p[1], p[2], p[3])
            val ok = r.left >= 0 && r.top >= 0 && r.right <= TESLA_W && r.bottom <= TESLA_H &&
                r.width() >= maxOf(400, MIN_PANE_W) && r.height() - stripHeight >= MIN_PANE_H
            return if (ok) r else null
        }
    }
}

/** CONDUITE = panneau affiché sur la zone de la carte ; TESLA = panneau effacé (marche arrière, fenêtre Tesla, clignotant). */
enum class Mode(val label: String) { CONDUITE("Affiché"), TESLA("Effacé") }

/** Applis vidéo connues : leur Picture-in-Picture est coupé par l'assistant (la vignette s'ouvrirait sur l'écran réel). */
/**
 * Applis qui se verrouillent d'elles-mêmes en portrait (présentation téléphone) et s'affichaient en colonne
 * étroite entre deux bandes noires. L'assistant leur impose l'orientation libre (surcharges de compatibilité
 * Android OVERRIDE_UNDEFINED_ORIENTATION_TO_NOSENSOR + OVERRIDE_ANY_ORIENTATION) et Cockpit les affiche à la
 * densité de YouTube (256) : pleine largeur, texte lisible. Messenger : vu et validé le 11/12/2026.
 */
object WideApps {
    // CastBay (récepteur AirPlay, 13/12/2026) refuse de démarrer en présentation téléphone : il lui faut la tablette.
    val ALL = setOf("com.facebook.orca", "com.weenas.castbay")
}

/**
 * Dossier « Jeux » de l'accueil (13/12/2026) : émulateurs et jeux du boîtier, sortis de « Toutes » pour ne pas la
 * noyer. Y entre toute appli qui se déclare « jeu » auprès d'Android, plus les émulateurs connus qui ne le font pas.
 */
object GameApps {
    val KNOWN = setOf(
        "com.retroarch", "com.retroarch.aarch64", "com.swordfish.lemuroid", "org.ppsspp.ppsspp", "com.flycast.emulator",
        "org.dolphinemu.dolphinemu", "com.github.stenzek.duckstation", "me.magnum.melonds", "org.mupen64plusae.v3.alpha",
        "org.citra.emu", "io.github.lime3ds.android", "io.github.azahar_emu.azahar", "xyz.aethersx2.android",
    )

    fun isGame(pkg: String, declared: Boolean): Boolean = declared || pkg in KNOWN
}

object VideoApps {
    val DEFAULT = setOf(
        "com.google.android.youtube", "app.revanced.android.youtube", "dev.jdtech.jellyfin", "org.jellyfin.mobile",
        "net.oqee.androidmobile",   // Free TV (ex-OQEE), installée le 11/12/2026
    )
}
