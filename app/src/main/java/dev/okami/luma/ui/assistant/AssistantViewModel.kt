package dev.okami.luma.ui.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.assistant.AssistantEngine
import dev.okami.luma.assistant.AssistantLanguage
import dev.okami.luma.assistant.AmountCrossCheck
import dev.okami.luma.assistant.VoiceActivity
import dev.okami.luma.assistant.AssistantModel
import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.BalanceAdjustment
import dev.okami.luma.assistant.adjustmentMovement
import dev.okami.luma.assistant.normalize
import dev.okami.luma.assistant.MAX_DRAFTS_PER_REQUEST
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.MovementChanges
import dev.okami.luma.assistant.MovementDraft
import dev.okami.luma.assistant.MovementMatcher
import dev.okami.luma.assistant.MovementQuery
import dev.okami.luma.assistant.MovementQuestion
import dev.okami.luma.assistant.ParsedRequest
import dev.okami.luma.assistant.QuestionAnswer
import dev.okami.luma.assistant.QuestionMetric
import dev.okami.luma.assistant.ConversationMemory
import dev.okami.luma.assistant.NextStep
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.MAX_CATEGORY_EMOJI_CODE_POINTS
import dev.okami.luma.domain.model.MAX_CATEGORY_NAME_LENGTH
import dev.okami.luma.domain.model.MAX_TRANSACTION_DESCRIPTION_LENGTH
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.normalizeCategoryName
import dev.okami.luma.domain.model.usesDecimalComma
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
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Moneda de los movimientos que crea el asistente; la misma que propone el formulario manual. */
const val ASSISTANT_CURRENCY = DEFAULT_CURRENCY_CODE

/** Movimientos que se leen como máximo al buscar candidatos para corregir o borrar. */
private const val SEARCH_LIMIT = 300

/** Preguntas que se responden como máximo en un solo mensaje. */
private const val MAX_QUESTIONS = 3

/** Categoría «Otros» sembrada por defecto; destino natural de un ajuste de saldo. */
private const val OTHER_CATEGORY_ID = "default-other"

/** Nombre de esa categoría en cada idioma, por si el usuario la borró y la volvió a crear. */
private val OTHER_CATEGORY_NAMES = setOf("otros", "other")

/** Estado del modelo local: sin instalar, instalado sin cargar, cargando, listo o con error. */
enum class ModelStatus { MISSING, IDLE, LOADING, READY, ERROR }

/** Quién habla en una entrada del chat. */
enum class ChatRole { USER, ASSISTANT }

/** Frases fijas del asistente; la pantalla las traduce a texto. */
enum class AssistantNote {
    PROPOSAL, NOT_UNDERSTOOD, NOT_HEARD, NOT_FOUND, CATEGORY_NOT_FOUND, BALANCE_MATCHES, MONTHLY_DELETED, SAVED, MONTHLY_SAVED,
    MISSING_AMOUNT, NEEDS_DETAIL, LIMIT_SAVED, LIMIT_REMOVED, LIMIT_NOT_FOUND, EDITED, DELETED, CATEGORY_SAVED, CATEGORY_DELETED, DISCARDED, FAILED, UNDONE,
}

/**
 * Entrada del chat.
 *
 * Una entrada del usuario lleva [text] o [voiceSeconds]; una del asistente lleva [note] (frase fija) o
 * [answer] (cifras calculadas por Luma): lo que redacta el modelo nunca se enseña. [canUndo] marca los resultados que aún se pueden deshacer.
 */
data class ChatEntry(
    val id: Long,
    val role: ChatRole,
    val text: String? = null,
    val voiceSeconds: Int? = null,
    val note: AssistantNote? = null,
    val count: Int = 0,
    val canUndo: Boolean = false,
    val answer: QuestionAnswer? = null,
)

/** Campos de un borrador que no superan la validación al confirmar. */
enum class DraftError { AMOUNT, DATE, FUTURE_DATE, DESCRIPTION, CATEGORY_NAME, CATEGORY_DUPLICATE, CATEGORY_EMOJI, CATEGORY_MISSING }

