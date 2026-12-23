package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.time.LocalDate

/** Qué hacer con un mensaje una vez leído lo que se dijo antes. */
sealed interface NextStep {
    /** Continúa la pregunta anterior: se responde sin el modelo. */
    data class Answer(val question: MovementQuestion) : NextStep

    /** Se entiende sin el modelo gracias al mensaje anterior; [context] es el texto con los importes que ya se dijeron. */
    data class Propose(val request: ParsedRequest, val context: String) : NextStep

    /** Hay que consultar al modelo con [text], que puede incluir el mensaje al que completa. */
    data class AskModel(val text: String) : NextStep
}

/**
 * Lo poco que Luma recuerda entre un mensaje y el siguiente.
 *
 * Cada petición empieza un tema nuevo para el modelo, así que él no sabe a qué se refiere «súbelo a 300»
 * o «20 euros». Solo dura un mensaje, vive en memoria y no se guarda ni se registra.
 */
class ConversationMemory {
    /** Mensaje al que le faltaba el importe; se completa si el usuario contesta solo con él. */
    private var waitingForAmount: String? = null

    /** Categoría del límite del que se acaba de hablar, para entender «súbelo a 300». */
    private var limitCategoryId: String? = null

    /** Movimiento de la última tarjeta y si ya se guardó. */
    private var card: RecentCard? = null

    private data class RecentCard(val draft: MovementDraft, val saved: Boolean)

    /**
     * Decide qué hacer con un mensaje nuevo y olvida lo anterior.
     *
     * Entradas: texto, pregunta que se acaba de responder (si fue lo último), categorías y hoy.
     * Salida: respuesta o petición ya resueltas, o el texto para el modelo.
     * Pasos: 1) «¿y en octubre?» continúa la pregunta; 2) «súbelo a 300» cambia el límite; 3) «no, eran 15»
     * corrige la última tarjeta; 4) «20 euros» completa el mensaje al que le faltaba el importe.
     */
    fun next(text: String, previousQuestion: MovementQuestion?, categories: List<Category>, today: LocalDate): NextStep {
        val limitCategory = limitCategoryId.also { limitCategoryId = null }
        val incomplete = waitingForAmount.also { waitingForAmount = null }
        val recent = card.also { card = null }
        // 1-3. Sin el modelo.
        previousQuestion?.let { QuestionResolver.followUp(text, it, categories, today) }?.let { return NextStep.Answer(it) }
        limitCategory?.let { LimitFollowUp.find(text, it) }?.let { return NextStep.Propose(it, text) }
        recent?.let { cardFollowUp(text, it, categories, today) }?.let { return NextStep.Propose(it, "$text, ${recent.draft.amountText}") }
        // 4. Solo si no nombra otra cosa que apuntar.
        return NextStep.AskModel(if (incomplete != null && isOnlyAmount(text, today)) "$incomplete, $text" else text)
    }

    /**
     * Recuerda lo que queda pendiente tras consultar al modelo.
     *
     * Entradas: texto enviado, lo que se ha entendido, respuesta del modelo y hoy. Salida: `true` si el
     * modelo ha hecho una pregunta válida y su tema debe seguir abierto para la respuesta del usuario.
     */
    fun remember(request: String, understood: Interpretation, reply: ModelReply, today: LocalDate): Boolean {
        val question = (reply as? ModelReply.Text)?.text
        val keepsTopic = understood.requests.isEmpty() && !understood.missingAmount && !question.isNullOrBlank() && !inventsFigures(question, request)
        if (understood.missingAmount || (keepsTopic && UserMessage(request, today, emptyList()).amounts.isEmpty())) waitingForAmount = request
        return keepsTopic
    }

    /** Anota de qué límite se acaba de hablar; `null` si no se sabe la categoría. */
    fun talkedAboutLimit(categoryId: String?) {
        limitCategoryId = categoryId
    }

    /**
     * Anota la tarjeta de movimientos nuevos que está a la vista o que se acaba de guardar.
     *
     * Entradas: sus borradores (vacío para olvidarla) y si ya se guardaron. Con varios no se sabría a cuál se
     * refiere «no, eran 15», así que solo cuenta si hay uno.
     */
    fun talkedAboutCard(drafts: List<MovementDraft>, saved: Boolean) {
        card = drafts.singleOrNull()?.let { RecentCard(it, saved) }
    }

