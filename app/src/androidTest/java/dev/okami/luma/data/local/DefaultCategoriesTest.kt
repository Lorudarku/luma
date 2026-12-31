package dev.okami.luma.data.local

import android.content.Context
import android.content.res.Configuration
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Las categorías de serie se crean una vez, con el nombre del idioma que tiene Luma en ese momento. */
class DefaultCategoriesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Mismos identificadores y todas presentes en cada idioma: un nombre repetido se perdería al sembrar. */
    @Test fun everyLanguageSeedsTheSameCategories() {
        val spanish = seededIn("es")
        val english = seededIn("en")
        assertEquals(9, spanish.size)
        assertEquals(spanish.keys, english.keys)
        assertEquals("Alimentación" to "alimentación", spanish["default-food"])
        assertEquals("Food" to "food", english["default-food"])
    }

    /** Crea una base en memoria con los textos de un idioma. Salida: nombre visible y normalizado por identificador. */
    private fun seededIn(language: String): Map<String, Pair<String, String>> {
        val localized = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
        val database = Room.inMemoryDatabaseBuilder(context, LumaDatabase::class.java)
            .addCallback(LumaDatabase.seedCallback(localized)).build()
        try {
            return database.openHelper.writableDatabase.query("SELECT id, name, normalizedName FROM categories").use { rows ->
                buildMap { while (rows.moveToNext()) put(rows.getString(0), rows.getString(1) to rows.getString(2)) }
            }
        } finally {
            database.close()
        }
    }
}
