package dev.okami.luma.demo

import dev.okami.luma.AppContainer
import dev.okami.luma.BuildConfig
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Datos ficticios para la variante de demostración (`-Pluma.demo=true`, solo debug).
 *
 * Sirven para revisar la interfaz y hacer capturas sin datos reales. En release
 * [BuildConfig.DEMO_VAULT] es `false` y nada de esto se ejecuta.
 */
object DemoData {
    private const val CURRENCY = "EUR"

    /** Descripción en el idioma del teléfono, para que las capturas de la tienda salgan enteras en uno. */
    private fun text(spanish: String, english: String): String = if (Locale.getDefault().language == "es") spanish else english

    /** Movimiento ficticio: días antes de hoy, tipo, céntimos, descripción y categoría por defecto. */
    private class Sample(val daysAgo: Long, val type: TransactionType, val minor: Long, val text: String, val category: String?)

    private val samples get() = listOf(
        Sample(1, TransactionType.EXPENSE, 4_235, text("Supermercado", "Supermarket"), "default-food"),
        Sample(2, TransactionType.EXPENSE, 1_850, text("Cena con amigos", "Dinner with friends"), "default-eating-out"),
        Sample(3, TransactionType.EXPENSE, 6_000, text("Gasolina", "Petrol"), "default-fuel"),
        Sample(5, TransactionType.EXPENSE, 2_499, text("Entradas de cine", "Cinema tickets"), "default-leisure"),
        Sample(6, TransactionType.EXPENSE, 3_120, text("Mercado", "Market"), "default-food"),
        Sample(9, TransactionType.EXPENSE, 1_500, text("Bono de transporte", "Travel pass"), "default-transport"),
        Sample(12, TransactionType.INCOME, 18_000, text("Venta de segunda mano", "Second-hand sale"), null),
        Sample(14, TransactionType.EXPENSE, 8_990, text("Auriculares", "Headphones"), "default-tech"),
        Sample(17, TransactionType.EXPENSE, 2_760, text("Farmacia", "Pharmacy"), "default-health"),
        Sample(20, TransactionType.EXPENSE, 5_410, text("Compra semanal", "Weekly shop"), "default-food"),
        Sample(24, TransactionType.EXPENSE, 3_300, text("Restaurante", "Restaurant"), "default-eating-out"),
        Sample(28, TransactionType.EXPENSE, 5_800, text("Gasolina", "Petrol"), "default-fuel"),
        Sample(33, TransactionType.EXPENSE, 4_870, text("Supermercado", "Supermarket"), "default-food"),
        Sample(38, TransactionType.EXPENSE, 1_299, text("Libro", "Book"), "default-leisure"),
        Sample(45, TransactionType.EXPENSE, 6_150, text("Compra semanal", "Weekly shop"), "default-food"),
        Sample(52, TransactionType.EXPENSE, 4_000, text("Revisión del coche", "Car service"), "default-transport"),
        Sample(60, TransactionType.EXPENSE, 2_150, text("Cena con amigos", "Dinner with friends"), "default-eating-out"),
        Sample(67, TransactionType.INCOME, 9_500, text("Reembolso", "Refund"), null),
        Sample(75, TransactionType.EXPENSE, 3_990, text("Mercado", "Market"), "default-food"),
    )

    /** Regla mensual ficticia: identificador, día, céntimos, descripción y categoría. */
    private class Rule(val id: String, val day: Int, val minor: Long, val text: String, val category: String?)

    private val rules get() = listOf(
        Rule("demo-rent", 1, 65_000, text("Alquiler", "Rent"), "default-home"),
        Rule("demo-music", 10, 1_099, text("Suscripción de música", "Music subscription"), "default-leisure"),
        Rule("demo-gym", 5, 3_500, text("Gimnasio", "Gym"), "default-health"),
        Rule("demo-phone", 20, 1_500, text("Tarifa del móvil", "Phone plan"), "default-tech"),
    )

    /**
     * Siembra la bóveda de demostración si está vacía.
     *
     * Entradas: contenedor de la sesión abierta, hoy y zona horaria.
     * Efectos: solo con [BuildConfig.DEMO_VAULT]; inserta tres nóminas, movimientos variados y reglas
     * mensuales con sus cargos vencidos y dos límites. Pasos: 1) sale si no es demo o ya hay datos;
     * 2) movimientos; 3) reglas y generación de lo vencido; 4) un límite holgado y otro ajustado.
     */
    suspend fun seedIfEmpty(container: AppContainer, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()) {
        // 1. Nunca toca una base con datos ni se ejecuta fuera de la demo.
        if (!BuildConfig.DEMO_VAULT) return
        // Sin movimientos no hay monedas: la consulta usa un índice y no lee el histórico.
        if (container.explorerRepository.currencies().first().isNotEmpty()) return
        // 2. Nómina el día 28 de los tres últimos meses y los movimientos sueltos.
        val salaries = (0L..2L).map { monthsAgo ->
            val month = today.minusMonths(monthsAgo).withDayOfMonth(1)
            val day = month.withDayOfMonth(28)
            Sample(0, TransactionType.INCOME, 185_000, text("Nómina", "Salary"), null) to (if (day.isAfter(today)) day.minusMonths(1) else day)
        }.distinctBy { it.second }
        // Un pago que se repite sin regla, para que Luma lo proponga como mensual.
        val insurance = (0L..2L).map { Sample(0, TransactionType.EXPENSE, 2_350, text("Seguro del hogar", "Home insurance"), "default-home") to today.minusDays(4).minusMonths(it) }
        (samples.map { it to today.minusDays(it.daysAgo) } + salaries + insurance).forEachIndexed { index, (sample, date) ->
            container.transactionRepository.add(
                Transaction(
                    id = "demo-$index", type = sample.type, money = Money(sample.minor, CURRENCY),
                    occurredAt = date.atTime(12, 0).atZone(zone).toInstant(), description = sample.text,
                    categoryId = sample.category,
                ),
            )
        }
        // 3. Reglas desde hace tres meses; el repositorio crea sus cargos hasta hoy.
        rules.forEach { rule ->
            container.recurringExpenseRepository.add(
                RecurringExpense(rule.id, Money(rule.minor, CURRENCY), rule.day, today.minusMonths(3).withDayOfMonth(1),
                    rule.text, rule.category, active = true),
            )
        }
        container.recurringExpenseRepository.generateDue(today, zone)
        // 4. Solo sobre categorías que sigan existiendo.
        val limits = mapOf("default-food" to 25_000L, "default-leisure" to 3_000L)
        container.categoryRepository.observeCategories().first().forEach { category ->
            limits[category.id]?.let { container.categoryRepository.update(category.copy(monthlyLimit = Money(it, CURRENCY))) }
        }
    }
}
