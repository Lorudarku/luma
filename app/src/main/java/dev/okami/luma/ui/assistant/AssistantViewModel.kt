package dev.okami.luma.ui.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.assistant.AssistantEngine
import dev.okami.luma.assistant.AmountCrossCheck
import dev.okami.luma.assistant.AssistantContext
import dev.okami.luma.assistant.VoiceActivity
import dev.okami.luma.assistant.assistantToolSchemas
import dev.okami.luma.assistant.AssistantModel
import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.BalanceAdjustment
import dev.okami.luma.assistant.adjustmentMovement
import dev.okami.luma.assistant.normalize
import dev.okami.luma.assistant.MAX_DRAFTS_PER_REQUEST
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.MovementChanges
import dev.okami.luma.assistant.MovementDraft
import dev.okami.luma.assistant.MovementMatcher
import dev.okami.luma.assistant.ParsedRequest
import dev.okami.luma.assistant.ToolCallParser
import dev.okami.luma.assistant.ToolCallRequest
import dev.okami.luma.assistant.buildAssistantInstructions
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.MAX_TRANSACTION_DESCRIPTION_LENGTH
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.repository.CategoryRepository
import dev.okami.luma.domain.repository.RecurringExpenseRepository
import dev.okami.luma.domain.repository.TransactionRepository
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.domain.validation.TransactionDateCodec
import dev.okami.luma.domain.validation.TransactionValidationResult
import dev.okami.luma.domain.validation.TransactionValidator
import dev.okami.luma.ui.common.DEFAULT_CURRENCY_CODE
import dev.okami.luma.ui.common.formatMinorForInput
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Moneda de los movimientos que crea el asistente; la misma que propone el formulario manual. */
const val ASSISTANT_CURRENCY = DEFAULT_CURRENCY_CODE

/** Movimientos que se leen como máximo al buscar candidatos para corregir o borrar. */
private const val SEARCH_LIMIT = 300

/** Categoría «Otros» sembrada por defecto; destino natural de un ajuste de saldo. */
private const val OTHER_CATEGORY_ID = "default-other"

/** Concepto del movimiento que cuadra el saldo; el usuario puede cambiarlo en la tarjeta. */
private const val ADJUSTMENT_DESCRIPTION = "Ajuste de saldo"

/** Estado del modelo local: sin instalar, instalado sin cargar, cargando, listo o con error. */
enum class ModelStatus { MISSING, IDLE, LOADING, READY, ERROR }

/** Quién habla en una entrada del chat. */
enum class ChatRole { USER, ASSISTANT }

/** Frases fijas del asistente; la pantalla las traduce a texto. */
enum class AssistantNote { PROPOSAL, NOT_UNDERSTOOD, NOT_HEARD, NOT_FOUND, BALANCE_MATCHES, SAVED, MONTHLY_SAVED, EDITED, DELETED, DISCARDED, FAILED, UNDONE }

/**
 * Entrada del chat.
 *
 * Una entrada del usuario lleva [text] o [voiceSeconds]; una del asistente lleva [text] (respuesta
 * libre del modelo) o [note] (frase fija). [canUndo] marca los resultados que aún se pueden deshacer.
 */
data class ChatEntry(
    val id: Long,
    val role: ChatRole,
    val text: String? = null,
    val voiceSeconds: Int? = null,
    val note: AssistantNote? = null,
    val count: Int = 0,
    val canUndo: Boolean = false,
)

/** Campos de un borrador que no superan la validación al confirmar. */
enum class DraftError { AMOUNT, DATE, FUTURE_DATE, DESCRIPTION }

/** Estado completo de la pantalla del asistente. */
data class AssistantUiState(
    val modelStatus: ModelStatus = ModelStatus.MISSING,
    val entries: List<ChatEntry> = emptyList(),
    val thinking: Boolean = false,
    val proposal: AssistantProposal? = null,
    val draftErrors: Map<Int, Set<DraftError>> = emptyMap(),
    val saving: Boolean = false,
    val categories: List<Category> = emptyList(),
)