/** Estado completo de la pantalla del asistente. */
data class AssistantUiState(
    val modelStatus: ModelStatus = ModelStatus.MISSING,
    val entries: List<ChatEntry> = emptyList(),
    val thinking: Boolean = false,
    val proposal: AssistantProposal? = null,
    val draftErrors: Map<Int, Set<DraftError>> = emptyMap(),
    val saving: Boolean = false,
    val categories: List<Category> = emptyList(),
    val voiceAvailable: Boolean = true,
)

/** Cómo revertir un resultado ya guardado. */
private sealed interface UndoAction {
    data class RemoveCreated(val ids: List<String>) : UndoAction
    data class Restore(val original: Transaction) : UndoAction
    data class Reinsert(val originals: List<Transaction>) : UndoAction
    data class RemoveCategory(val id: String) : UndoAction
    data class RestoreLimit(val categoryId: String, val limit: Money?) : UndoAction
}

/**
 * Lleva la conversación con el asistente y convierte sus propuestas en escrituras confirmadas.
 *
 * Flujo obligatorio: mensaje → modelo → contraste con el mensaje ([AssistantLanguage.refiner]) → tarjeta editable → validador de Luma →
 * confirmación del usuario → repositorio. El modelo nunca escribe ni ve identificadores.
 *
 * Entradas: repositorios de la sesión, acceso al modelo local y reloj.
 */
