package dev.okami.luma.ui.welcome

import android.content.Context
import androidx.core.content.edit

/**
 * Recuerda en el dispositivo si ya se vio la guía de inicio.
 *
 * Solo guarda ese booleano, sin datos del usuario. Vive fuera de la base cifrada porque la guía se
 * muestra antes de crearla y de pedir la huella.
 */
class WelcomeStore(context: Context) {
    private val preferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** Indica si el usuario ya llegó al final de la guía. */
    val seen: Boolean get() = preferences.getBoolean(KEY_SEEN, false)

    /** Recuerda que la guía ya se vio, para no volver a abrirla sola. */
    fun markSeen() = preferences.edit { putBoolean(KEY_SEEN, true) }

    private companion object {
        const val FILE_NAME = "luma_welcome"
        const val KEY_SEEN = "seen"
    }
}