/** Cómo revertir un resultado ya guardado. */
private sealed interface UndoAction {
    data class RemoveCreated(val ids: List<String>) : UndoAction
    data class Restore(val original: Transaction) : UndoAction
    data class Reinsert(val original: Transaction) : UndoAction
}

/**
 * Lleva la conversación con el asistente y convierte sus propuestas en escrituras confirmadas.
 *
 * Flujo obligatorio: mensaje → modelo → [ToolCallParser] → tarjeta editable → validador de Luma →
 * confirmación del usuario → repositorio. El modelo nunca escribe ni ve identificadores.
 *
 * Entradas: repositorios de la sesión, acceso al modelo local y reloj.
 */
class AssistantViewModel(
    private val transactions: TransactionRepository,
    private val recurring: RecurringExpenseRepository,
    categoryRepository: CategoryRepository,
    private val model: AssistantModel,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()
    private var engine: AssistantEngine? = null
    private var request: Job? = null
    private var nextEntryId = 0L
    private val undoActions = mutableMapOf<Long, UndoAction>()

    init {
        viewModelScope.launch {
            categoryRepository.observeCategories().collect { list -> _uiState.update { it.copy(categories = list) } }
        }
    }

    /**
     * Carga el modelo al abrir el asistente.
     *
     * Efectos: crea el motor si hay modelo y lo prepara en segundo plano.
     * Pasos: 1) sin modelo instalado se muestra la configuración; 2) si ya está listo no hace nada;
     * 3) prepara el motor y refleja el resultado.
     */
    fun open() {
        val current = engine ?: model.createEngine()
        // 1. Sin archivo de modelo, la pantalla explica cómo instalarlo.
        if (current == null) {
            _uiState.update { it.copy(modelStatus = ModelStatus.MISSING) }
            return
        }
        engine = current
        // 2. Volver a la pantalla con el motor ya cargado no repite la carga.
        if (_uiState.value.modelStatus == ModelStatus.READY || _uiState.value.modelStatus == ModelStatus.LOADING) return
        _uiState.update { it.copy(modelStatus = ModelStatus.LOADING) }
        // 3. La carga tarda segundos; el resto de la app sigue usable.
        viewModelScope.launch {
            val status = try {
                current.prepare()
                ModelStatus.READY
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ModelStatus.ERROR
            }
            // Si el usuario salió mientras cargaba, ese motor ya está liberado y no cuenta.
            if (engine === current) _uiState.update { it.copy(modelStatus = status) }
        }
    }

    /**
     * Libera el modelo al salir del asistente o antes de sustituir o borrar su archivo; el chat se
     * conserva.
     */
    fun release() {
        request?.cancel()
        engine?.close()
        engine = null
        _uiState.update {
            it.copy(thinking = false, modelStatus = if (it.modelStatus == ModelStatus.MISSING) ModelStatus.MISSING else ModelStatus.IDLE)
        }
    }

    /** Envía un mensaje escrito; se ignora si está vacío o hay otro en curso. */
    fun sendText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        run(ChatEntry(newId(), ChatRole.USER, text = clean)) { current -> interpret(current, clean) }
    }

    /**
     * Envía una nota de voz grabada en memoria.
     *
     * Pasos: 1) un audio sin voz no llega al modelo, que podría inventar movimientos; 2) se
     * transcribe y lo oído se muestra en la burbuja del usuario; 3) el texto sigue el mismo camino
     * que lo escrito, con la comprobación de importes incluida.
     */
    fun sendVoice(wav: ByteArray, seconds: Int) {
        if (seconds <= 0) return
        val entry = ChatEntry(newId(), ChatRole.USER, voiceSeconds = seconds)
        run(entry) { current ->
            // 1. Silencio o ruido de fondo: se dice que no se ha oído nada.
            val heard = if (VoiceActivity.hasSpeech(wav)) current.transcribe(wav).trim() else ""
            if (heard.isEmpty()) {
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.NOT_HEARD))
                return@run
            }
            // 2. El usuario ve qué se ha entendido antes de que se interprete.
            _uiState.update { state -> state.copy(entries = state.entries.map { if (it.id == entry.id) it.copy(text = heard) else it }) }
            // 3. Mismo flujo que un mensaje escrito.
            interpret(current, heard)
        }
    }

    /** Cancela la respuesta en curso. */
    fun cancel() {
        request?.cancel()
        _uiState.update { it.copy(thinking = false) }
    }

    /**
     * Añade el mensaje del usuario y ejecuta su tratamiento con el indicador de «pensando».
     *
     * Entradas: entrada del usuario y trabajo con el motor.
     * Pasos: 1) una propuesta pendiente se descarta al enviar algo nuevo; 2) ejecuta el trabajo;
     * 3) los errores quedan en el chat sin bloquear el registro manual.
     */
    private fun run(entry: ChatEntry, work: suspend (AssistantEngine) -> Unit) {
        val current = engine ?: return
        if (_uiState.value.thinking) return
        // 1. Lo nuevo sustituye a lo que no se confirmó.
        _uiState.update { it.copy(entries = it.entries + entry, thinking = true, proposal = null, draftErrors = emptyMap()) }
        request = viewModelScope.launch {
            try {
                // 2. Transcribir, interpretar o ambas cosas.
                work(current)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 3. Se olvida el tema para no arrastrar un estado roto del motor.
                current.startNewTopic()
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.FAILED))
            } finally {
                _uiState.update { it.copy(thinking = false) }
            }
        }
    }

    /**
     * Pide al modelo que interprete un texto y lo convierte en tarjeta o frase.
     *
     * Pasos: 1) el contexto se reconstruye cada vez (día y categorías actuales); 2) una propuesta
     * cierra el tema; una pregunta lo mantiene abierto para la respuesta del usuario.
     */
    private suspend fun interpret(current: AssistantEngine, text: String) {
        // 1. Si cambia el día o las categorías, el modelo lo sabe.
        val state = _uiState.value
        val context = AssistantContext(
            buildAssistantInstructions(today(), state.categories),
            assistantToolSchemas(today(), state.categories.map { it.name }),
        )
        // 2. Tarjeta o frase.
        when (val reply = current.send(text, context)) {
            is ModelReply.Text -> addAssistant(
                if (reply.text.isBlank()) ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.NOT_UNDERSTOOD)
                else ChatEntry(newId(), ChatRole.ASSISTANT, text = reply.text)
            )
            is ModelReply.ToolCalls -> {
                current.startNewTopic()
                handleCalls(reply.calls, text)
            }
        }
    }

    /**
     * Convierte las llamadas del modelo en una propuesta, buscando candidatos si hace falta.
     *
     * Entradas: llamadas del modelo y texto del usuario (escrito o transcrito).
     * Pasos: 1) varias llamadas de creación se funden en una; 2) si no, se usa la primera
     * interpretable; 3) ediciones y borrados buscan el movimiento en el repositorio y un ajuste
     * que ya cuadra se dice en el chat; 4) se marcan
     * los importes que no aparecen en el texto.
     */
    private suspend fun handleCalls(calls: List<ToolCallRequest>, userText: String) {
        val categories = _uiState.value.categories
        val parsed = calls.map { ToolCallParser.parse(it.name, it.arguments, categories, today()) }
        // 1. «Gasté 5 en café» y «10 en taxi» pueden llegar como dos llamadas: se muestran juntas.
        val creations = parsed.filterIsInstance<ParsedRequest.Ready>().map { it.proposal }
            .filterIsInstance<AssistantProposal.CreateMovements>()
        val proposal = when {
            creations.size > 1 && calls.all { it.name == AssistantToolNames.CREATE_MOVEMENTS } ->
                AssistantProposal.CreateMovements(creations.flatMap { it.drafts }.take(MAX_DRAFTS_PER_REQUEST))
            // 2-3. Ante varias acciones distintas se atiende la primera que tenga sentido.
            else -> parsed.firstNotNullOfOrNull { resolve(it, categories) }
        }
        when {
            proposal == null && parsed.any { it is ParsedRequest.AdjustBalance } ->
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.BALANCE_MATCHES))
            proposal == null && parsed.any { it is ParsedRequest.Edit || it is ParsedRequest.Delete } ->
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.NOT_FOUND))
            proposal == null -> addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.NOT_UNDERSTOOD))
            else -> {
                // 4. Un importe que el usuario no escribió se resalta para que lo revise.
                val checked = AmountCrossCheck.mark(proposal, userText)
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.PROPOSAL))
                _uiState.update { it.copy(proposal = checked) }
            }
        }
    }

    /**
     * Completa una petición con datos locales.
     *
     * Entradas: petición tipada y categorías. Salida: propuesta o `null` si no hay candidatos.
     */
    private suspend fun resolve(request: ParsedRequest, categories: List<Category>): AssistantProposal? = when (request) {
        is ParsedRequest.Ready -> request.proposal
        is ParsedRequest.Edit -> candidates(request.query, categories).takeIf { it.isNotEmpty() }?.let {
            AssistantProposal.EditMovement(it, it.first().id, request.changes)
        }
        is ParsedRequest.Delete -> candidates(request.query, categories).takeIf { it.isNotEmpty() }?.let {
            AssistantProposal.DeleteMovement(it, it.first().id)
        }
        is ParsedRequest.AdjustBalance -> adjustment(request, categories)
        ParsedRequest.Unusable -> null
    }

    /**
     * Prepara el movimiento que cuadra el saldo de Luma con el real.
     *
     * Entradas: saldo real leído del modelo y categorías.
     * Salida: tarjeta con un gasto o ingreso de hoy, o `null` si el saldo ya coincide o no se lee.
     * Pasos: 1) convierte el saldo real a unidades mínimas; 2) calcula lo que Luma cuenta hoy con
     * los mismos movimientos que «Dinero actual» de Inicio; 3) la diferencia la calcula Luma, no el
     * modelo; 4) se propone como un movimiento normal, editable antes de guardar.
     */
    private suspend fun adjustment(request: ParsedRequest.AdjustBalance, categories: List<Category>): AssistantProposal? {
        // 1. Cero no es un importe válido para un movimiento, pero sí un saldo posible.
        val magnitude = if (request.targetText.all { it == '0' || it == ',' }) 0L
        else (MoneyInputParser.parse(request.targetText, ASSISTANT_CURRENCY) as? AmountParseResult.Valid)?.money?.amountMinor
            ?: return null
        val target = if (request.negative) Math.negateExact(magnitude) else magnitude
        // 2. Todo lo anterior a mañana: los movimientos de hoy ya cuentan.
        val tomorrow = today().plusDays(1).atStartOfDay(clock.zone).toInstant()
        val current = transactions.balanceBefore(ASSISTANT_CURRENCY, tomorrow)
        // 3. Gasto si Luma cuenta de más, ingreso si cuenta de menos.
        val (type, amount) = adjustmentMovement(current, target) ?: return null
        // 4. «Otros» si existe; el usuario puede cambiarla en la tarjeta.
        val other = categories.firstOrNull { it.id == OTHER_CATEGORY_ID } ?: categories.firstOrNull { normalize(it.name) == "otros" }
        val draft = MovementDraft(
            type = type,
            amountText = formatMinorForInput(amount, ASSISTANT_CURRENCY),
            dateText = TransactionDateCodec.format(today()),
            categoryId = other?.id,
            description = ADJUSTMENT_DESCRIPTION,
        )
        return AssistantProposal.CreateMovements(listOf(draft), BalanceAdjustment(current, target, request.targetText))
    }

    /** Busca y ordena movimientos guardados que encajan con la descripción del usuario. */
    private suspend fun candidates(query: dev.okami.luma.assistant.MovementQuery, categories: List<Category>): List<Transaction> {
        val window = MovementMatcher.searchWindow(query, today())
        val from = window.start.atStartOfDay(clock.zone).toInstant()
        val to = window.endInclusive.plusDays(1).atStartOfDay(clock.zone).toInstant().minusMillis(1)
        return MovementMatcher.rank(transactions.findBetween(from, to, SEARCH_LIMIT), query, categories, clock.zone, ASSISTANT_CURRENCY)
    }

    /** Sustituye un borrador de la tarjeta por su versión corregida. */
    fun updateDraft(index: Int, draft: MovementDraft) = updateProposal { proposal ->
        when (proposal) {
            is AssistantProposal.CreateMovements ->
                proposal.copy(drafts = proposal.drafts.mapIndexed { i, old -> if (i == index) draft else old })
            is AssistantProposal.CreateMonthly -> proposal.copy(draft = draft)
            else -> proposal
        }
    }

    /** Quita un borrador de la tarjeta; si no queda ninguno, la tarjeta se descarta. */
    fun removeDraft(index: Int) {
        val proposal = _uiState.value.proposal as? AssistantProposal.CreateMovements ?: return
        val remaining = proposal.drafts.filterIndexed { i, _ -> i != index }
        if (remaining.isEmpty()) discard() else _uiState.update { it.copy(proposal = proposal.copy(drafts = remaining), draftErrors = emptyMap()) }
    }

    /** Cambia el día de cobro de un gasto mensual propuesto. */
    fun updateMonthlyDay(day: Int) = updateProposal { proposal ->
        if (proposal is AssistantProposal.CreateMonthly && day in 1..31) proposal.copy(dayOfMonth = day) else proposal
    }

    /** Elige otro de los movimientos encontrados. */
    fun selectCandidate(id: String) = updateProposal { proposal ->
        when (proposal) {
            is AssistantProposal.EditMovement -> if (proposal.candidates.any { it.id == id }) proposal.copy(selectedId = id) else proposal
            is AssistantProposal.DeleteMovement -> if (proposal.candidates.any { it.id == id }) proposal.copy(selectedId = id) else proposal
            else -> proposal
        }
    }

    /** Sustituye los cambios propuestos para el movimiento elegido. */
    fun updateChanges(changes: MovementChanges) = updateProposal { proposal ->
        if (proposal is AssistantProposal.EditMovement) proposal.copy(changes = changes) else proposal
    }

    /** Aplica una transformación a la propuesta visible y limpia errores antiguos. */
    private fun updateProposal(transform: (AssistantProposal) -> AssistantProposal) {
        _uiState.update { state -> state.copy(proposal = state.proposal?.let(transform), draftErrors = emptyMap()) }
    }

    /** Descarta la tarjeta sin guardar nada. */
    fun discard() {
        if (_uiState.value.proposal == null) return
        _uiState.update { it.copy(proposal = null, draftErrors = emptyMap()) }
        addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.DISCARDED))
    }

    /**
     * Valida la tarjeta con las reglas de Luma y, si todo es correcto, la guarda.
     *
     * Pasos: 1) valida y construye los modelos de dominio; 2) con errores, los muestra y no escribe;
     * 3) escribe en una sola operación; 4) deja en el chat el resultado y cómo deshacerlo.
     */
    fun confirm() {
        val state = _uiState.value
        val proposal = state.proposal ?: return
        if (state.saving) return
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                when (proposal) {
                    is AssistantProposal.CreateMovements -> confirmMovements(proposal)
                    is AssistantProposal.CreateMonthly -> confirmMonthly(proposal)
                    is AssistantProposal.EditMovement -> confirmEdit(proposal)
                    is AssistantProposal.DeleteMovement -> confirmDelete(proposal)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.FAILED))
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
        }
    }

    /** Valida todos los borradores y los guarda juntos o ninguno. */
    private suspend fun confirmMovements(proposal: AssistantProposal.CreateMovements) {
        // 1. Cada borrador pasa por el mismo validador que el formulario manual.
        val results = proposal.drafts.map { validate(it, idFactory()) }
        val errors = results.mapIndexedNotNull { index, result -> result.second.takeIf { it.isNotEmpty() }?.let { index to it } }.toMap()
        // 2. Un solo error impide guardar el lote: el usuario corrige y vuelve a confirmar.
        if (errors.isNotEmpty()) {
            _uiState.update { it.copy(draftErrors = errors) }
            return
        }
        // 3. Room inserta el lote en una transacción.
        val created = results.mapNotNull { it.first }
        transactions.addAll(created)
        // 4. El resultado queda en el chat con opción de deshacer.
        finish(AssistantNote.SAVED, created.size, UndoAction.RemoveCreated(created.map { it.id }))
    }

    /**
     * Crea la regla mensual a partir de la próxima fecha con ese día (hoy incluido).
     *
     * Pasos: 1) valida importe y nota; 2) calcula el primer cargo; 3) guarda la regla y sus cuotas vencidas.
     */
    private suspend fun confirmMonthly(proposal: AssistantProposal.CreateMonthly) {
        val draft = proposal.draft
        // 1. Mismas reglas de importe y nota que el formulario de gastos mensuales.
        val amount = MoneyInputParser.parse(draft.amountText, ASSISTANT_CURRENCY)
        val description = draft.description.trim().ifEmpty { null }
        val errors = buildSet {
            if (amount !is AmountParseResult.Valid) add(DraftError.AMOUNT)
            if ((description?.length ?: 0) > MAX_TRANSACTION_DESCRIPTION_LENGTH) add(DraftError.DESCRIPTION)
        }
        if (errors.isNotEmpty()) {
            _uiState.update { it.copy(draftErrors = mapOf(0 to errors)) }
            return
        }
        // 2-3. Si el día ya pasó este mes, el primer cargo es el mes que viene: no se inventan gastos pasados.
        val start = firstMonthlyDate(proposal.dayOfMonth, today())
        val rule = RecurringExpense(
            id = idFactory(), money = (amount as AmountParseResult.Valid).money, dayOfMonth = proposal.dayOfMonth,
            startDate = start, description = description, categoryId = draft.categoryId, active = true,
        )
        recurring.saveAndGenerate(rule, today(), clock.zone)
        finish(AssistantNote.MONTHLY_SAVED, 1, null)
    }

    /**
     * Aplica los cambios al movimiento elegido y lo guarda con su misma identidad.
     *
     * Pasos: 1) combina valores actuales y cambios; 2) valida; 3) un gasto mensual convertido en
     * ingreso deja de ser cuota, como en el formulario manual; 4) guarda y permite deshacer.
     */
    private suspend fun confirmEdit(proposal: AssistantProposal.EditMovement) {
        val original = proposal.candidates.firstOrNull { it.id == proposal.selectedId } ?: return
        val changes = proposal.changes
        // 1. Lo que no se pidió cambiar conserva su valor actual.
        val type = changes.type ?: original.type
        val draft = MovementDraft(
            type = type,
            amountText = changes.amountText ?: formatMinorForInput(original.money.amountMinor, original.money.currencyCode),
            dateText = changes.dateText ?: TransactionDateCodec.format(original.occurredAt.atZone(clock.zone).toLocalDate()),
            categoryId = if (changes.changeCategory) changes.categoryId else original.categoryId,
            description = changes.description ?: original.description.orEmpty(),
        )
        // 3. Una cuota mensual solo puede ser un gasto.
        val keepsRecurrence = type == TransactionType.EXPENSE
        val (updated, errors) = validate(
            draft, original.id, original.money.currencyCode,
            original.recurringExpenseId.takeIf { keepsRecurrence }, original.recurrenceDate.takeIf { keepsRecurrence },
        )
        // 2. Errores a la tarjeta, sin escribir.
        if (updated == null) {
            _uiState.update { it.copy(draftErrors = mapOf(0 to errors)) }
            return
        }
        // 4. Guardar y recordar el original.
        transactions.update(updated)
        finish(AssistantNote.EDITED, 1, UndoAction.Restore(original))
    }

    /** Borra el movimiento elegido y guarda una copia para poder deshacerlo. */
    private suspend fun confirmDelete(proposal: AssistantProposal.DeleteMovement) {
        val original = proposal.candidates.firstOrNull { it.id == proposal.selectedId } ?: return
        transactions.delete(original.id)
        finish(AssistantNote.DELETED, 1, UndoAction.Reinsert(original))
    }

    /** Cierra la tarjeta y deja el resultado en el chat. */
    private fun finish(note: AssistantNote, count: Int, undo: UndoAction?) {
        val entry = ChatEntry(newId(), ChatRole.ASSISTANT, note = note, count = count, canUndo = undo != null)
        undo?.let { undoActions[entry.id] = it }
        _uiState.update { it.copy(proposal = null, draftErrors = emptyMap()) }
        addAssistant(entry)
    }

    /**
     * Deshace un resultado anterior del chat.
     *
     * Entrada: entrada con [ChatEntry.canUndo]. Efectos: borra lo creado, restaura lo editado o
     * vuelve a insertar lo borrado; después la entrada ya no se puede deshacer.
     */
    fun undo(entryId: Long) {
        val action = undoActions.remove(entryId) ?: return
        _uiState.update { state -> state.copy(entries = state.entries.map { if (it.id == entryId) it.copy(canUndo = false) else it }) }
        viewModelScope.launch {
            try {
                when (action) {
                    is UndoAction.RemoveCreated -> action.ids.forEach { transactions.delete(it) }
                    is UndoAction.Restore -> transactions.update(action.original)
                    is UndoAction.Reinsert -> transactions.add(action.original)
                }
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.UNDONE))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = AssistantNote.FAILED))
            }
        }
    }

    /**
     * Valida un borrador con [TransactionValidator].
     *
     * Salida: transacción válida o errores de campo.
     */
    private fun validate(
        draft: MovementDraft,
        id: String,
        currency: String = ASSISTANT_CURRENCY,
        recurringExpenseId: String? = null,
        recurrenceDate: LocalDate? = null,
    ): Pair<Transaction?, Set<DraftError>> {
        val result = TransactionValidator.validate(
            id = id, type = draft.type, amountText = draft.amountText, currencyCode = currency,
            dateText = draft.dateText, descriptionText = draft.description, zoneId = clock.zone, today = today(),
            categoryId = draft.categoryId, recurringExpenseId = recurringExpenseId, recurrenceDate = recurrenceDate,
        )
        return when (result) {
            is TransactionValidationResult.Valid -> result.transaction to emptySet()
            is TransactionValidationResult.Invalid -> null to buildSet {
                if (result.errors.amount != null) add(DraftError.AMOUNT)
                if (result.errors.invalidDate) add(DraftError.DATE)
                if (result.errors.futureDate) add(DraftError.FUTURE_DATE)
                if (result.errors.descriptionTooLong) add(DraftError.DESCRIPTION)
            }
        }
    }

    private fun addAssistant(entry: ChatEntry) = _uiState.update { it.copy(entries = it.entries + entry) }
    private fun newId(): Long = nextEntryId++
    private fun today(): LocalDate = LocalDate.now(clock)

    /** Libera el motor cuando la sesión se bloquea o se cierra. */
    override fun onCleared() {
        engine?.close()
        engine = null
    }

    companion object {
        /**
         * Primera fecha, hoy incluido, en la que cae un cargo mensual con ese día.
         *
         * Entradas: día del mes (1–31) y hoy. Salida: fecha ajustada al último día de meses cortos.
         */
        fun firstMonthlyDate(dayOfMonth: Int, today: LocalDate): LocalDate {
            val thisMonth = YearMonth.from(today)
            val candidate = thisMonth.atDay(dayOfMonth.coerceAtMost(thisMonth.lengthOfMonth()))
            if (candidate >= today) return candidate
            val next = thisMonth.plusMonths(1)
            return next.atDay(dayOfMonth.coerceAtMost(next.lengthOfMonth()))
        }

        /**
         * Crea la factory con los repositorios de la sesión.
         *
         * Entradas: repositorios y acceso al modelo local.
         */
        fun factory(
            transactions: TransactionRepository,
            recurring: RecurringExpenseRepository,
            categories: CategoryRepository,
            model: AssistantModel,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AssistantViewModel(transactions, recurring, categories, model) }
        }
    }
}
