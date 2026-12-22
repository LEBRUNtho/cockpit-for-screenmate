package io.github.lebruntho.cockpit.root

/**
 * Constantes partagées entre l'appli et l'assistant root.
 * Protocole : lignes de texte (1024 caractères au plus) sur TCP local (127.0.0.1). La connexion
 * commence par l'authentification mutuelle décrite dans [Auth] ; ensuite une commande par ligne,
 * réponse « OK … » ou « ERR … ». Après « TOUCHSTREAM » : flux tactile sans réponse.
 */
object Protocol {
    const val PORT = 47610
    /** Boucle locale IPv4 explicite (getLoopbackAddress() renvoie ::1 sur Android). */
    val LOOPBACK: java.net.InetAddress get() = java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    const val NICE_NAME = "cockpit_helper"
    const val HELPER_CLASS = "io.github.lebruntho.cockpit.helper.HelperMain"
    /** Journal de l'assistant (écrit par lui, plafonné à ~1 Mo ; l'ancien passe en « .1 »). */
    const val LOG_FILE = "/data/local/tmp/cockpit_helper.log"
    /** Sortie brute du lancement (erreurs avant l'ouverture du journal, pile d'un plantage). */
    const val BOOT_LOG_FILE = "/data/local/tmp/cockpit_helper.out"

    // Sources vidéo du MCU (co.teslogic.SourceType)
    const val SOURCE_ECU = 0   // écran Tesla natif
    const val SOURCE_SOM = 1   // sortie Android du Screenmate

    // Repère tactile du MCU (étude § 1) : axes permutés, x = axe VERTICAL de l'image, y = axe HORIZONTAL.
    const val MCU_X_MAX = 1200
    const val MCU_Y_MAX = 1920
    const val MCU_MAX_POINTS = 10
    /** Pression d'un point tactile : plage SUPPOSÉE (aucune appli du constructeur n'appelle setTouchscreenPoints). */
    const val MCU_PRESSURE_MAX = 255

    // Propriétés VHAL constructeur (lecture seule)
    const val PROP_GEAR = 557842732       // 0 invalide, 1 P, 2 R, 3 N, 4 D, 7 indisponible
    const val PROP_SPEED = 557842757      // vitesse affichée (unité d'affichage)
    const val PROP_SPEED_UNIT = 557842758 // 0 mph, 1 km/h
    /** Propriété standard Android PERF_VEHICLE_SPEED : m/s, flottant. */
    const val PROP_VEHICLE_SPEED = 291504647

    // Bande conduite (DRIVE_INFO, lecture seule). Noms et valeurs : table co.teslogic VendorVehiclePropertyIds
    // (APK co.teslogic.screenmate de l'inventaire) ; identifiants recoupés avec les applis Screenmate 1.1.0h.
    /** VCFRONT_INDICATOR_LEFT_REQUEST : 0 éteint, 1 impulsion, 2 maintenu (commodo). */
    const val PROP_TURN_LEFT = 557843432
    /** VCFRONT_INDICATOR_RIGHT_REQUEST : idem. */
    const val PROP_TURN_RIGHT = 557843434
    /** DAS_AUTOPILOT_STATE : 0 désactivé, 1 indisponible, 2 disponible, 3 actif, 4 actif restreint, 5 NOA, 6 FSD, 8/9 abandon, 14 défaut, 15 SNA. */
    const val PROP_AUTOPILOT_STATE = 557843683
    /** DAS_AUTOPILOT_HANDS_ON_STATE : 0–2 rien, 3 demande visuelle, 4/5 carillon, 6 ralentissement, 7 « struck out », 8 suspendu, 9/10 carillon renforcé, 15 SNA. */
    const val PROP_HANDS_ON = 557843682
    /** DI_CRUISE_STATE : 0 indisponible, 1 veille, 2 actif, 3 arrêt maintenu, 4 accélérateur forcé, 5 défaut, 6/7 pré-défaut/pré-annulation. */
    const val PROP_CRUISE_STATE = 557843805
    /** DI_CRUISE_SET_SPEED : flottant, unité DI_CRUISE_SET_SPEED_UNITS. */
    const val PROP_CRUISE_SET_SPEED = 559940955
    /** DI_CRUISE_SET_SPEED_UNITS : 0 mph, 1 km/h. */
    const val PROP_CRUISE_SET_UNIT = 557843804
    /** DAS_BLIND_SPOT_REAR_LEFT : 0 rien, 1 alerte niveau 1, 2 niveau 2 (3 = SNA d'après la DBC). */
    const val PROP_BLIND_LEFT = 557843685
    /** DAS_BLIND_SPOT_REAR_RIGHT : idem. */
    const val PROP_BLIND_RIGHT = 557843686
    /** DAS_FORWARD_COLLISION_WARNING : 0 rien, 1 alerte collision avant. Absent des applis 1.1.0h : identifiant tiré de la table (voisins 557843702/704 confirmés). */
    const val PROP_FORWARD_COLLISION = 557843703
    /** DAS_SIDE_COLLISION_WARNING : 0 rien, 1 gauche, 2 droite, 3 des deux côtés. Même réserve que ci-dessus. */
    const val PROP_SIDE_COLLISION = 557843737
    /** DAS_LANE_DEPARTURE_WARNING : 0 rien, 1 gauche, 2 droite, 3 gauche sévère, 4 droite sévère. */
    const val PROP_LANE_DEPARTURE = 557843709

