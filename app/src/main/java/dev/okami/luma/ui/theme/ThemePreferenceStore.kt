package dev.okami.luma.ui.theme

import android.content.Context
import androidx.core.content.edit

/**
 * Guarda en el dispositivo si el usuario eligió tema claro u oscuro.
 *
 * Solo persiste un booleano de apariencia: ningún dato financiero ni personal. Vive fuera de la
 * base cifrada para que la pantalla de bloqueo respete el tema antes de desbloquear. Los backups
 * automáticos ya están desactivados para toda la app.
 */
class ThemePreferenceStore(context: Context) {
    private val preferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /**
     * Lee la elección guardada.
     *
     * Salida: `true` (oscuro), `false` (claro) o `null` si aún se sigue al sistema.
     */
    fun readDarkTheme(): Boolean? =
        if (preferences.contains(KEY_DARK_THEME)) preferences.getBoolean(KEY_DARK_THEME, false) else null

    /**
     * Recuerda la elección explícita del usuario.
     *
     * Entrada: `true` para tema oscuro y `false` para claro.
     * Efectos: escritura asíncrona en las preferencias privadas de la app.
     */
    fun writeDarkTheme(dark: Boolean) {
        preferences.edit { putBoolean(KEY_DARK_THEME, dark) }
    }

    private companion object {
        const val FILE_NAME = "luma_appearance"
        const val KEY_DARK_THEME = "dark_theme"
    }
}
