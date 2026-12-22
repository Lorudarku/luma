package dev.okami.luma.data

import androidx.room.withTransaction
import dev.okami.luma.data.local.AnsweredSuggestionEntity
import dev.okami.luma.data.local.LumaDatabase
import dev.okami.luma.data.local.RecurringExpenseDao
import dev.okami.luma.data.local.RecurringExpenseEntity
import dev.okami.luma.data.local.TransactionDao
import dev.okami.luma.data.local.TransactionEntity
import dev.okami.luma.data.local.RecurringOccurrenceEntity
import dev.okami.luma.data.local.recurrenceMonth
import dev.okami.luma.data.mapper.toDomain
import dev.okami.luma.data.mapper.toEntity
import dev.okami.luma.domain.model.MonthlySuggestion
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.model.calculateDueOccurrenceDates
import dev.okami.luma.domain.model.detectMonthlySuggestions
import dev.okami.luma.domain.model.monthlyPatternKey
import dev.okami.luma.domain.model.suggestionWindowStart
import dev.okami.luma.domain.repository.MonthlySuggestionRepository
import dev.okami.luma.domain.repository.RecurringExpenseRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class RecurringExpenseRepositoryImpl(
    private val database: LumaDatabase,
    private val recurringExpenseDao: RecurringExpenseDao,
    private val transactionDao: TransactionDao,
) : RecurringExpenseRepository, MonthlySuggestionRepository {
    private val suggestionDao = database.monthlySuggestionDao()

    /** Combina gastos recientes, reglas y respuestas; el cálculo no ocupa el hilo principal. */
    override fun observeSuggestions(today: LocalDate, zoneId: ZoneId): Flow<List<MonthlySuggestion>> = combine(
        suggestionDao.observeCandidates(suggestionWindowStart(today).atStartOfDay(zoneId).toInstant().toEpochMilli()),
        recurringExpenseDao.observeAll(),
        suggestionDao.observeAnswered(),
    ) { movements, rules, answered ->
        detectMonthlySuggestions(movements.map { it.toDomain() }, rules.map { it.toDomain() }, answered.toSet(), today, zoneId)
    }.flowOn(Dispatchers.Default)

    /**
     * Crea la regla aceptada sin duplicar los cargos que ya apuntó el usuario.
     *
     * Pasos: 1) inserta la regla; 2) marca como tratados los meses reconocidos, sin vincular ni tocar
     * sus movimientos; 3) guarda la respuesta; 4) genera lo vencido, que solo existe si el usuario
     * adelantó la fecha al editar.
     */
    override suspend fun accept(suggestion: MonthlySuggestion, rule: RecurringExpense, throughDate: LocalDate, zoneId: ZoneId) {
        database.withTransaction {
            recurringExpenseDao.insert(storable(rule))
            suggestion.coveredMonths.forEach {
                transactionDao.insertOccurrence(RecurringOccurrenceEntity(rule.id, recurrenceMonth(it.atDay(1))))
            }
            suggestionDao.answer(AnsweredSuggestionEntity(suggestion.patternKey))
            generateDueInsideTransaction(throughDate, zoneId)
        }
    }

    /** Guarda la clave del gasto descartado. */
    override suspend fun dismiss(suggestion: MonthlySuggestion) =
        suggestionDao.answer(AnsweredSuggestionEntity(suggestion.patternKey))

    /** Guarda configuración y cuotas atómicamente; entradas: regla, fecha límite y zona; no reescribe histórico. */
    override suspend fun saveAndGenerate(rule: RecurringExpense, throughDate: LocalDate, zoneId: ZoneId) {
        database.withTransaction {
            // 1. El ID del borrador se conserva también en los reintentos.
            if (recurringExpenseDao.findById(rule.id) == null) recurringExpenseDao.insert(storable(rule))
            else check(recurringExpenseDao.update(storable(rule)) == 1)
            // 2. Un fallo en cualquier cuota revierte también el guardado de la regla.
            generateDueInsideTransaction(throughDate, zoneId)
        }
    }

    /** Prepara una regla para guardarla; sin categoría si se borró con el formulario o la tarjeta abiertos. */
    private suspend fun storable(rule: RecurringExpense): RecurringExpenseEntity =
        rule.toEntity().copy(categoryId = rule.categoryId?.takeIf { transactionDao.categoryExists(it) })

    /**
     * Convierte las reglas observadas a modelos de dominio.
     *
     * Salida: flujo local ordenado de reglas recurrentes.
     */
    override fun observeRules(): Flow<List<RecurringExpense>> =
        recurringExpenseDao.observeAll().map { rules -> rules.map { it.toDomain() } }

    /**
     * Persiste una regla recurrente validada.
     *
     * Entrada: regla nueva.
     * Efectos: inserta su configuración sin crear todavía ocurrencias.
     */
    override suspend fun add(rule: RecurringExpense) {
        recurringExpenseDao.insert(rule.toEntity())
    }

    /**
     * Desactiva una regla conservando sus movimientos generados.
     *
     * Entrada: identificador de regla.
     * Efectos: impide generaciones posteriores.
     */
    override suspend fun deactivate(id: String) {
        check(recurringExpenseDao.deactivate(id) == 1) {
            "Recurring expense '$id' does not exist."
        }
    }

    /**
     * Borra la regla, sus meses tratados y, si se pide, sus movimientos.
     *
     * Pasos: 1) movimientos fuera o desvinculados; 2) registro de meses; 3) la regla; 4) sus cargos
     * conservados no deben volver como propuesta. Si la regla ya no existe se revierte todo.
     */
    override suspend fun delete(id: String, deleteMovements: Boolean) {
        database.withTransaction {
            val rule = recurringExpenseDao.findById(id)?.toDomain()
            // 1. Sin regla, sus movimientos no pueden seguir apuntando a ella.
            if (deleteMovements) transactionDao.deleteByRule(id) else transactionDao.unlinkRule(id)
            // 2-3. Sin registro de meses: si se vuelve a crear, empieza de cero.
            recurringExpenseDao.forgetOccurrences(id)
            check(recurringExpenseDao.delete(id) == 1) { "Recurring rule '$id' does not exist." }
            // 4. Quien borra una mensualidad ya ha dicho que no la quiere.
            if (rule?.type == TransactionType.EXPENSE) monthlyPatternKey(rule.money.currencyCode, rule.description)
                ?.let { suggestionDao.answer(AnsweredSuggestionEntity(it)) }
        }
    }

    /** Cuenta los movimientos vinculados a la regla. */
    override suspend fun countMovements(id: String): Int = transactionDao.countByRule(id)

    /**
     * Inserta todas las ocurrencias vencidas de forma atómica e idempotente.
     *
     * Entradas: fecha límite y zona horaria de persistencia.
     * Efectos: añade únicamente cuotas ausentes, del tipo de su regla; nunca modifica el histórico existente.
     */
    override suspend fun generateDue(throughDate: LocalDate, zoneId: ZoneId) {
        database.withTransaction {
            // 1. El helper comparte la misma transacción con altas y reactivaciones.
            generateDueInsideTransaction(throughDate, zoneId)
        }
    }

    /**
     * Cambia la periodicidad de un gasto o ingreso preservando su fila original y su histórico.
     *
     * Entradas: transacción seleccionada, estado deseado, hoy y zona local.
     * Efectos: crea/asocia/reactiva o desactiva la regla y materializa vencimientos atómicamente.
     */
    override suspend fun setMonthlyRecurrence(
        transaction: Transaction,
        enabled: Boolean,
        throughDate: LocalDate,
        zoneId: ZoneId,
    ) {
        database.withTransaction {
            // 1. El ID ya asociado prevalece; para una fila manual se reutiliza su ID estable.
            val occurrenceDate = transaction.recurrenceDate
                ?: transaction.occurredAt.atZone(zoneId).toLocalDate()
            val ruleId = transaction.recurringExpenseId ?: freeRuleId(transaction)
            val storedRule = recurringExpenseDao.findById(ruleId)

            if (!enabled) {
                // 2. Desactivar nunca elimina reglas ni ocurrencias históricas.
                check(storedRule != null && recurringExpenseDao.deactivate(ruleId) == 1) {
                    "Recurring expense '$ruleId' does not exist."
                }
                return@withTransaction
            }

            // 3. Una regla ausente adopta los datos de la fila; una inactiva conserva su edición.
            if (storedRule == null) {
                recurringExpenseDao.insert(storable(
                    RecurringExpense(
                        id = ruleId,
                        money = transaction.money,
                        dayOfMonth = occurrenceDate.dayOfMonth,
                        startDate = occurrenceDate,
                        description = transaction.description,
                        categoryId = transaction.categoryId,
                        active = true,
                        type = transaction.type,
                    )
                ))
                // Si esta fila ya tuvo una regla borrada, los cargos que se conservaron cuentan como hechos.
                val prefix = recurringTransactionPrefix(ruleId)
                transactionDao.idsStartingWith(prefix).mapNotNull { it.removePrefix(prefix).toLongOrNull() }.forEach { day ->
                    transactionDao.insertOccurrence(RecurringOccurrenceEntity(ruleId, recurrenceMonth(LocalDate.ofEpochDay(day))))
                }
            } else if (!storedRule.active) {
                check(recurringExpenseDao.update(storedRule.copy(active = true)) == 1)
            }

            // 4. La fila original ocupa la clave regla-fecha e impide duplicar la primera cuota.
            val linkedEntity = transactionDao.withExistingReferences(transaction.toEntity().copy(
                recurringExpenseId = ruleId,
                recurrenceDateEpochDay = occurrenceDate.toEpochDay(),
            ))
            val existing = transactionDao.findById(transaction.id)
            if (existing == null) {
                transactionDao.insert(linkedEntity)
            } else {
                check(transactionDao.updatePreservingOccurrence(linkedEntity) == 1)
            }
            transactionDao.rememberOccurrence(linkedEntity)

            // 5. Reactivar rellena también los meses vencidos durante la pausa, nunca el futuro.
            generateDueInsideTransaction(throughDate, zoneId)
        }
    }

    /**
     * Identificador de la regla de una fila que todavía no tiene ninguna.
     *
     * Entrada: movimiento sin vincular. Salida: su propio ID o, si ya lo usa una regla del tipo contrario (un
     * gasto mensual convertido después en ingreso), uno derivado: una cuota tiene siempre el tipo de su regla.
     */
    private suspend fun freeRuleId(transaction: Transaction): String {
        val usedBy = transactionDao.ruleType(transaction.id)
        return if (usedBy == null || usedBy == transaction.type.name) transaction.id else "${transaction.id}:${transaction.type.name}"
    }

    /**
     * Materializa las fechas vencidas suponiendo que el llamador ya abrió una transacción Room.
     *
     * Entradas: fecha máxima inclusiva y zona usada para construir instantes.
     * Efectos: registra cada mes como máximo una vez; una omisión y el histórico sobreviven a ediciones.
     */
    private suspend fun generateDueInsideTransaction(throughDate: LocalDate, zoneId: ZoneId) {
        recurringExpenseDao.getActive().map { it.toDomain() }.forEach { rule ->
            calculateDueOccurrenceDates(rule, throughDate).forEach occurrence@ { occurrenceDate ->
                val claimed = transactionDao.insertOccurrence(
                    RecurringOccurrenceEntity(rule.id, recurrenceMonth(occurrenceDate))
                )
                if (claimed == -1L) return@occurrence
                // La inserción aborta ante conflictos inesperados: no perder una cuota silenciosamente.
                transactionDao.insert(
                    TransactionEntity(
                        id = recurringTransactionId(rule.id, occurrenceDate),
                        type = rule.type.name,
                        amountMinor = rule.money.amountMinor,
                        currencyCode = rule.money.currencyCode,
                        occurredAtEpochMillis = occurrenceDate.atStartOfDay(zoneId)
                            .toInstant()
                            .toEpochMilli(),
                        description = rule.description,
                        categoryId = rule.categoryId,
                        recurringExpenseId = rule.id,
                        recurrenceDateEpochDay = occurrenceDate.toEpochDay(),
                    )
                )
            }
        }
    }
}

/**
 * Construye el ID estable de una ocurrencia mensual.
 *
 * Entradas: ID de regla y fecha efectiva.
 * Salida: identificador determinista seguro para reintentos.
 */
private fun recurringTransactionId(ruleId: String, date: LocalDate): String =
    recurringTransactionPrefix(ruleId) + date.toEpochDay()

/** Comienzo común de los identificadores que genera una regla; entrada: ID de regla. */
private fun recurringTransactionPrefix(ruleId: String): String = "recurring:$ruleId:"