    /**
     * Réponse de DRIVE_INFO : « clé=valeur » séparés par des espaces, « null » = indisponible.
     * Ordre fixe ; (diagnostic : tools/h "DRIVE_INFO").
     */
    val DRIVE_INT_PROPS: List<Pair<String, Int>> = listOf(
        "gear" to PROP_GEAR, "speed" to PROP_SPEED, "unit" to PROP_SPEED_UNIT,
        "tl" to PROP_TURN_LEFT, "tr" to PROP_TURN_RIGHT,
        "ap" to PROP_AUTOPILOT_STATE, "hands" to PROP_HANDS_ON,
        "cruise" to PROP_CRUISE_STATE, "setu" to PROP_CRUISE_SET_UNIT,
        "bsl" to PROP_BLIND_LEFT, "bsr" to PROP_BLIND_RIGHT,
        "fcw" to PROP_FORWARD_COLLISION, "side" to PROP_SIDE_COLLISION, "lane" to PROP_LANE_DEPARTURE,
    )
    val DRIVE_FLOAT_PROPS: List<Pair<String, Int>> = listOf("set" to PROP_CRUISE_SET_SPEED)

    // Apparence jour/nuit (lecture seule)
    /**
     * UI_DISPLAY_IN_DARK_MODE : booléen, vrai = l'écran Tesla est en thème sombre. Nom lu dans fpd 1.1.0h
     * (table des propriétés de son tableau de bord) ; miscutils 1.1.0h (CarDarkModeObserver) la renvoie à
     * Android (`UiModeManager.setNightModeActivatedForCustomMode(2, …)`) quand le réglage Screenmate
     * « Thème du système » est sur Auto (mode nuit Android « custom_car »).
     */
    const val PROP_DARK_MODE = 557843047
    /**
     * UI_DISPLAY_BRIGHTNESS_LEVEL : flottant, luminosité de l'écran Tesla en % (lue par l'appli Screenmate,
     * bouton « couper tous les sons » : MuteAllCarSoundViewModel). Information seulement.
     */
    const val PROP_UI_BRIGHTNESS = 559940198
    /** Service HAL du MCU : sa commande de débogage `display get_brightness` (lecture) rend 0…255. */
    const val MCU_HAL_SERVICE = "vendor.teslogic.hardware.mcu.IMcu/default"

    // Notifications (phase 3)
    /** Écouteur de notifications de Cockpit, autorisé par l'assistant (NOTIF_LISTENER_ALLOW). */
    const val NOTIF_LISTENER = "io.github.lebruntho.cockpit/io.github.lebruntho.cockpit.notif.NotifListener"
    /** Valeur d'origine de heads_up_notifications_enabled, mémorisée par HEADS_UP_OFF (fichier root). */
    const val HEADS_UP_SAVE_FILE = "/data/local/tmp/cockpit_heads_up.orig"

    // Gardien
    /** Délai sans battement avant retour ECU (le fil d'interface de l'appli peut caler ~1 s). */
    const val WD_HEARTBEAT_TIMEOUT_MS = 2500L
    const val WD_FRAME_TIMEOUT_MS = 1000L
    /** Échéance « première image » après un armement ou une bascule vers SOM. */
    const val WD_FIRST_FRAME_MS = 5000L

    // Écran virtuel des applis (phase 2)
    const val VD_NAME = "cockpit-apps"
    const val VD_DPI = 240
    /** ContentProvider privé de Cockpit qui prête la Surface de sa zone d'applis à l'assistant (root seul). */
    const val PANE_AUTHORITY = "io.github.lebruntho.cockpit.pane"
    const val PANE_METHOD = "surface"

    const val CARPLAY_PACKAGE = "co.screenmate.carplay"
    const val CARPLAY_SERVICE = "co.screenmate.carplay/.service.CarPlaySessionService"
    /** Écran de l'appli CarPlay (singleTask), ouvert par l'assistant dans l'écran virtuel au démarrage de la session. */
    const val CARPLAY_ACTIVITY = "co.screenmate.carplay/.ui.MainActivity"
    const val CARPLAY_STOP_ACTION = "co.screenmate.carplay.action.STOP"
    const val CARPLAY_START_ACTION = "co.screenmate.carplay.action.START"
    /** Valeurs d'origine des réglages privés de l'appli CarPlay retouchés par l'assistant (fichier root). */
    const val CARPLAY_PREFS_SAVE_FILE = "/data/local/tmp/cockpit_carplay_prefs.orig"

    /**
     * Témoin laissé par l'ancienne fonction « Libérer le Bluetooth pour le téléphone » (retirée le 05/12/2026) : s'il
     * est encore là au démarrage de l'assistant, le Bluetooth du boîtier est rallumé ([HelperServer.recoverBluetooth]).
     */
    const val BT_RELEASE_FILE = "/data/local/tmp/cockpit_bt_release"

    fun gearName(g: Int?): String = when (g) {
        1 -> "P"; 2 -> "R"; 3 -> "N"; 4 -> "D"; null -> "?"; else -> "–"
    }
    fun sourceName(s: Int?): String = when (s) {
        0 -> "ECU"; 1 -> "SOM"; 2 -> "HDMI"; 3 -> "USB"; 4 -> "AUCUNE"; else -> "?"
    }
}