class AssistantViewModel(
    private val transactions: TransactionRepository,
    private val recurring: RecurringExpenseRepository,
    private val categoryRepository: CategoryRepository,
    private val model: AssistantModel,
    private val adjustmentNote: String,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()
    private var engine: AssistantEngine? = null
    private var request: Job? = null
    private var nextEntryId = 0L
    private val undoActions = mutableMapOf<Long, UndoAction>()

    /** Lo que hace falta del mensaje anterior para entender el siguiente. */
    private val memory = ConversationMemory()

    /** Idioma en el que se habla; lo dice la pantalla al abrirse. */
    private var language = AssistantLanguage.SPANISH

    init {
        viewModelScope.launch {
            categoryRepository.observeCategories().collect { list -> _uiState.update { it.copy(categories = list) } }
        }
    }

    /**
     * Carga el modelo al abrir el asistente.
     *
     * Entrada: idioma de los textos que se ven, que puede cambiar con la sesión abierta.
     * Efectos: crea el motor si hay modelo y lo prepara en segundo plano.
     * Pasos: 0) con otro idioma, el tema en curso ya no vale: sus instrucciones iban en el anterior; 1) sin modelo instalado se muestra la configuración; 2) si ya está listo no hace nada;
     * 3) prepara el motor y refleja el resultado.
     */
    fun open(language: AssistantLanguage) {
        // 0. El siguiente mensaje lleva las instrucciones del idioma nuevo.
        if (language != this.language) engine?.startNewTopic()
        this.language = language
        val current = engine ?: model.createEngine()
        // 1. Sin archivo de modelo, la pantalla explica cómo instalarlo.
        if (current == null) {
            _uiState.update { it.copy(modelStatus = ModelStatus.MISSING) }
            return
        }
        engine = current
        _uiState.update { it.copy(voiceAvailable = current.supportsVoice) }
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
            val heard = if (VoiceActivity.hasSpeech(wav)) current.transcribe(wav, language).trim() else ""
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
        // 1. Lo nuevo sustituye a lo que no se confirmó, pero «no, eran 15» aún puede corregirlo.
        (_uiState.value.proposal as? AssistantProposal.CreateMovements)?.let { card ->
            memory.talkedAboutCard(card.drafts.takeIf { card.adjustment == null }.orEmpty(), saved = false)
        }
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
     * Pasos: 0) lo que solo se entiende con el mensaje anterior («¿y en octubre?», «súbelo a 300», «no, eran
     * 15», «20 euros») se resuelve sin el modelo; 1) el contexto se reconstruye cada vez (día y categorías
     * actuales); 2) [AssistantLanguage.refiner] contrasta la respuesta con lo que dijo el usuario; 3) una propuesta
     * cierra el tema; una pregunta del modelo lo mantiene abierto para la respuesta del usuario.
     */
    private suspend fun interpret(current: AssistantEngine, text: String) {
        val state = _uiState.value
        // Un cambio de idioma a media respuesta no la mezcla: vale para el mensaje siguiente.
        val spoken = language
        // 0. Solo cuenta una pregunta si fue lo último que respondió el asistente.
        val answered = state.entries.lastOrNull { it.role == ChatRole.ASSISTANT }?.answer?.question
        val request = when (val next = memory.next(text, answered, state.categories, today(), spoken)) {
            is NextStep.Answer -> return addAnswer(next.question)
            is NextStep.Propose -> return propose(listOf(next.request), next.context, spoken)
            is NextStep.AskModel -> next.text
        }
        // 1. Si cambia el día o las categorías, el modelo lo sabe.
        val reply = current.send(request, spoken.context(today(), state.categories))
        // 2. El texto del usuario manda sobre lo que proponga el modelo.
        val understood = spoken.refiner.refine(reply, request, state.categories, today())
        // 3. Tarjeta, respuesta o frase.
        val keepsTopic = memory.remember(request, understood, reply, today(), spoken)
        if (!keepsTopic) current.startNewTopic()
        when {
            understood.requests.isNotEmpty() -> propose(understood.requests, request, spoken)
            understood.missingAmount -> addNote(AssistantNote.MISSING_AMOUNT)
            // El modelo pide algo más: Luma lo dice con su propia frase, nunca con un texto escrito por la IA.
            keepsTopic -> addNote(AssistantNote.NEEDS_DETAIL)
            else -> addNote(AssistantNote.NOT_UNDERSTOOD)
        }
    }

    /**
     * Convierte las peticiones ya contrastadas en una respuesta o en una tarjeta.
     *
     * Entradas: peticiones (al menos una), texto del usuario (escrito o transcrito) y su idioma.
     * Pasos: 1) las preguntas solo leen y se responden sin tarjeta; si el mensaje también pide un
     * cambio, manda el cambio; 2) varias creaciones se funden en una, y varios borrados en una lista;
     * 3) si no, se usa la primera que tenga sentido con los datos locales; 4) sin nada que enseñar se
     * dice por qué; 5) se marcan los importes que no aparecen en el texto; 6) en inglés se escriben con
     * punto decimal si es lo que usa la región, igual que en los formularios.
     */
    private suspend fun propose(requests: List<ParsedRequest>, userText: String, spoken: AssistantLanguage) {
        val categories = _uiState.value.categories
        // 1. Una pregunta nunca acaba en un cambio.
        if (requests.all { it is ParsedRequest.Ask }) {
            requests.filterIsInstance<ParsedRequest.Ask>().map { spoken.questions.resolve(it, userText, categories, today()) }
                .distinct().take(MAX_QUESTIONS).forEach { addAnswer(it) }
            return
        }
        // 2. «Gasté 5 en café» y «10 en taxi» pueden llegar como dos llamadas: se muestran juntas.
        val creations = requests.filterIsInstance<ParsedRequest.Ready>().map { it.proposal }.filterIsInstance<AssistantProposal.CreateMovements>()
        val deletions = requests.filterIsInstance<ParsedRequest.Delete>()
        val proposal = when {
            creations.size > 1 && creations.size == requests.size ->
                AssistantProposal.CreateMovements(creations.flatMap { it.drafts }.take(MAX_DRAFTS_PER_REQUEST))
            deletions.size > 1 && deletions.size == requests.size -> mergedDelete(deletions, categories)
            // 3. Ante varias acciones distintas se atiende la primera que tenga sentido.
            else -> requests.firstNotNullOfOrNull { resolve(it, categories, userText) }
        }
        // 4. No encontrar nada que cambiar también es una respuesta.
        if (proposal == null) return addNote(notFoundNote(requests))
        // 5. Un importe que el usuario no escribió se resalta; una categoría repetida se avisa antes de confirmar.
        val marked = AmountCrossCheck.mark(proposal, userText, spoken)
        // 6. Por dentro el asistente siempre usa coma; el validador lee las dos.
        val checked = if (spoken == AssistantLanguage.ENGLISH && !usesDecimalComma(Locale.getDefault())) withDecimalPoint(marked) else marked
        addNote(AssistantNote.PROPOSAL)
        memory.talkedAboutLimit((checked as? AssistantProposal.SetLimit)?.categoryId)
        _uiState.update { it.copy(proposal = checked, draftErrors = categoryErrors(checked, categories)) }
    }

    /** La misma propuesta con los importes editables escritos con punto decimal. */
    private fun withDecimalPoint(proposal: AssistantProposal): AssistantProposal {
        val pointed = { draft: MovementDraft -> draft.copy(amountText = draft.amountText.replace(',', '.')) }
        return when (proposal) {
            is AssistantProposal.CreateMovements -> proposal.copy(drafts = proposal.drafts.map(pointed))
            is AssistantProposal.CreateMonthly -> proposal.copy(draft = pointed(proposal.draft))
            is AssistantProposal.EditMovement -> proposal.copy(changes = proposal.changes.copy(amountText = proposal.changes.amountText?.replace(',', '.')))
            is AssistantProposal.SetLimit -> proposal.copy(amountText = proposal.amountText.replace(',', '.'))
            else -> proposal
        }
    }

    /** Frase que explica por qué unas peticiones no han dado ninguna tarjeta. */
    private fun notFoundNote(requests: List<ParsedRequest>): AssistantNote = when {
        requests.any { it is ParsedRequest.AdjustBalance } -> AssistantNote.BALANCE_MATCHES
        requests.any { it is ParsedRequest.DeleteCategory } -> AssistantNote.CATEGORY_NOT_FOUND
        requests.any { it is ParsedRequest.RemoveLimit } -> AssistantNote.LIMIT_NOT_FOUND
        requests.any { it is ParsedRequest.Edit || it is ParsedRequest.Delete || it is ParsedRequest.DeleteMonthly } -> AssistantNote.NOT_FOUND
        else -> AssistantNote.NOT_UNDERSTOOD
    }

    /**
     * Completa una petición con datos locales.
     *
     * Entradas: petición tipada, categorías y texto del usuario. Salida: propuesta o `null` si no hay
     * candidatos.
     */
    private suspend fun resolve(request: ParsedRequest, categories: List<Category>, userText: String): AssistantProposal? = when (request) {
        is ParsedRequest.Ready -> request.proposal
        is ParsedRequest.Edit -> candidates(request.query, categories).takeIf { it.isNotEmpty() }?.let {
            AssistantProposal.EditMovement(it, it.first().id, request.changes)
        }
        is ParsedRequest.Delete -> if (request.all) {
            // «Todos»: cada criterio dado es obligatorio y todos salen marcados; sin criterios no se borra nada.
            val query = request.query
            if (!hasCriteria(query)) null else allMatching(query, categories).takeIf { it.isNotEmpty() }?.let { found ->
                AssistantProposal.DeleteMovement(found, found.map { it.id }.toSet(), multiple = true)
            }
        } else {
            candidates(request.query, categories).takeIf { it.isNotEmpty() }?.let {
                AssistantProposal.DeleteMovement(it, setOf(it.first().id))
            }
        }
        is ParsedRequest.AdjustBalance -> adjustment(request, categories)
        is ParsedRequest.DeleteCategory -> MovementMatcher.matchCategories(request.name, categories)
            .takeIf { it.isNotEmpty() }?.let { AssistantProposal.DeleteCategory(it, it.first().id) }
        // Las reglas son pocas: se leen todas. Solo sale marcada la que el usuario ha señalado.
        is ParsedRequest.DeleteMonthly -> MovementMatcher
            .matchRules(recurring.observeRules().first(), request.query, userText, categories, ASSISTANT_CURRENCY)
            .takeIf { it.candidates.isNotEmpty() }?.let { AssistantProposal.DeleteMonthly(it.candidates, it.selectedId) }
        is ParsedRequest.SetLimit -> AssistantProposal.SetLimit(request.categoryId, request.amountText, categories.firstOrNull { it.id == request.categoryId }?.monthlyLimit)
        // Solo se ofrecen categorías que tienen límite; si no se nombró ninguna, elige el usuario.
        is ParsedRequest.RemoveLimit -> categories.filter { it.monthlyLimit != null && (request.categoryId == null || it.id == request.categoryId) }
            .takeIf { it.isNotEmpty() }?.let { AssistantProposal.RemoveLimit(it, it.singleOrNull()?.id) }
        // Las preguntas no proponen cambios; se atienden antes de llegar aquí.
        is ParsedRequest.Ask, ParsedRequest.Unusable -> null
    }

    /**
     * Calcula la respuesta a una pregunta con los datos locales y la añade al chat.
     *
     * Entrada: pregunta ya resuelta. Efectos: solo lee del repositorio; no guarda nada.
     * Se leen todos los movimientos del periodo, sin límite: un total recortado sería falso.
     */
    private suspend fun addAnswer(question: MovementQuestion) {
        val from = (question.period.start ?: TransactionDateCodec.MIN_DATE).atStartOfDay(clock.zone).toInstant()
        val to = question.period.end.plusDays(1).atStartOfDay(clock.zone).toInstant().minusMillis(1)
        val movements = transactions.findBetween(from, to, Int.MAX_VALUE)
        val categories = _uiState.value.categories
        val answer = withContext(computeDispatcher) { language.questions.answer(question, movements, categories, clock.zone) }
        if (question.metric == QuestionMetric.LIMIT) memory.talkedAboutLimit(question.categoryId)
        addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, answer = answer))
    }

    /**
     * Une varios borrados en una sola lista para confirmar de una vez.
     *
     * Entradas: borrados tipados y categorías. Salida: propuesta múltiple o `null` si nada encaja.
     * Pasos: 1) cada borrado aporta todos los que encajan («todos») o su mejor candidato; 2) se
     * quitan duplicados y todos salen marcados.
     */
    private suspend fun mergedDelete(deletions: List<ParsedRequest.Delete>, categories: List<Category>): AssistantProposal? {
        // 1. Cada petición se resuelve como si llegara sola.
        val found = deletions.flatMap { request ->
            when {
                !request.all -> candidates(request.query, categories).take(1)
                hasCriteria(request.query) -> allMatching(request.query, categories)
                // Un «todos» sin criterios legibles no aporta nada: tampoco uno cualquiera.
                else -> emptyList()
            }
        }.distinctBy { it.id }
        // 2. Una sola lista con casillas marcadas.
        return found.takeIf { it.isNotEmpty() }?.let { AssistantProposal.DeleteMovement(it, it.map { t -> t.id }.toSet(), multiple = true) }
    }

    /**
     * Indica si unos criterios bastan para «borrar todos»: sin ninguno se borraría el histórico.
     *
     * Una fecha ilegible no cuenta como criterio y además lo impide: «todos los de <fecha rota>»
     * no debe convertirse en «todos».
     */
    private fun hasCriteria(query: MovementQuery): Boolean {
        val date = query.dateText?.let(TransactionDateCodec::parse)
        if (query.dateText != null && date == null) return false
        return query.text?.let { MovementMatcher.searchWords(it).isNotEmpty() } == true || date != null || query.amountText != null || query.period != null
    }

    /**
     * Errores que ya se conocen al mostrar una categoría nueva, para avisar antes de confirmar.
     *
     * Entradas: propuesta y catálogo. Salida: errores de la fila 0 o ninguno.
     */
    private fun categoryErrors(proposal: AssistantProposal, categories: List<Category>): Map<Int, Set<DraftError>> {
        if (proposal !is AssistantProposal.CreateCategory) return emptyMap()
        return validateCategory(proposal, categories).second.takeIf { it.isNotEmpty() }?.let { mapOf(0 to it) }.orEmpty()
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
        val other = categories.firstOrNull { it.id == OTHER_CATEGORY_ID } ?: categories.firstOrNull { normalize(it.name) in OTHER_CATEGORY_NAMES }
        val draft = MovementDraft(
            type = type,
            amountText = formatMinorForInput(amount, ASSISTANT_CURRENCY),
            dateText = TransactionDateCodec.format(today()),
            categoryId = other?.id,
            description = adjustmentNote,
        )
        return AssistantProposal.CreateMovements(listOf(draft), BalanceAdjustment(current, target, request.targetText))
    }

    /** Busca y ordena movimientos guardados que encajan con la descripción del usuario. */
    private suspend fun candidates(query: MovementQuery, categories: List<Category>): List<Transaction> =
        MovementMatcher.rank(inSearchWindow(query), query, categories, clock.zone, ASSISTANT_CURRENCY)

    /** Todos los movimientos guardados que cumplen exactamente los criterios dados. */
    private suspend fun allMatching(query: MovementQuery, categories: List<Category>): List<Transaction> =
        MovementMatcher.all(inSearchWindow(query), query, categories, clock.zone, ASSISTANT_CURRENCY)

    /**
     * Lee los movimientos de la ventana de búsqueda que corresponde a la petición.
     *
     * Entrada: criterios del usuario. Salida: hasta [SEARCH_LIMIT] movimientos entre el primer
     * instante del primer día y el último milisegundo del último día, en la zona del reloj.
     */
    private suspend fun inSearchWindow(query: MovementQuery): List<Transaction> {
        val window = MovementMatcher.searchWindow(query, today())
        val from = window.start.atStartOfDay(clock.zone).toInstant()
        val to = window.endInclusive.plusDays(1).atStartOfDay(clock.zone).toInstant().minusMillis(1)
        return transactions.findBetween(from, to, SEARCH_LIMIT)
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
            is AssistantProposal.DeleteMovement -> when {
                proposal.candidates.none { it.id == id } -> proposal
                // Varios: cada toque marca o desmarca; uno: se elige ese.
                proposal.multiple -> proposal.copy(selectedIds = if (id in proposal.selectedIds) proposal.selectedIds - id else proposal.selectedIds + id)
                else -> proposal.copy(selectedIds = setOf(id))
            }
            is AssistantProposal.DeleteMonthly -> if (proposal.candidates.any { it.id == id }) proposal.copy(selectedId = id) else proposal
            is AssistantProposal.RemoveLimit -> if (proposal.candidates.any { it.id == id }) proposal.copy(selectedId = id) else proposal
            is AssistantProposal.DeleteCategory -> if (proposal.candidates.any { it.id == id }) proposal.copy(selectedId = id) else proposal
            else -> proposal
        }
    }

    /**
     * Cambia el nombre o el emoji de la categoría propuesta antes de crearla.
     *
     * Efectos: actualiza la tarjeta y vuelve a comprobarla para que un nombre repetido se vea al escribirlo.
     */
    fun updateCategory(name: String, emoji: String) {
        updateProposal { proposal -> if (proposal is AssistantProposal.CreateCategory) proposal.copy(name = name, emoji = emoji) else proposal }
        _uiState.update { state -> state.copy(draftErrors = state.proposal?.let { categoryErrors(it, state.categories) }.orEmpty()) }
    }

    /**
     * Cambia la categoría o el importe del límite propuesto.
     *
     * Efectos: actualiza la tarjeta, con el límite que ya tenía la categoría elegida.
     */
    fun updateLimit(categoryId: String?, amountText: String) {
        val categories = _uiState.value.categories
        updateProposal { proposal ->
            if (proposal !is AssistantProposal.SetLimit) proposal else proposal.copy(
                categoryId = categoryId, amountText = amountText, previous = categories.firstOrNull { it.id == categoryId }?.monthlyLimit,
                amountNeedsReview = proposal.amountNeedsReview && amountText == proposal.amountText,
            )
        }
        memory.talkedAboutLimit(categoryId)
    }

    /** Elige si al borrar un mensual se borran también los movimientos que ya creó. */
    fun updateDeleteMovements(delete: Boolean) = updateProposal { proposal ->
        if (proposal is AssistantProposal.DeleteMonthly) proposal.copy(deleteMovements = delete) else proposal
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
                    is AssistantProposal.DeleteMonthly -> confirmDeleteMonthly(proposal)
                    is AssistantProposal.CreateCategory -> confirmCreateCategory(proposal)
                    is AssistantProposal.DeleteCategory -> confirmDeleteCategory(proposal)
                    is AssistantProposal.SetLimit -> confirmSetLimit(proposal)
                    is AssistantProposal.RemoveLimit -> confirmRemoveLimit(proposal)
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
        memory.talkedAboutCard(proposal.drafts.takeIf { proposal.adjustment == null }.orEmpty(), saved = true)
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
            startDate = start, description = description, categoryId = draft.categoryId, active = true, type = draft.type,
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
        // 3. Una cuota mensual tiene el tipo de su regla: si cambia, deja de ser cuota.
        val keepsRecurrence = type == original.type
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

    /**
     * Borra la regla mensual elegida y, si se marcó, los movimientos que ya creó.
     *
     * Efectos: escritura atómica; no se puede deshacer, por eso la tarjeta lo pide confirmar.
     */
    private suspend fun confirmDeleteMonthly(proposal: AssistantProposal.DeleteMonthly) {
        val id = proposal.selectedId ?: return
        recurring.delete(id, proposal.deleteMovements)
        finish(AssistantNote.MONTHLY_DELETED, 1, null)
    }

    /**
     * Borra los movimientos marcados de una vez y permite deshacerlo.
     *
     * Efectos: todos o ninguno; deshacer los vuelve a insertar tal cual.
     */
    private suspend fun confirmDelete(proposal: AssistantProposal.DeleteMovement) {
        val originals = proposal.candidates.filter { it.id in proposal.selectedIds }
        if (originals.isEmpty()) return
        transactions.deleteAll(originals.map { it.id })
        finish(AssistantNote.DELETED, originals.size, UndoAction.Reinsert(originals))
    }

    /**
     * Crea la categoría propuesta si pasa las mismas reglas que la pantalla de categorías.
     *
     * Pasos: 1) valida nombre, emoji y que el nombre no exista ya; 2) con errores, los muestra y no
     * escribe; 3) guarda y permite deshacer.
     */
    private suspend fun confirmCreateCategory(proposal: AssistantProposal.CreateCategory) {
        // 1-2. Un duplicado fallaría en Room: se detecta antes con la misma normalización.
        val (category, errors) = validateCategory(proposal, _uiState.value.categories)
        if (category == null) {
            _uiState.update { it.copy(draftErrors = mapOf(0 to errors)) }
            return
        }
        // 3. Deshacer la quita; si ya se usó, sus movimientos quedan sin categoría.
        categoryRepository.add(category)
        finish(AssistantNote.CATEGORY_SAVED, 1, UndoAction.RemoveCategory(category.id))
    }

    /**
     * Valida una categoría propuesta.
     *
     * Entradas: propuesta y catálogo actual. Salida: categoría lista para guardar o errores.
     */
    private fun validateCategory(proposal: AssistantProposal.CreateCategory, categories: List<Category>): Pair<Category?, Set<DraftError>> {
        val name = proposal.name.trim()
        val emoji = proposal.emoji.trim()
        val errors = buildSet {
            if (name.isEmpty() || name.length > MAX_CATEGORY_NAME_LENGTH) add(DraftError.CATEGORY_NAME)
            else if (categories.any { normalizeCategoryName(it.name) == normalizeCategoryName(name) }) add(DraftError.CATEGORY_DUPLICATE)
            if (emoji.isEmpty() || emoji.codePointCount(0, emoji.length) > MAX_CATEGORY_EMOJI_CODE_POINTS) add(DraftError.CATEGORY_EMOJI)
        }
        return if (errors.isEmpty()) Category(idFactory(), name, emoji, isDefault = false) to errors else null to errors
    }

    /**
     * Borra la categoría elegida; sus movimientos y mensuales quedan sin categoría.
     *
     * Efectos: escritura atómica en el repositorio; no se puede deshacer porque no se recuerda qué
     * movimientos la usaban, por eso la tarjeta lo avisa antes.
     */
    private suspend fun confirmDeleteCategory(proposal: AssistantProposal.DeleteCategory) {
        val id = proposal.selectedId ?: return
        categoryRepository.delete(id)
        finish(AssistantNote.CATEGORY_DELETED, 1, null)
    }

    /**
     * Guarda el límite mensual de la categoría elegida.
     *
     * Pasos: 1) importe con las reglas de Luma y categoría obligatoria; 2) con errores, los muestra y no
     * escribe; 3) cambia solo el límite de la categoría actual y permite volver al que tenía.
     */
    private suspend fun confirmSetLimit(proposal: AssistantProposal.SetLimit) {
        // 1. La categoría se relee del catálogo: pudo cambiar o borrarse con la tarjeta abierta.
        val category = _uiState.value.categories.firstOrNull { it.id == proposal.categoryId }
        val limit = (MoneyInputParser.parse(proposal.amountText, ASSISTANT_CURRENCY) as? AmountParseResult.Valid)?.money
        // 2. Sin una de las dos cosas no hay límite que guardar.
        if (category == null || limit == null) {
            val errors = setOfNotNull(DraftError.CATEGORY_MISSING.takeIf { category == null }, DraftError.AMOUNT.takeIf { limit == null })
            _uiState.update { it.copy(draftErrors = mapOf(0 to errors)) }
            return
        }
        // 3. Los movimientos no cambian.
        categoryRepository.update(category.copy(monthlyLimit = limit))
        finish(AssistantNote.LIMIT_SAVED, 1, UndoAction.RestoreLimit(category.id, category.monthlyLimit))
        memory.talkedAboutLimit(category.id)
    }

    /** Quita el límite de la categoría elegida, sin tocar sus movimientos, y permite deshacerlo. */
    private suspend fun confirmRemoveLimit(proposal: AssistantProposal.RemoveLimit) {
        val category = _uiState.value.categories.firstOrNull { it.id == proposal.selectedId } ?: return
        categoryRepository.update(category.copy(monthlyLimit = null))
        finish(AssistantNote.LIMIT_REMOVED, 1, UndoAction.RestoreLimit(category.id, category.monthlyLimit))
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
        memory.talkedAboutCard(emptyList(), saved = false)
        _uiState.update { state -> state.copy(entries = state.entries.map { if (it.id == entryId) it.copy(canUndo = false) else it }) }
        viewModelScope.launch {
            try {
                when (action) {
                    is UndoAction.RemoveCreated -> action.ids.forEach { transactions.delete(it) }
                    is UndoAction.Restore -> transactions.update(action.original)
                    is UndoAction.Reinsert -> transactions.addAll(action.originals)
                    is UndoAction.RemoveCategory -> categoryRepository.delete(action.id)
                    // Solo vuelve el límite: un nombre cambiado después se conserva.
                    is UndoAction.RestoreLimit -> _uiState.value.categories.firstOrNull { it.id == action.categoryId }
                        ?.let { categoryRepository.update(it.copy(monthlyLimit = action.limit)) }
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

    /** Añade al chat una frase fija del asistente. */
    private fun addNote(note: AssistantNote) = addAssistant(ChatEntry(newId(), ChatRole.ASSISTANT, note = note))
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
            adjustmentNote: String,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AssistantViewModel(transactions, recurring, categories, model, adjustmentNote) }
        }
    }
}
