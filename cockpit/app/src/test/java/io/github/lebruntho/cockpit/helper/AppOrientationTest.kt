package io.github.lebruntho.cockpit.helper

import org.junit.Assert.assertEquals
import org.junit.Test

class AppOrientationTest {
    // Extrait réel du boîtier (06/12/2026), réduit aux lignes utiles.
    private fun dump(yt: String) = """
Display #4 (activities from top to bottom):
  * Task{b1d72c0 #1003186 type=standard A=1010020:app.revanced.android.youtube U=10 visible=true}
    topResumedActivity=ActivityRecord{baa1cfd u10 app.revanced.android.youtube/.revanced_rounded_2 t1003186}
    * Hist  #0: ActivityRecord{baa1cfd u10 app.revanced.android.youtube/.revanced_rounded_2 t1003186}
      packageName=app.revanced.android.youtube processName=app.revanced.android.youtube
      requestedOrientation=SCREEN_ORIENTATION_$yt
  * Task{2039a2d #1003185 type=standard A=1010226:co.screenmate.carplay U=10 visible=false}
    * Hist  #0: ActivityRecord{ca18b98 u10 co.screenmate.carplay/.ui.MainActivity t1003185}
      requestedOrientation=SCREEN_ORIENTATION_UNSPECIFIED
Display #0 (activities from top to bottom):
      * Hist  #0: ActivityRecord{f2e859d u10 io.github.lebruntho.cockpit/.Accueil t1003184}
        requestedOrientation=SCREEN_ORIENTATION_LANDSCAPE
""".lineSequence()

    @Test fun lit_la_demande_de_l_appli_voulue() {
        assertEquals(AppOrientation.LANDSCAPE, AppOrientation.requested(dump("SENSOR_LANDSCAPE"), "app.revanced.android.youtube"))
        assertEquals(AppOrientation.PORTRAIT, AppOrientation.requested(dump("SENSOR_PORTRAIT"), "app.revanced.android.youtube"))
        assertEquals(AppOrientation.PORTRAIT, AppOrientation.requested(dump("USER_PORTRAIT"), "app.revanced.android.youtube"))
        assertEquals(AppOrientation.OTHER, AppOrientation.requested(dump("UNSPECIFIED"), "app.revanced.android.youtube"))
        assertEquals(AppOrientation.OTHER, AppOrientation.requested(dump("SENSOR_LANDSCAPE"), "co.screenmate.carplay"))
        assertEquals(AppOrientation.LANDSCAPE, AppOrientation.requested(dump("UNSPECIFIED"), "io.github.lebruntho.cockpit"))
    }

    @Test fun appli_absente_ou_nom_voisin() {
        assertEquals(AppOrientation.NONE, AppOrientation.requested(dump("SENSOR_LANDSCAPE"), "com.apple.android.music"))
        assertEquals(AppOrientation.NONE, AppOrientation.requested(dump("SENSOR_LANDSCAPE"), "app.revanced.android"))
        assertEquals(AppOrientation.NONE, AppOrientation.requested(emptySequence(), "app.revanced.android.youtube"))
    }
}
