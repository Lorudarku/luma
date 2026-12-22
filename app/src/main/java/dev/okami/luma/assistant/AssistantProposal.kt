package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType

/**
 * Movimiento propuesto por el asistente tal y como lo verá y podrá corregir el usuario.
 *
 * Los campos son texto editable: nada se convierte en [Transaction] hasta que el validador de
 * Luma lo acepta al confirmar. [categoryId] ya está resuelto contra el catálogo local.
 * [amountNeedsReview] marca un importe que no aparece en lo que escribió el usuario: puede ser
 * un error del modelo y la tarjeta lo resalta.
 */
data class MovementDraft(
    val type: TransactionType,
    val amountText: String,
    val dateText: String,
    val categoryId: String?,
    val description: String,
    val amountNeedsReview: Boolean = false,
)

/**
 * Criterios con los que el repositorio busca el movimiento al que se refiere el usuario.
 * [type] limita a gastos o ingresos cuando lo dice («todos los gastos de hoy») y [period] a un
 * intervalo de varios días («los gastos de noviembre»), que siempre es obligatorio.
 */
data class MovementQuery(
    val text: String?,
    val dateText: String?,
    val amountText: String?,
    val type: TransactionType? = null,
    val period: QuestionPeriod? = null,
)

/**
 * Cambios pedidos para un movimiento existente; `null` significa «no tocar este campo».
 *
 * [categoryId] solo se aplica si [changeCategory] es verdadero, para distinguir «sin categoría»
 * de «sin cambios».
 */
data class MovementChanges(
    val type: TransactionType? = null,
    val amountText: String? = null,
    val dateText: String? = null,
    val changeCategory: Boolean = false,
    val categoryId: String? = null,
    val description: String? = null,
) {
    /** Indica si la petición no cambia nada y, por tanto, no merece una tarjeta de edición. */
    val isEmpty: Boolean
        get() = type == null && amountText == null && dateText == null && !changeCategory && description == null
}

/**
 * Acción que el asistente propone y que el usuario debe confirmar en una tarjeta.
 *
 * El modelo nunca ve ni elige identificadores: las ediciones y los borrados llevan los
 * candidatos que encontró el repositorio y el usuario elige uno.
 */
sealed interface AssistantProposal {
    /**
     * Uno o varios movimientos nuevos que se guardan juntos.
     *
     * [adjustment] explica en la tarjeta de dónde sale el importe cuando el movimiento corrige el
     * saldo; no cambia cómo se valida ni se guarda.
     */
    data class CreateMovements(
        val drafts: List<MovementDraft>,
        val adjustment: BalanceAdjustment? = null,
    ) : AssistantProposal

    /**
     * Gasto o ingreso (según el tipo del borrador) que se repite cada mes el día [dayOfMonth], a
     * partir de la próxima fecha posible.
     */
    data class CreateMonthly(val draft: MovementDraft, val dayOfMonth: Int) : AssistantProposal

    /** Modificación de un movimiento elegido entre [candidates]. */
    data class EditMovement(
        val candidates: List<Transaction>,
        val selectedId: String?,
        val changes: MovementChanges,
    ) : AssistantProposal

    /**
     * Borrado de movimientos elegidos entre [candidates]. Con [multiple] se borran todos los
     * marcados en [selectedIds] («borra todos los gastos de hoy»); si no, solo uno.
     */
    data class DeleteMovement(
        val candidates: List<Transaction>,
        val selectedIds: Set<String>,
        val multiple: Boolean = false,
    ) : AssistantProposal

    /**
     * Borrado de una regla mensual elegida entre [candidates]; [deleteMovements] borra también
     * los movimientos que ya creó (lo normal si se creó por error). [selectedId] es `null` mientras
     * no se sepa cuál es: sin elegir una no se puede borrar.
     */
    data class DeleteMonthly(
        val candidates: List<RecurringExpense>,
        val selectedId: String?,
        val deleteMovements: Boolean = true,
    ) : AssistantProposal

    /**
     * Categoría nueva con el nombre y el emoji que propone el modelo; ambos se pueden cambiar en la
     * tarjeta y se validan con las mismas reglas que la pantalla de categorías al confirmar.
     */
    data class CreateCategory(val name: String, val emoji: String) : AssistantProposal

