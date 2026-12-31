package dev.okami.luma.ui

import androidx.annotation.StringRes
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Texto de Luma en el idioma del dispositivo, para buscar en pantalla lo que ve el usuario.
 *
 * Entrada: nombre del texto y los valores de sus huecos. Con el nombre en vez de la frase, los tests
 * pasan en cualquier idioma y no se rompen al cambiar un texto.
 */
internal fun string(@StringRes id: Int, vararg values: Any): String =
    InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *values)
