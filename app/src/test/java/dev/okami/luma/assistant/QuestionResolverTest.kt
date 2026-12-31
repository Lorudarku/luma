package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Luma decide qué se mira y calcula las cifras; el modelo solo aporta palabras. */
class QuestionResolverTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val categories = listOf(
        Category("food", "Alimentación", "🍎", true), Category("out", "Comer fuera", "🍽️", true),
        Category("fuel", "Combustible", "⛽", true),
    )
    private val movements = listOf(
        movement("1", 1250, "Mercadona", "food"),
        movement("2", 300, "Café con leche", "out", day = 12),
        movement("3", 4500, null, "fuel", day = 10),
        movement("4", 180000, "Nómina", null, TransactionType.INCOME, day = 1),
    )

    /** Una categoría dicha por el usuario acota aunque el modelo la olvide. */
    @Test fun `category comes from the model or from the sentence`() {
        assertEquals("out", ask("gastado", category = "comer fuera", said = "¿cuánto en comer fuera?").categoryId)
        assertEquals("out", ask("gastado", text = "comer fuera", said = "¿cuánto en comer fuera?").categoryId)
        assertEquals("out", ask("gastado", said = "¿cuánto gasté en comer fuera?").categoryId)
        assertNull(ask("gastado", category = "comer fuera", said = "¿cuánto en comer fuera?").text)
    }

    /** «¿Cuánto me queda para alimentación?» pregunta por el límite del mes; sin límite se dice lo gastado. */
    @Test fun `limits are answered with this month`() {
        assertEquals(QuestionMetric.LIMIT to "food", ask("sobrante", said = "¿Cuánto me queda para alimentación?").let { it.metric to it.categoryId })
        assertEquals(QuestionMetric.LIMIT to null, ask("gastado", said = "¿Qué límites tengo?").let { it.metric to it.categoryId })
        assertEquals(QuestionMetric.LEFT_OVER, ask("sobrante", said = "¿Cuánto me queda este mes?").metric)
        val limited = categories.map { if (it.id == "food") it.copy(monthlyLimit = Money(1000, "EUR")) else it }
        val answer = AssistantLanguage.SPANISH.questions.answer(ask("limite", said = "¿Qué límites tengo?"), movements, limited, ZoneOffset.UTC)
        assertEquals(listOf(1250L to -250L), answer.limits.map { it.spent to it.remaining })
        val none = AssistantLanguage.SPANISH.questions.answer(ask("limite", said = "¿límite de alimentación?"), movements, categories, ZoneOffset.UTC)
        assertTrue(none.limits.isEmpty())
        assertEquals("Alimentación", none.categoryName)
    }

    /** «Mercadona» manda sobre la categoría que deduzca el modelo, que podría dejar fuera movimientos. */
    @Test fun `searched words win over a category the user did not name`() {
        val question = ask("gastado", category = "Alimentación", text = "Mercadona", said = "¿cuánto en Mercadona?")
        assertEquals(null to "mercadona", question.categoryId to question.text)
        assertEquals("mercadona", ask("por_categoria", category = "Alimentación", said = "Dime lo que gasté en Mercadona").text)
        val both = ask("gastado", category = "Alimentación", text = "Mercadona", said = "¿cuánto de alimentación en Mercadona?")
        assertEquals("food" to "mercadona", both.categoryId to both.text)
        assertEquals("cafe", ask("gastado", category = "café", said = "¿cuánto en café?").text)
    }

    /** Los despistes habituales del modelo se corrigen con lo que escribió el usuario. */
    @Test fun `sentence repairs what the model forgot`() {
        assertEquals("mercadona", ask("gastado", said = "Dime lo que gasté en Mercadona el mes pasado").text)
        assertEquals("super", ask("gastado", said = "¿cuánto me dejé en el súper en noviembre?").text)
        listOf("¿cuánto gasté en noviembre?", "¿cuánto llevo en total?", "¿cuánto gasté en los últimos 7 días?").forEach {
            assertNull(it, ask("gastado", said = it).text)
        }
        assertEquals(QuestionMetric.BY_CATEGORY, ask("mayor_gasto", said = "¿En qué he gastado más este mes?").metric)
        assertEquals(QuestionMetric.BY_CATEGORY, ask("mayor_gasto", said = "¿en qué gasto más?").metric)
        assertEquals(QuestionMetric.LARGEST, ask("mayor_gasto", said = "¿cuál fue mi mayor gasto?").metric)
        assertEquals(QuestionMetric.SPENT, ask("por_categoria", category = "Comer fuera", said = "¿cuánto gasté en comer fuera?").metric)
    }

    /** Las palabras del periodo no se buscan en las notas y sin periodo se avisa. */
    @Test fun `period words are not searched`() {
        val question = ask("gastado", text = "gastos de noviembre", said = "¿cuánto gasté en noviembre?")
        assertNull(question.text)
        assertFalse(question.periodAssumed)
        assertTrue(ask("gastado", said = "¿cuánto he gastado?").periodAssumed)
        assertNull(ask("ultimo", text = "gasolina", said = "¿cuándo eché gasolina?").period.start)
    }

    /** Totales exactos por tipo, categoría y nota, con plurales y sin acentos. */
    @Test fun `totals are exact`() {
        assertEquals(listOf(CurrencyAmount("EUR", 6050)), answer(ask("gastado", said = "¿cuánto?")).amounts)
        assertEquals(listOf(CurrencyAmount("EUR", 180000)), answer(ask("ingresado", said = "¿cuánto entró?")).amounts)
        assertEquals(listOf(CurrencyAmount("EUR", 173950)), answer(ask("sobrante", said = "¿cuánto sobró?")).amounts)
        val coffee = answer(ask("gastado", text = "cafés", said = "¿cuánto en cafés?"))
        assertEquals(1 to listOf(CurrencyAmount("EUR", 300)), coffee.count to coffee.amounts)
    }

    /** «Gasolina» no está en ninguna nota: vale la categoría que dedujo el modelo. */
    @Test fun `deduced category is used when no note matches`() {
        val fuel = answer(ask("gastado", category = "Combustible", said = "¿cuánto en gasolina?"))
        assertEquals(Triple("Combustible", 4500L, null), Triple(fuel.categoryName, fuel.amounts.single().amountMinor, fuel.question.text))
        // Sin ayuda del modelo, las palabras equivalentes a una categoría de serie también valen.
        val builtIn = listOf(Category("default-fuel", "Combustible", "⛽", true))
        val refuel = movement("8", 5800, "Repostaje", "default-fuel")
        val question = AssistantLanguage.SPANISH.questions.resolve(ParsedRequest.Ask(null, null, "gasolina"), "¿cuánto en gasolina?", builtIn, today)
        assertEquals(5800L, AssistantLanguage.SPANISH.questions.answer(question, listOf(refuel), builtIn, ZoneOffset.UTC).amounts.single().amountMinor)
    }

    /** El dato lo dice la frase aunque el modelo pida otro o uno que no existe. */
    @Test fun `sentence decides the metric`() {
        mapOf(
            "¿Cuánto he gastado este mes?" to QuestionMetric.SPENT, "¿Cuánto dinero tengo ahora?" to QuestionMetric.BALANCE_NOW,
            "¿Cuánto me queda?" to QuestionMetric.BALANCE_NOW, "¿Cuánto me queda este mes?" to QuestionMetric.LEFT_OVER,
            "¿Cuánto me ha sobrado en noviembre?" to QuestionMetric.LEFT_OVER, "¿Cuánto me ingresaron en octubre?" to QuestionMetric.RECEIVED,
            "¿Cuál fue mi mayor gasto?" to QuestionMetric.LARGEST, "¿Cuándo eché gasolina?" to QuestionMetric.LATEST,
            "¿Cuánto tengo gastado en ocio?" to QuestionMetric.SPENT, "¿Cuánto me cobraron en el bar?" to QuestionMetric.SPENT,
        ).forEach { (text, metric) ->
            assertEquals(text, metric, ask("inventado", said = text).metric)
            assertTrue(text, AssistantLanguage.SPANISH.questions.isQuestion(text))
        }
        listOf("gasté 12 en el bar", "tengo 500 euros", "borra todos los gastos de hoy", "¿qué tiempo hará mañana?", "¿cuánto es 2 más 2?")
            .forEach { assertFalse(it, AssistantLanguage.SPANISH.questions.isQuestion(it)) }
    }

    /** Sin coincidencias no hay cifra: un cero parecería un dato. */
    @Test fun `no matches give no amount`() {
        val answer = answer(ask("gastado", text = "cine", said = "¿cuánto en cine?"))
        assertEquals(0 to emptyList<CurrencyAmount>(), answer.count to answer.amounts)
    }

    /** El mayor gasto, el último y el reparto por categoría llevan su detalle. */
    @Test fun `largest latest and categories explain the figure`() {
        assertEquals(4500L, answer(ask("mayor_gasto", said = "¿mayor gasto?")).amounts.single().amountMinor)
        assertEquals("Mercadona", answer(ask("ultimo", said = "¿lo último?")).items.first().label)
        assertEquals(listOf("Combustible", "Alimentación", "Comer fuera"),
            answer(ask("por_categoria", said = "¿en qué gasto más?")).items.map { it.label })
    }

    /** Monedas distintas no se suman y un desbordamiento no se trunca. */
    @Test fun `currencies stay apart and overflow fails`() {
        val dollars = movement("5", 700, "Taxi", null).copy(money = Money(700, "USD"))
        assertEquals(listOf(CurrencyAmount("EUR", 6050), CurrencyAmount("USD", 700)),
            answer(ask("gastado", said = "¿cuánto?"), movements + dollars).amounts)
        val huge = listOf(movement("6", Long.MAX_VALUE, "a", null), movement("7", 1, "b", null))
        assertThrows(ArithmeticException::class.java) { answer(ask("gastado", said = "¿cuánto?"), huge) }
    }

    /** «¿Y en octubre?» cambia el periodo, «¿y en comer fuera?» la categoría y un gasto nuevo no es una pregunta. */
    @Test fun `follow ups reuse the previous question`() {
        val previous = ask("gastado", category = "Alimentación", said = "¿cuánto en alimentación?")
        val october = AssistantLanguage.SPANISH.questions.followUp("¿Y en octubre?", previous, categories, today)
        assertEquals("food" to LocalDate.of(2026, 10, 1), october?.categoryId to october?.period?.start)
        assertFalse(requireNotNull(october).periodAssumed)
        assertEquals("out", AssistantLanguage.SPANISH.questions.followUp("y en comer fuera?", previous, categories, today)?.categoryId)
        listOf("y 10 en taxi", "y 5 de café ayer", "borra eso", "¿y en cine?").forEach {
            assertNull(it, AssistantLanguage.SPANISH.questions.followUp(it, previous, categories, today))
        }
    }

    private fun ask(metric: String, category: String? = null, text: String? = null, said: String): MovementQuestion {
        val arguments = mapOf("dato" to metric, "categoria" to category, "buscar_texto" to text)
        val request = ToolCallParser.parse("consultar", arguments, categories, today) as ParsedRequest.Ask
        return AssistantLanguage.SPANISH.questions.resolve(request, said, categories, today)
    }

    private fun answer(question: MovementQuestion, list: List<Transaction> = movements) =
        AssistantLanguage.SPANISH.questions.answer(question, list, categories, ZoneOffset.UTC)

    private fun movement(id: String, minor: Long, note: String?, category: String?, type: TransactionType = TransactionType.EXPENSE, day: Int = 14) =
        Transaction(id, type, Money(minor, "EUR"), LocalDate.of(2026, 12, day).atTime(12, 0).toInstant(ZoneOffset.UTC), note, category)
}
