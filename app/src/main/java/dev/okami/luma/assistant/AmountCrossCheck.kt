package dev.okami.luma.assistant

import java.math.BigDecimal

/**
 * Comprobación determinista de importes: el modelo debe copiar las cantidades, no inventarlas.
 *
 * Si el usuario escribió su mensaje, cada importe propuesto debería aparecer como número en él.
 * Los que no aparecen (por un error del modelo o porque se dijeron con letras) se marcan para
 * que el usuario los revise; nunca se corrigen solos.
 */
object AmountCrossCheck {
    private val numberPattern = Regex("""\d+(?:[.,]\d+)*""")

    /**
     * Extrae las cantidades escritas en un mensaje.
     *
     * Entradas: texto del usuario e idioma. Salida: valores exactos sin ceros sobrantes.
     * Pasos: 1) busca grupos de cifras con separadores; 2) cada uno se interpreta con las mismas
     * reglas que los importes del modelo (miles con tres cifras, coma o punto decimal); 3) añade los
     * escritos con letras («veinte euros»).
     */
    fun mentionedAmounts(text: String, language: AssistantLanguage): Set<BigDecimal> =
        numberPattern.findAll(text).mapNotNull { match -> toDecimal(match.value) }.toSet() +
            language.amounts.find(language.clean(text)).mapNotNull { toDecimal(it.text) }

    /**
     * Indica si un importe propuesto no aparece en el mensaje.
     *
     * Entradas: importe en texto editable y cantidades del mensaje. Salida: `true` si hay que revisarlo.
     */
    fun needsReview(amountText: String, mentioned: Set<BigDecimal>): Boolean {
        val value = toDecimal(amountText) ?: return amountText.isNotBlank()
        return mentioned.none { it.compareTo(value) == 0 }
    }

    /**
     * Marca los borradores cuyo importe no está en el mensaje escrito.
     *
     * Entradas: propuesta, texto del usuario e idioma. Salida: la misma propuesta con las marcas puestas.
     * En un ajuste de saldo se comprueba el saldo real en lugar de la diferencia calculada.
     */
    fun mark(proposal: AssistantProposal, userText: String, language: AssistantLanguage): AssistantProposal {
        val mentioned = mentionedAmounts(userText, language)
        val check = { draft: MovementDraft -> draft.copy(amountNeedsReview = needsReview(draft.amountText, mentioned)) }
        return when (proposal) {
            // Un ajuste lleva una diferencia calculada por Luma: lo que debe haber dicho el usuario es el saldo real.
            is AssistantProposal.CreateMovements -> proposal.adjustment?.let { adjustment ->
                val unsaid = needsReview(adjustment.targetText, mentioned)
                proposal.copy(drafts = proposal.drafts.map { it.copy(amountNeedsReview = unsaid) })
            } ?: proposal.copy(drafts = proposal.drafts.map(check))
            is AssistantProposal.CreateMonthly -> proposal.copy(draft = check(proposal.draft))
            is AssistantProposal.SetLimit -> proposal.copy(amountNeedsReview = needsReview(proposal.amountText, mentioned))
            else -> proposal
        }
    }

    /** Convierte texto numérico al valor exacto usando la normalización de importes del parser. */
    private fun toDecimal(text: String): BigDecimal? =
        ToolCallParser.normalizeAmount(text)?.replace(',', '.')?.toBigDecimalOrNull()?.stripTrailingZeros()
}
