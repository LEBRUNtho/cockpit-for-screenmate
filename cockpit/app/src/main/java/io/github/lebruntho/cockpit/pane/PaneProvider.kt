package io.github.lebruntho.cockpit.pane

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.view.Surface
import io.github.lebruntho.cockpit.root.Protocol

/** Surface actuelle de la zone d'applis (null quand elle n'est pas affichée). */
object PaneSurface {
    @Volatile var current: Surface? = null
}

/**
 * Prête la Surface de la zone d'applis à l'assistant root, qui y branche l'écran virtuel.
 * Non exporté ET réservé à l'uid 0 : aucune autre appli ne peut obtenir cette surface.
 */
class PaneProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (Binder.getCallingUid() != 0) throw SecurityException("réservé à l'assistant root de Cockpit")
        if (method != Protocol.PANE_METHOD) return null
        val s = PaneSurface.current?.takeIf { it.isValid } ?: return Bundle()
        return Bundle().apply { putParcelable("surface", s) }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