    /**
     * Interpreta un mensaje como corrección o repetición del movimiento de la última tarjeta.
     *
     * Entradas: texto, tarjeta, categorías y hoy. Salida: tarjeta corregida, edición si ya se guardó, o `null` si el
     * mensaje nombra otra cosa o no dice qué cambia. Pasos: 1) «y otro igual ayer» repite el movimiento, junto
     * al que siga sin guardar; 2) «ponlo en ocio» cambia la categoría; 3) un importe o una fecha a solas
     * sustituyen a los de la tarjeta.
     */
    private fun cardFollowUp(text: String, recent: RecentCard, categories: List<Category>, today: LocalDate): ParsedRequest? {
        val clean = normalize(text)
        val again = AGAIN.find(clean)
        val rest = clean.substring(again?.range?.last?.plus(1) ?: CORRECTION.find(clean)?.range?.last?.plus(1) ?: 0)
        val said = UserMessage(rest, today, emptyList())
        // 2. Solo si no dice nada más que la categoría.
        val category = MOVE_TO.matchEntire(rest)?.groupValues?.get(1)?.let { name -> categories.firstOrNull { normalize(it.name) == name } }
        if (category != null) return changed(recent, MovementChanges(changeCategory = true, categoryId = category.id))
        if (said.nameIn() != null || said.amounts.size > 1 || said.dates.size > 1 || said.widerPeriod) return null
        val amount = said.amounts.singleOrNull()?.text
        val date = said.dates.singleOrNull()?.date?.let(TransactionDateCodec::format)
        val draft = recent.draft
        // 1. Sin fecha, la repetición es de hoy.
        if (again != null) {
            val copy = draft.copy(amountText = amount ?: draft.amountText, dateText = date ?: TransactionDateCodec.format(today))
            return create(listOfNotNull(draft.takeIf { !recent.saved }, copy))
        }
        // 3. «Y 15» añade algo que no se sabe qué es.
        if ((amount == null && date == null) || clean.startsWith("y ")) return null
        return changed(recent, MovementChanges(amountText = amount, dateText = date))
    }

    /** La tarjeta con los cambios puestos o, si ya se guardó, la edición de ese movimiento. */
    private fun changed(recent: RecentCard, changes: MovementChanges): ParsedRequest {
        val draft = recent.draft
        if (recent.saved) return ParsedRequest.Edit(MovementQuery(draft.description.ifEmpty { null }, draft.dateText, draft.amountText, draft.type), changes)
        return create(listOf(draft.copy(
            amountText = changes.amountText ?: draft.amountText, dateText = changes.dateText ?: draft.dateText,
            categoryId = if (changes.changeCategory) changes.categoryId else draft.categoryId,
        )))
    }

    /** Petición con estos movimientos nuevos. */
    private fun create(drafts: List<MovementDraft>) = ParsedRequest.Ready(AssistantProposal.CreateMovements(drafts))

    /** Indica si el mensaje es solo un importe («20», «fueron 12,50 euros»), sin nada más que apuntar. */
    private fun isOnlyAmount(text: String, today: LocalDate): Boolean =
        UserMessage(text, today, emptyList()).let { it.amounts.size == 1 && it.nameIn() == null }

    /**
     * Detecta una frase del modelo con cifras que el usuario no ha escrito.
     *
     * El modelo no ve los movimientos: un importe suyo en una respuesta libre siempre es inventado.
     */
    private fun inventsFigures(reply: String, userText: String): Boolean {
        val said = FIGURES.findAll(userText).map { it.value }.toSet()
        return FIGURES.findAll(reply).any { it.value !in said }
    }

    private companion object {
        val FIGURES = Regex("""\d+""")

        /** «Y otro igual», «lo mismo»: repite el último movimiento. */
        val AGAIN = Regex("""^(?:y )?(?:otr[oa] (?:igual|mas)|(?:lo|el|la) mism[oa])\b""")

        /** Con lo que se empieza una corrección, sin decir nada de ella. */
        val CORRECTION = Regex("""^(?:(?:no|mejor|pues|vale|ahora|perdon|perdona|digo|quiero decir|espera|bueno|eso)\b[, ]*)+""")

        /** «Ponlo en ocio», «es salud». */
        val MOVE_TO = Regex("""(?:(?:pon|met|cambi|pas)\p{L}*l[oa] (?:en|a)|es|era|en) (?:la categoria )?(?:de )?([\p{L}\p{N} ]+?)[.! ]*""")
    }
}