    /**
     * Borrado de una categoría elegida entre [candidates]. Sus movimientos y mensuales se conservan
     * sin categoría.
     */
    data class DeleteCategory(val candidates: List<Category>, val selectedId: String?) : AssistantProposal

    /**
     * Límite de gasto mensual para una categoría. [categoryId] es `null` si no se sabe cuál: la
     * tarjeta obliga a elegirla. [previous] es el límite que tenía, para que se vea qué cambia.
     */
    data class SetLimit(
        val categoryId: String?,
        val amountText: String,
        val previous: Money? = null,
        val amountNeedsReview: Boolean = false,
    ) : AssistantProposal

    /** Quitar el límite de una de las categorías que lo tienen ([candidates]); `null` obliga a elegir. */
    data class RemoveLimit(val candidates: List<Category>, val selectedId: String?) : AssistantProposal
}

/**
 * Cálculo de un ajuste de saldo: lo que Luma cuenta y lo que el usuario dice tener.
 *
 * Importes en unidades mínimas de la moneda del asistente; pueden ser negativos o cero.
 * [targetText] es el saldo tal y como lo leyó el parser, para comprobar que el usuario lo dijo.
 */
data class BalanceAdjustment(
    val currentMinor: Long,
    val targetMinor: Long,
    val targetText: String,
)

/**
 * Movimiento que lleva el saldo de [currentMinor] a [targetMinor].
 *
 * Entradas: saldo que calcula Luma y saldo real, en unidades mínimas.
 * Salida: gasto si sobra dinero, ingreso si falta, con el importe positivo; `null` si ya cuadran.
 * Errores: [ArithmeticException] si la diferencia no cabe en [Long].
 */
fun adjustmentMovement(currentMinor: Long, targetMinor: Long): Pair<TransactionType, Long>? {
    val difference = Math.subtractExact(targetMinor, currentMinor)
    return when {
        difference == 0L -> null
        difference < 0L -> TransactionType.EXPENSE to Math.negateExact(difference)
        else -> TransactionType.INCOME to difference
    }
}

/**
 * Petición del modelo ya tipada, antes de consultar el repositorio.
 *
 * Las de creación pasan directamente a tarjeta; las de edición y borrado necesitan antes que el
 * repositorio busque candidatos con [query].
 */
sealed interface ParsedRequest {
    /** Propuesta de creación lista para mostrar. */
    data class Ready(val proposal: AssistantProposal) : ParsedRequest

    /** Edición pendiente de buscar el movimiento. */
    data class Edit(val query: MovementQuery, val changes: MovementChanges) : ParsedRequest

    /** Borrado pendiente de buscar el movimiento; [all] borra todos los que encajan, no solo uno. */
    data class Delete(val query: MovementQuery, val all: Boolean = false) : ParsedRequest

    /** Borrado de un gasto o ingreso mensual pendiente de buscar la regla. */
    data class DeleteMonthly(val query: MovementQuery) : ParsedRequest

    /**
     * Ajuste de saldo pendiente de conocer el saldo actual. [targetText] es el importe sin signo,
     * normalizado con coma decimal; [negative] indica un saldo en números rojos.
     */
    data class AdjustBalance(val targetText: String, val negative: Boolean) : ParsedRequest

    /** Borrado de una categoría pendiente de buscarla por [name] en el catálogo local. */
    data class DeleteCategory(val name: String) : ParsedRequest

    /**
     * Poner o cambiar el límite mensual de una categoría. [categoryId] es `null` si no se reconoce y
     * [amountText] el importe con coma decimal.
     */
    data class SetLimit(val categoryId: String?, val amountText: String) : ParsedRequest

    /** Quitar el límite mensual de una categoría; `null` si no se sabe de cuál. */
    data class RemoveLimit(val categoryId: String?) : ParsedRequest

    /**
     * Pregunta sobre lo guardado. Solo lee: no necesita tarjeta ni confirmación. [category] y [text]
     * son palabras del modelo que [QuestionResolver] contrasta con lo que dijo el usuario y con los
     * datos locales. [metric] es nulo si el modelo pidió un dato que no existe.
     */
    data class Ask(val metric: QuestionMetric?, val category: String?, val text: String?) : ParsedRequest

    /** La respuesta del modelo no es utilizable; se pide al usuario que lo reformule. */
    data object Unusable : ParsedRequest
}
