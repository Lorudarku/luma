package dev.okami.luma.domain.model

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/** Meses seguidos con el mismo cargo que hacen falta para proponerlo. */
private const val REQUIRED_CHARGES = 3

/** Días que un cargo puede adelantarse o retrasarse: fines de semana, festivos y cambios de mes. */
private const val DAY_TOLERANCE = 3L

/** Un cargo es «muy parecido» si difiere del último en, como mucho, una décima parte de este. */
private const val AMOUNT_TOLERANCE_DIVISOR = 10L

private val DIACRITICS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

/**
 * Gasto que parece repetirse cada mes y todavía no tiene regla.
 *
 * [patternKey] lo identifica para no volver a proponerlo una vez respondido. [money], [description]
 * y [categoryId] son los del último cargo. [lastDate] es el día que le tocaba a ese último cargo
 * (nunca futuro) y [charges] las fechas reales de los que se han reconocido, en orden.
 */
data class MonthlySuggestion(
    val patternKey: String,
    val money: Money,
    val dayOfMonth: Int,
    val lastDate: LocalDate,
    val charges: List<LocalDate>,
    val description: String?,
    val categoryId: String?,
) {
    /** Meses que ya tienen su cargo apuntado: la regla no debe volver a crearlos. */
    val coveredMonths: List<YearMonth>
        get() = charges.indices.map { YearMonth.from(lastDate).minusMonths((charges.lastIndex - it).toLong()) }

    /** Primer cargo que crearía la regla. */
    val nextDate: LocalDate get() = YearMonth.from(lastDate).plusMonths(1).atDayOrLast(dayOfMonth)

    /** Convierte la propuesta, tal cual, en una regla activa con el identificador indicado. */
    fun toRule(id: String): RecurringExpense =
        RecurringExpense(id, money, dayOfMonth, lastDate, description, categoryId, active = true)
}

/** Primer día cuyos movimientos pueden formar parte de una propuesta hecha [today]. */
fun suggestionWindowStart(today: LocalDate): LocalDate = today.minusMonths(REQUIRED_CHARGES + 1L)

/**
 * Identifica un gasto repetido por su nota, sin distinguir mayúsculas, tildes ni espacios.
 *
 * Entradas: moneda y nota del gasto. Salida: clave estable, o `null` sin nota: nada distinguiría ese
 * gasto de otro de la misma categoría.
 */
fun monthlyPatternKey(currencyCode: String, description: String?): String? =
    description?.let(::normalizeDescription)?.takeIf { it.isNotEmpty() }?.let { "$currencyCode|$it" }

/**
 * Busca gastos que se repiten cada mes con reglas fijas, sin IA.
 *
 * Entradas: movimientos desde [suggestionWindowStart], reglas existentes (activas o no), claves ya
 * respondidas, hoy y zona de las fechas.
 * Salida: propuestas ordenadas por su próximo cargo; vacía si no hay ninguna clara.
 * Pasos: 1) descarta ingresos, movimientos de una regla y gastos que ya tienen regla o respuesta;
 * 2) agrupa por nota y categoría; 3) comprueba en cada grupo sus tres últimos cargos.
 */
fun detectMonthlySuggestions(movements: List<Transaction>, rules: List<RecurringExpense>, answered: Set<String>,
    today: LocalDate, zone: ZoneId): List<MonthlySuggestion> {
    // 1. Una regla desactivada también cuenta: el usuario ya decidió sobre ese gasto.
    val known = answered + rules.mapNotNull { monthlyPatternKey(it.money.currencyCode, it.description) }
    val candidates = movements.filter { it.type == TransactionType.EXPENSE && it.recurringExpenseId == null }
    // 2. La misma nota en dos categorías son dos gastos distintos.
    return candidates.groupBy { monthlyPatternKey(it.money.currencyCode, it.description) to it.categoryId }
        .mapNotNull { (group, items) ->
            val key = group.first?.takeIf { it !in known } ?: return@mapNotNull null
            // 3. Los tres últimos son consecutivos dentro del grupo: uno intermedio rompería el ritmo.
            suggestionFrom(key, items.sortedBy { it.occurredAt }.takeLast(REQUIRED_CHARGES), today, zone)
        }
        // La misma nota en dos categorías comparte clave: se propone solo una vez.
        .distinctBy { it.patternKey }
        .sortedBy { it.nextDate }
}

