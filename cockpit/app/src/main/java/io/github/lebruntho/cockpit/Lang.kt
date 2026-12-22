package io.github.lebruntho.cockpit

import java.util.Locale

/** Texte affiché : français si l'appareil est en français, anglais sinon. Journaux et infos de contrôle restent en français. */
fun tr(en: String, fr: String): String = if (Locale.getDefault().language == "fr") fr else en
