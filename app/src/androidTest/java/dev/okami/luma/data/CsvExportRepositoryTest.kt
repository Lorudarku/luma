package dev.okami.luma.data

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.okami.luma.data.local.CategoryEntity
import dev.okami.luma.data.local.LumaDatabase
import dev.okami.luma.data.local.TransactionEntity
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** La exportación escribe todo el histórico ficticio, en orden y con los nombres de categoría. */
class CsvExportRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, LumaDatabase::class.java).build()
    private val file = File.createTempFile("export-test", ".csv", context.cacheDir)

    /** Cierra la base en memoria y borra el archivo de la prueba. */
    @After fun cleanUp() {
        database.close()
        file.delete()
    }

    /** Orden cronológico, fecha local de la zona, acentos y recuento. */
    @Test fun exportsEveryMovementInOrder() = runBlocking {
        database.categoryDao().insert(CategoryEntity("test-cat", "Alimentación test", "alimentacion test", "🍎", false))
        val lateEvening = Instant.parse("2026-12-05T23:30:00Z").toEpochMilli()
        database.transactionDao().insert(TransactionEntity("b", "INCOME", 100000, "EUR", lateEvening + 1, null))
        database.transactionDao().insert(TransactionEntity("a", "EXPENSE", 1250, "EUR", lateEvening, "Café; pan", "test-cat"))

        val count = CsvExportRepository(inLanguage("es-ES"), database, ZoneId.of("Europe/Madrid")).export(Uri.fromFile(file))

        assertEquals(2, count)
        assertEquals(
            "\uFEFFFecha;Tipo;Importe;Moneda;Categoría;Nota;Mensual\r\n" +
                "2026-12-06;Gasto;-12,50;EUR;Alimentación test;\"Café; pan\";No\r\n" +
                "2026-12-06;Ingreso;1000,00;EUR;;;No\r\n",
            file.readText(),
        )
    }

    /** En inglés cambian las palabras y los separadores, no los datos. */
    @Test fun exportsInTheLanguageOfTheApp() = runBlocking {
        val noon = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
        database.transactionDao().insert(TransactionEntity("a", "EXPENSE", 1250, "EUR", noon, "Café; pan"))

        CsvExportRepository(inLanguage("en-GB"), database, ZoneId.of("UTC")).export(Uri.fromFile(file))

        assertEquals(
            "\uFEFFDate,Type,Amount,Currency,Category,Note,Monthly\r\n2026-12-05,Expense,-12.50,EUR,,Café; pan,No\r\n",
            file.readText(),
        )
    }

    /** Contexto con los textos de un idioma, sea cual sea el del móvil. */
    private fun inLanguage(tag: String): Context =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
}