/**
 * Comprueba si unos cargos forman un gasto mensual vigente.
 *
 * Entradas: clave, últimos cargos del grupo en orden, hoy y zona.
 * Salida: propuesta con los datos del último cargo o `null`.
 * Pasos: 1) exige tres importes muy parecidos; 2) busca el día del mes que mejor encaja; 3) exige
 * que el próximo cargo esté por venir, de modo que un gasto que ya no se paga no se propone y crear
 * la regla nunca añade un movimiento en el acto.
 */
private fun suggestionFrom(key: String, charges: List<Transaction>, today: LocalDate, zone: ZoneId): MonthlySuggestion? {
    // 1. Ambos importes son positivos: la resta no puede desbordar.
    val last = charges.last()
    if (charges.size < REQUIRED_CHARGES) return null
    if (charges.any { abs(it.money.amountMinor - last.money.amountMinor) > last.money.amountMinor / AMOUNT_TOLERANCE_DIVISOR }) return null
    // 2. El día puede no ser el de ningún cargo si unos se adelantan y otros se retrasan.
    val dates = charges.map { it.occurredAt.toLocalDate(zone) }
    val (day, lastMonth) = bestMonthlyDay(dates, today) ?: return null
    // 3. Sigue vivo si todavía no ha pasado la fecha del siguiente.
    return MonthlySuggestion(key, last.money, day, lastMonth.atDayOrLast(day), dates, last.description, last.categoryId)
        .takeIf { it.nextDate > today }
}

/**
 * Encuentra el día del mes que mejor explica unas fechas, una por mes en meses seguidos.
 *
 * Entradas: fechas en orden y hoy.
 * Salida: día (1–31) y mes que le corresponde a la última fecha, o `null` si alguna se aleja más de
 * [DAY_TOLERANCE] días. Ese mes puede no ser el de la fecha: un cargo del día 31 cobrado el 1 sigue
 * siendo del mes anterior.
 * Pasos: 1) prueba cada día del mes con el mes de la última fecha y sus vecinos, sin pasar de hoy;
 * 2) elige la menor desviación máxima, después la menor suma y por último el día del último cargo.
 */
private fun bestMonthlyDay(dates: List<LocalDate>, today: LocalDate): Pair<Int, YearMonth>? {
    // 1. Como mucho 93 combinaciones; los días 29–31 se ajustan al final de cada mes.
    val options = (-1L..1L).flatMap { shift ->
        val month = YearMonth.from(dates.last()).plusMonths(shift)
        (1..31).filter { month.atDayOrLast(it) <= today }.map { day ->
            val deviations = dates.mapIndexed { index, date ->
                val expected = month.minusMonths((dates.lastIndex - index).toLong()).atDayOrLast(day)
                abs(ChronoUnit.DAYS.between(expected, date))
            }
            Triple(day, month, deviations)
        }
    }
    // 2. La desviación máxima manda: un único cargo descolocado ya descarta el patrón.
    return options.filter { (_, _, deviations) -> deviations.max() <= DAY_TOLERANCE }
        .minWithOrNull(compareBy({ it.third.max() }, { it.third.sum() }, { abs(it.first - dates.last().dayOfMonth) }))
        ?.let { (day, month, _) -> day to month }
}

/**
 * Quita tildes, mayúsculas y espacios repetidos para comparar notas escritas a mano.
 *
 * Entrada: nota. Salida: texto recompuesto y no más largo que una nota: descomponer alarga algunas
 * escrituras (el coreano, el triple) y las copias de seguridad rechazan textos demasiado largos.
 */
private fun normalizeDescription(text: String): String =
    Normalizer.normalize(
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(DIACRITICS, ""), Normalizer.Form.NFC,
    ).replace(SPACES, " ").trim().take(MAX_TRANSACTION_DESCRIPTION_LENGTH)

/** Día del mes, ajustado al último cuando no existe. */
private fun YearMonth.atDayOrLast(day: Int): LocalDate = atDay(day.coerceAtMost(lengthOfMonth()))

/** Fecha civil de un instante en la zona indicada. */
private fun Instant.toLocalDate(zone: ZoneId): LocalDate = atZone(zone).toLocalDate()
