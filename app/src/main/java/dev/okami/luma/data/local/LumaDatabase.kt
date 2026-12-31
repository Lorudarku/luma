package dev.okami.luma.data.local

import android.content.Context
import androidx.annotation.StringRes
import androidx.room.Database
import androidx.room.migration.Migration
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.okami.luma.R
import dev.okami.luma.domain.model.normalizeCategoryName

@Database(
    entities = [
        TransactionEntity::class,
        CategoryEntity::class,
        RecurringExpenseEntity::class,
        SavedFilterEntity::class,
        RecurringOccurrenceEntity::class,
        AnsweredSuggestionEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class LumaDatabase : RoomDatabase() {
    /** Acceso a consultas paginadas y preferencias cifradas de la sesión abierta. */
    abstract fun explorerDao(): ExplorerDao
    /**
     * Expone el DAO generado por Room para leer y mutar transacciones.
     *
     * Salida: implementación de [TransactionDao] gestionada por la instancia de la base de datos.
     * Efectos: ninguno hasta que el DAO invoque una operación de lectura o escritura.
     */
    abstract fun transactionDao(): TransactionDao

    /**
     * Expone el DAO de categorías gestionado por Room.
     *
     * Salida: implementación local reactiva para categorías.
     */
    abstract fun categoryDao(): CategoryDao

    /**
     * Expone el DAO de reglas de gasto mensual.
     *
     * Salida: implementación local para observar y generar recurrencias.
     */
    abstract fun recurringExpenseDao(): RecurringExpenseDao

    /** Acceso a los gastos que pueden ser mensuales y a las propuestas ya respondidas. */
    abstract fun monthlySuggestionDao(): MonthlySuggestionDao

    companion object {
        val MIGRATION_5_6 = object : Migration(5, 6) {
            /**
             * Añade límites por categoría y propuestas respondidas.
             * Entrada: esquema v5. Efectos: ninguna categoría empieza con límite; no toca movimientos.
             */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN limitMinor INTEGER")
                db.execSQL("ALTER TABLE categories ADD COLUMN limitCurrency TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS answered_suggestions (patternKey TEXT NOT NULL, PRIMARY KEY(patternKey))")
            }
        }
        val MIGRATION_4_5 = object : Migration(4, 5) {
            /**
             * Permite reglas mensuales de ingreso.
             * Entrada: esquema v4. Efectos: añade el tipo de regla; las existentes siguen siendo gastos.
             */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recurring_expenses ADD COLUMN type TEXT NOT NULL DEFAULT 'EXPENSE'")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            /**
             * Conserva meses ya contabilizados antes de reparar vínculos antiguos incompatibles.
             * Entrada: esquema v3. Efectos: añade el registro mensual y desvincula ingresos sin alterar importes.
             */
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Sembrar el histórico también para cuotas que después se desvincularán.
                db.execSQL("CREATE TABLE IF NOT EXISTS recurring_occurrences (ruleId TEXT NOT NULL, monthEpoch INTEGER NOT NULL, PRIMARY KEY(ruleId, monthEpoch))")
                db.execSQL("""
                    INSERT OR IGNORE INTO recurring_occurrences(ruleId, monthEpoch)
                    SELECT recurringExpenseId,
                        CAST(strftime('%Y', recurrenceDateEpochDay * 86400, 'unixepoch') AS INTEGER) * 12
                        + CAST(strftime('%m', recurrenceDateEpochDay * 86400, 'unixepoch') AS INTEGER) - 1
                    FROM transactions WHERE recurringExpenseId IS NOT NULL AND recurrenceDateEpochDay IS NOT NULL
                """.trimIndent())
                // 2. Un ingreso conserva su valor y deja de representar una cuota de gasto.
                db.execSQL("UPDATE transactions SET recurringExpenseId = NULL, recurrenceDateEpochDay = NULL WHERE type != 'EXPENSE'")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            /** Añade índices de consultas y filtros privados sin modificar movimientos existentes. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS saved_filters (name TEXT NOT NULL PRIMARY KEY, specification TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_currencyCode_occurredAtEpochMillis ON transactions(currencyCode, occurredAtEpochMillis)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_categoryId_occurredAtEpochMillis ON transactions(categoryId, occurredAtEpochMillis)")
            }
        }
        val MIGRATION_1_2 = object : Migration(1, 2) {
            /**
             * Amplía el esquema sin perder las transacciones instaladas con la versión 1.
             *
             * Entrada: conexión SQLite abierta por Room.
             * Efectos: añade columnas, tablas, índices y categorías iniciales.
             */
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Las columnas opcionales conservan todas las filas existentes sin conversión.
                db.execSQL("ALTER TABLE transactions ADD COLUMN categoryId TEXT")
                db.execSQL("ALTER TABLE transactions ADD COLUMN recurringExpenseId TEXT")
                db.execSQL("ALTER TABLE transactions ADD COLUMN recurrenceDateEpochDay INTEGER")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_transactions_categoryId " +
                        "ON transactions(categoryId)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_transactions_recurringExpenseId_recurrenceDateEpochDay " +
                        "ON transactions(recurringExpenseId, recurrenceDateEpochDay)"
                )

                // 2. Crear los catálogos nuevos antes de sembrar datos predeterminados.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS categories (" +
                        "id TEXT NOT NULL, name TEXT NOT NULL, normalizedName TEXT NOT NULL, " +
                        "emoji TEXT NOT NULL, isDefault INTEGER NOT NULL, PRIMARY KEY(id))"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_categories_normalizedName " +
                        "ON categories(normalizedName)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS recurring_expenses (" +
                        "id TEXT NOT NULL, amountMinor INTEGER NOT NULL, currencyCode TEXT NOT NULL, " +
                        "dayOfMonth INTEGER NOT NULL, startDateEpochDay INTEGER NOT NULL, " +
                        "description TEXT, categoryId TEXT, active INTEGER NOT NULL, PRIMARY KEY(id))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_recurring_expenses_categoryId " +
                        "ON recurring_expenses(categoryId)"
                )
                insertDefaultCategories(db) { it.originalName }
            }
        }

        /** Todas las migraciones del esquema, en orden; las usan la apertura y la conversión antigua. */
        val MIGRATIONS: Array<Migration> get() = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)

        /**
         * Siembra las categorías base al crear una base de datos nueva, con sus nombres en el idioma de la app.
         *
         * Entrada: contexto del que se leen los nombres. Salida: callback para el constructor de Room.
         * Después son datos del usuario, que puede renombrarlas: cambiar de idioma no las traduce.
         */
        fun seedCallback(context: Context) = object : Callback() {
            /** Añade los presets con sus identificadores estables a la conexión recién creada. */
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                insertDefaultCategories(db) { context.getString(it.nameRes) }
            }
        }

        /**
         * Inserta el catálogo inicial usando SQL constante y datos ficticios de producto.
         *
         * Entradas: conexión SQLite en creación o migración y nombre que recibe cada categoría.
         * Efectos: crea solo presets ausentes y nunca sobrescribe categorías del usuario.
         */
        private fun insertDefaultCategories(database: SupportSQLiteDatabase, nameOf: (DefaultCategorySeed) -> String) {
            DEFAULT_CATEGORIES.forEach { category ->
                val name = nameOf(category)
                database.execSQL(
                    "INSERT OR IGNORE INTO categories " +
                        "(id, name, normalizedName, emoji, isDefault) VALUES (?, ?, ?, ?, 1)",
                    arrayOf(category.id, name, normalizeCategoryName(name), category.emoji),
                )
            }
        }
    }
}

/** Categoría de serie: [originalName] es el nombre fijo que usa la migración 1→2 y [nameRes], el traducido. */
private data class DefaultCategorySeed(
    val id: String,
    val originalName: String,
    @param:StringRes val nameRes: Int,
    val emoji: String,
)

private val DEFAULT_CATEGORIES = listOf(
    DefaultCategorySeed("default-food", "Alimentación", R.string.category_default_food, "🍎"),
    DefaultCategorySeed("default-tech", "Tecnología", R.string.category_default_tech, "💻"),
    DefaultCategorySeed("default-eating-out", "Comer fuera", R.string.category_default_eating_out, "🍽️"),
    DefaultCategorySeed("default-fuel", "Combustible", R.string.category_default_fuel, "⛽"),
    DefaultCategorySeed("default-home", "Vivienda", R.string.category_default_home, "🏠"),
    DefaultCategorySeed("default-transport", "Transporte", R.string.category_default_transport, "🚗"),
    DefaultCategorySeed("default-health", "Salud", R.string.category_default_health, "💊"),
    DefaultCategorySeed("default-leisure", "Ocio", R.string.category_default_leisure, "🎮"),
    DefaultCategorySeed("default-other", "Otros", R.string.category_default_other, "📦"),
)
