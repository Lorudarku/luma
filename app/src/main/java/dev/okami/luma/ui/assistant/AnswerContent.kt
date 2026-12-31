package dev.okami.luma.ui.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.assistant.AnswerItem
import dev.okami.luma.assistant.CurrencyAmount
import dev.okami.luma.assistant.QuestionAnswer
import dev.okami.luma.assistant.QuestionMetric
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.periodLabel
import dev.okami.luma.ui.common.textLocale
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Respuesta a una pregunta: la cifra, qué se ha mirado para obtenerla y algún detalle.
 *
 * Entrada: respuesta calculada por Luma.
 * Pasos: 1) la cifra o el aviso de que no hay movimientos; 2) categoría, palabras, periodo y número
 * de movimientos, para que se note si se entendió otra cosa; 3) el detalle; 4) aviso del periodo
 * cuando lo ha supuesto Luma.
 */
@Composable
fun AnswerContent(answer: QuestionAnswer) {
    if (answer.question.metric == QuestionMetric.LIMIT) return LimitAnswer(answer)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // 1. Lo que se ha preguntado, en la primera línea.
        Text(answerHeadline(answer), style = MaterialTheme.typography.titleMedium)
        // 2. El dinero actual no depende de filtros ni de periodo: no hay nada que aclarar.
        if (answer.question.metric != QuestionMetric.BALANCE_NOW) Text(
            answerScope(answer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 3. Movimientos o categorías que explican la cifra.
        answer.items.forEach { AnswerRow(it) }
        // 4. Sin fecha en la pregunta se mira el mes en curso, y se dice.
        if (answer.question.periodAssumed) Text(
            stringResource(R.string.assistant_answer_assumed_period), modifier = Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Cómo van los límites mensuales, con las mismas frases que Inicio.
 *
 * Entrada: respuesta calculada por Luma. Sin límites, lo dice y enseña lo gastado en la categoría.
 */
@Composable
private fun LimitAnswer(answer: QuestionAnswer) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (answer.limits.isEmpty()) {
            val name = answer.categoryName
            Text(if (name == null) stringResource(R.string.assistant_answer_no_limits) else stringResource(R.string.assistant_answer_no_limit_in, name),
                style = MaterialTheme.typography.titleMedium)
            if (answer.amounts.isNotEmpty()) Text(stringResource(R.string.assistant_answer_month_spent, joined(answer.amounts)), style = MaterialTheme.typography.bodyMedium)
        }
        answer.limits.forEach { status ->
            val currency = status.limit.currencyCode
            Text(when {
                status.remaining > 0 -> stringResource(R.string.limit_left, formatMoneyDisplay(status.remaining, currency), status.category.name)
                status.remaining == 0L -> stringResource(R.string.limit_reached, status.category.name)
                else -> stringResource(R.string.limit_exceeded, formatMoneyDisplay(Math.negateExact(status.remaining), currency), status.category.name)
            }, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.limit_spent, formatMoneyDisplay(status.spent, currency), formatMoneyDisplay(status.limit.amountMinor, currency)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Línea de detalle: emoji y nombre a la izquierda (con su fecha si es un movimiento) e importe a la derecha. */
@Composable
private fun AnswerRow(item: AnswerItem) {
    val name = listOfNotNull(item.emoji, item.label ?: stringResource(R.string.no_category)).joinToString(" ")
    val label = item.date?.let { "$name · ${shortDate(it)}" } ?: name
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(money(item.amount), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Frase principal de la respuesta.
 *
 * Entrada: respuesta. Salida: frase con cada moneda por separado, o el aviso de que no hay nada.
 */
@Composable
private fun answerHeadline(answer: QuestionAnswer): String {
    if (answer.amounts.isEmpty()) return stringResource(R.string.assistant_answer_nothing)
    val amounts = joined(answer.amounts)
    return when (answer.question.metric) {
        QuestionMetric.SPENT -> stringResource(R.string.assistant_answer_spent, amounts)
        QuestionMetric.RECEIVED -> stringResource(R.string.assistant_answer_received, amounts)
        QuestionMetric.BALANCE_NOW -> stringResource(R.string.assistant_answer_balance, amounts)
        QuestionMetric.LARGEST -> stringResource(R.string.assistant_answer_largest, amounts)
        QuestionMetric.LATEST -> stringResource(R.string.assistant_answer_latest, amounts)
        QuestionMetric.BY_CATEGORY -> stringResource(R.string.assistant_answer_by_category, amounts)
        // Los límites tienen su propia respuesta en [LimitAnswer].
        QuestionMetric.LIMIT -> ""
        QuestionMetric.LEFT_OVER -> {
            val single = answer.amounts.singleOrNull()
            when {
                single == null -> stringResource(R.string.assistant_answer_difference, amounts)
                single.amountMinor < 0 -> stringResource(R.string.home_result_negative, money(single.copy(amountMinor = Math.negateExact(single.amountMinor))))
                single.amountMinor == 0L -> stringResource(R.string.home_result_even)
                else -> stringResource(R.string.assistant_answer_left_over, amounts)
            }
        }
    }
}

/** Qué se ha mirado: categoría, palabras buscadas, periodo y número de movimientos. */
@Composable
private fun answerScope(answer: QuestionAnswer): String {
    val question = answer.question
    val period = periodLabel(question.period.start, question.period.end, question.period.scale)
    return listOfNotNull(
        answer.categoryName, question.text?.let { stringResource(R.string.assistant_answer_quoted, it) }, period,
        pluralStringResource(R.plurals.assistant_answer_count, answer.count, answer.count),
    ).joinToString(" · ")
}

/** Fecha corta para que quepa junto al nombre: «5 dic» o, de otro año, «5 dic 2025». */
@Composable
private fun shortDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern(if (date.year == LocalDate.now().year) "d MMM" else "d MMM uuuu", textLocale()))

/** Importe con su moneda. */
private fun money(amount: CurrencyAmount): String = formatMoneyDisplay(amount.amountMinor, amount.currencyCode)

/** Un importe por moneda, sin sumarlos entre sí. */
private fun joined(amounts: List<CurrencyAmount>): String = amounts.joinToString(" + ", transform = ::money)
