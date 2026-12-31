package dev.okami.luma.assistant

import com.google.gson.JsonParser
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Las mismas garantías que en español para quien usa Luma en inglés. Hoy es lunes 14/12/2026. */
class EnglishAssistantTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val english = AssistantLanguage.ENGLISH
    private val categories = listOf(
        Category("default-food", "Food", "🍎", true),
        Category("default-eating-out", "Eating out", "🍽️", true),
        Category("default-leisure", "Leisure", "🎮", true, monthlyLimit = Money(20_000, "EUR")),
        Category("default-home", "Housing", "🏠", true),
        Category("default-fuel", "Fuel", "⛽", true),
        Category("default-other", "Other", "📦", true),
        Category("cats", "Cats", "🐱", false),
    )

    /** Respuesta de un modelo que no ha entendido nada: todo sale de las palabras del usuario. */
    private val lost = ModelReply.ToolCalls(emptyList())

    // ---- Importes ----

    /** Símbolo delante o detrás, miles con coma, letras y céntimos. */
    @Test fun `reads amounts`() {
        mapOf(
            "€12.50 at Tesco" to listOf("12,50"), "£1,249.99 laptop" to listOf("1249,99"), "taxi 8 bucks" to listOf("8"),
            "twenty quid on petrol" to listOf("20"), "a hundred and fifty euros" to listOf("150"), "twelve fifty on sushi" to listOf("12,50"),
            "one thousand two hundred for the sofa" to listOf("1200"), "3 euros and 20 cents" to listOf("3,20"), "50p for a banana" to listOf("0,50"),
            "a tenner on beers" to listOf("10"), "12 euros and 15 on drinks" to listOf("12", "15"), "coffee 1.80 and toast 2.50" to listOf("1,80", "2,50"),
        ).forEach { (text, expected) -> assertEquals(text, expected, amounts(text)) }
    }

    /** Fechas, horas, unidades y nombres con cifras no son dinero. */
    @Test fun `numbers that are not money are ignored`() {
        listOf(
            "on the 3rd", "December 3rd", "3 December 2026", "two days ago", "at 9:30", "at 7pm", "dinner at 9", "25% off", "2 kg", "between 10 and 15 euros",
            "20 or 30 euros", "WD-40", "3/12",
        ).forEach { assertEquals(it, emptyList<String>(), amounts(it)) }
        assertEquals(listOf("9"), amounts("Cinema on the 3rd at 7pm, 2 tickets, 9 euros"))
    }

    /** Cuentas que hace Luma y no el modelo. */
    @Test fun `works out units shares and discounts`() {
        mapOf(
            "Three tickets at 9 euros" to "27", "Two books at 12 euros each" to "24", "Four tickets for the match, 25 each" to "100",
            "Dinner, 60 euros between three of us" to "20", "Split the bill with Ana, 40 in total" to "20", "We split 60 three ways" to "20", "A 40 euro jumper with 25% off" to "30",
            "Six eggs 2.10" to "2,10", "Ten euros and nothing else" to "10",
        ).forEach { (text, expected) -> assertEquals(text, listOf(expected), drafts(refine(text)).map { it.amountText }) }
        assertEquals(listOf("2,10", "1,80"), drafts(refine("Eggs 2.10 and two loaves of bread at 0.90")).map { it.amountText })
    }

    // ---- Fechas y periodos ----

    /** Días concretos, siempre pasados o de hoy. */
    @Test fun `reads days`() {
        mapOf(
            "yesterday" to "2026-12-13", "the day before yesterday" to "2026-12-12", "last night" to "2026-12-13", "this morning" to "2026-12-14",
            "last Friday" to "2026-12-11", "on Monday" to "2026-12-07", "on Sat" to "2026-12-12", "three days ago" to "2026-12-11", "a couple of weeks ago" to "2026-11-30",
            "on the 3rd" to "2026-12-03", "the 20th" to "2026-11-20", "December 3rd" to "2026-12-03", "28 November" to "2026-11-28", "the 28th of last month" to "2026-11-28",
        ).forEach { (text, expected) -> assertEquals(text, expected, english.dates.mentions(english.clean(text), today).singleOrNull()?.date.toString()) }
        listOf("next Friday", "every Monday", "I sat down").forEach { assertTrue(it, english.dates.mentions(english.clean(it), today).isEmpty()) }
    }

    /** Los periodos de una pregunta los calcula Luma. */
    @Test fun `reads periods`() {
        mapOf(
            "How much did I spend today?" to ("2026-12-14" to "2026-12-14"), "last week" to ("2026-12-07" to "2026-12-13"),
            "last month" to ("2026-11-01" to "2026-11-30"), "this year" to ("2026-01-01" to "2026-12-31"), "in November" to ("2026-11-01" to "2026-11-30"),
            "in May" to ("2026-05-01" to "2026-05-31"), "in February 2024" to ("2024-02-01" to "2024-02-29"), "last weekend" to ("2026-12-12" to "2026-12-13"),
            "from January to March" to ("2026-01-01" to "2026-03-31"), "between November 3rd and 10th" to ("2026-11-03" to "2026-11-10"),
            "since October" to ("2026-10-01" to "2026-12-14"), "in the last 30 days" to ("2026-11-15" to "2026-12-14"), "the last three months" to ("2026-09-15" to "2026-12-14"),
        ).forEach { (text, expected) ->
            assertEquals(text, expected, english.periods.find(text, today).let { it?.start.toString() to it?.end.toString() })
        }
        assertEquals(QuestionPeriod(null, today), english.periods.find("How much have I spent in total?", today))
        listOf("I may buy it", "my biggest expense").forEach { assertNull(it, english.periods.find(it, today)) }
    }

    // ---- Movimientos ----

    /** Quién paga a quién lo dicen las palabras, aunque el modelo se equivoque. */
    @Test fun `tells income from expenses`() {
        val opposite = { type: String -> call("add_transactions", "transactions" to listOf(mapOf("type" to type, "amount" to "20", "category" to "Other"))) }
        listOf("I got paid 20", "My boss paid me 20", "Got 20 from my aunt", "Got 20 back from Zara", "Sold the bike for 20", "Tom paid me back the 20 I lent him", "Refund of 20 euros",
            "Got my deposit back, 20", "The client paid the invoice, 20", "20 income from tutoring", "Jake venmoed me 20")
            .forEach { assertEquals(it, TransactionType.INCOME, drafts(refine(it, opposite("expense"))).single().type) }
        listOf("I paid 20 to the plumber", "I gave my mum 20", "I lent Tom 20", "The dentist charged me 20", "Lunch 20", "I paid my cleaner's wages, 20",
            "I just got back from the shop, 20", "Income tax 20", "Paid Marta the 20 I owed her")
            .forEach { assertEquals(it, TransactionType.EXPENSE, drafts(refine(it, opposite("income"))).single().type) }
    }

    /** Cada importe lleva su nota, su fecha y su categoría. */
    @Test fun `each amount keeps its own details`() {
        val drafts = drafts(refine("Yesterday 20 on groceries, today 15 on petrol"))
        assertEquals(listOf("13/12/2026" to "default-food", "14/12/2026" to "default-fuel"), drafts.map { it.dateText to it.categoryId })
        assertEquals(listOf("Groceries", "Petrol"), drafts.map { it.description })
    }

    /** Lo que no ha pasado, lo de otros y los precios no se apuntan. */
    @Test fun `does not record what is not the user's movement`() {
        val eager = call("add_transactions", "transactions" to listOf(mapOf("type" to "expense", "amount" to "20", "category" to "Other")))
        listOf(
            "I almost bought a hat for 20", "I didn't buy the 20 euro hat", "I'm going to buy a hat for 20", "My sister spent 20 on a hat", "My neighbour pays 20",
            "Tom owes me 20", "They offered me 20 for the bike", "Petrol has gone up to 20", "I'll pay 20 on Friday", "If I buy it for 20 I'll be broke", "I should save 20",
            "Can I afford a 20 euro hat?", "Remind me to pay 20", "I have 20 books",
            "My landlord raised the rent to 20", "My mum bought me a hat, 20", "Ana paid for lunch, 20",
        ).forEach { assertTrue(it, refine(it, eager).requests.isEmpty()) }
        listOf("Can you add 20 for a hat?", "They asked me for 20 and I paid it", "Paid 20 on Friday", "If I remember right, lunch was 20")
            .forEach { assertEquals(it, listOf("20"), drafts(refine(it, eager)).map { draft -> draft.amountText }) }
    }

    /** Mensuales con su día, también con ordinales. */
    @Test fun `reads monthly payments`() {
        val monthly = { text: String -> ((refine(text).requests.single() as ParsedRequest.Ready).proposal as AssistantProposal.CreateMonthly) }
        assertEquals(5 to "13,99", monthly("Netflix 13.99 every month on the 5th").let { it.dayOfMonth to it.draft.amountText })
        assertEquals(1, monthly("My rent is 700 a month, paid on the first").dayOfMonth)
        assertEquals(1, monthly("Rent 750 every 1st").dayOfMonth)
        listOf("I get paid 1800 every month on the 28th", "Every month I get 1,800").forEach { assertEquals(it, TransactionType.INCOME, monthly(it).draft.type) }
    }

    /** Sin importe se pregunta; una duda entre dos, también. */
    @Test fun `missing amount is asked for`() {
        val invented = call("add_transactions", "transactions" to listOf(mapOf("type" to "expense", "amount" to "20", "category" to "Food")))
        listOf("Add the groceries", "Lunch was 10 or 12 euros").forEach { text ->
            assertTrue(text, refine(text, invented).let { it.missingAmount && it.requests.isEmpty() })
        }
    }

    // ---- Borrar, corregir y límites ----

    /** Nada se borra si no se pide, y un borrado no abarca más de lo dicho. */
    @Test fun `deletions need the user's words`() {
        val everything = call("delete_transaction", "all" to true)
        assertTrue(refine("I cancelled Netflix", everything).requests.isEmpty())
        assertTrue(refine("Delete everything", everything).requests.isEmpty())
        assertEquals(ParsedRequest.Delete(MovementQuery("taxi", null, null, null)), refine("Delete the taxi", everything).requests.single())
        assertEquals(
            ParsedRequest.Delete(MovementQuery(null, "14/12/2026", null, TransactionType.EXPENSE), all = true),
            refine("Delete all of today's expenses").requests.single(),
        )
        assertEquals(ParsedRequest.Delete(MovementQuery("coffee", null, null, null), all = true), refine("Delete all the coffees").requests.single())
        assertTrue(refine("Cancel my gym membership").requests.single() is ParsedRequest.DeleteMonthly)
    }

    /** Importe viejo y nuevo, fecha, tipo y categoría de una corrección. */
    @Test fun `reads corrections`() {
        val edit = { text: String -> refine(text).requests.single() as ParsedRequest.Edit }
        listOf("The dinner was 25, not 20", "The dinner wasn't 20, it was 25", "Change the dinner from 20 to 25").forEach { text ->
            assertEquals(text, Triple("dinner", "20", "25"), edit(text).let { Triple(it.query.text, it.query.amountText, it.changes.amountText) })
        }
        assertEquals("13/12/2026", edit("The taxi was yesterday").changes.dateText)
        assertEquals("default-leisure", edit("Move the cinema to leisure").changes.categoryId)
        assertEquals(TransactionType.INCOME, edit("Change Amazon to an income").changes.type)
        assertEquals(listOf("40"), drafts(refine("I paid 40 to fix the bike")).map { it.amountText })
    }

    /** Límites: ponerlos, subirlos con la cuenta de Luma y quitarlos. */
    @Test fun `reads limits`() {
        listOf("Set a limit of 150 on leisure", "I don't want to spend more than 150 a month on leisure", "Raise the leisure limit to 150", "Maximum 150 on leisure", "Cap leisure at 150")
            .forEach { assertEquals(it, ParsedRequest.SetLimit("default-leisure", "150"), refine(it).requests.single()) }
        assertEquals("250.00".replace('.', ','), (refine("Raise the leisure limit by 50").requests.single() as ParsedRequest.SetLimit).amountText)
        listOf("Remove the leisure limit", "Drop the leisure limit").forEach { assertEquals(it, ParsedRequest.RemoveLimit("default-leisure"), refine(it).requests.single()) }
        assertTrue(drafts(refine("Budget hotel 60 euros")).single().amountText == "60")
    }

    /** El dinero que hay, con su signo, y no la marca de zapatillas. */
    @Test fun `reads the real balance`() {
        assertEquals(ParsedRequest.AdjustBalance("850", false), refine("I actually have 850 euros").requests.single())
        assertEquals(ParsedRequest.AdjustBalance("30", true), refine("I'm 30 euros in the red").requests.single())
        assertEquals("90", drafts(refine("New Balance trainers 90")).single().amountText)
    }

    /** El nombre de la categoría va delante o detrás. */
    @Test fun `reads category names`() {
        listOf("Create a category called Pets", "Add a Pets category", "New category: Pets").forEach { text ->
            assertEquals(text, "Pets", ((refine(text).requests.single() as ParsedRequest.Ready).proposal as AssistantProposal.CreateCategory).name)
        }
        assertEquals(ParsedRequest.DeleteCategory("Cats"), refine("Delete the cats category").requests.single())
    }

    /** «The other day» no elige la categoría Other, ni «fast food» la de comida; una propia del usuario sí manda. */
    @Test fun `everyday expressions do not name a category`() {
        assertNull(drafts(refine("The other day I spent 30 on shoes")).single().categoryId)
        assertEquals("default-eating-out", drafts(refine("Fast food 9.50")).single().categoryId)
        assertEquals("default-other", drafts(refine("Dog food 32")).single().categoryId)
        assertEquals("cats", drafts(refine("50 for the cats")).single().categoryId)
    }

    // ---- Preguntas y conversación ----

    /** El dato que se pide sale de la frase. */
    @Test fun `reads questions`() {
        mapOf(
            "How much have I spent this month?" to QuestionMetric.SPENT, "How much did I get paid in November?" to QuestionMetric.RECEIVED,
            "How much money do I have?" to QuestionMetric.BALANCE_NOW, "What's my biggest expense?" to QuestionMetric.LARGEST,
            "Where does my money go?" to QuestionMetric.BY_CATEGORY, "When did I last buy petrol?" to QuestionMetric.LATEST,
            "How much did I save last month?" to QuestionMetric.LEFT_OVER, "How much do I have left for leisure?" to QuestionMetric.LIMIT,
        ).forEach { (text, metric) -> assertEquals(text, metric, english.questions.resolve(refine(text).requests.single() as ParsedRequest.Ask, text, categories, today).metric) }
        assertTrue(refine("What's the weather like?", call("ask_records", "metric" to "spent")).requests.isEmpty())
        listOf("When I went to Lidl I spent 20", "Can you remove the leisure limit?").forEach { assertFalse(it, english.questions.isQuestion(it)) }
    }

    /** «And in October?» sigue la pregunta; «make it 300» y «no, it was 15» cambian lo último. */
    @Test fun `continues the conversation`() {
        val question = MovementQuestion(QuestionMetric.SPENT, english.periods.find("in November", today)!!, false, "default-leisure")
        assertEquals(LocalDate.of(2026, 10, 1), english.questions.followUp("and in October?", question, categories, today)?.period?.start)
        assertEquals("default-food", english.questions.followUp("what about food?", question, categories, today)?.categoryId)

        val limit = ConversationMemory().apply { talkedAboutLimit("default-leisure") }
        assertEquals(ParsedRequest.SetLimit("default-leisure", "300"), (limit.next("make it 300", null, categories, today, english) as NextStep.Propose).request)

        val dinner = MovementDraft(TransactionType.EXPENSE, "12", "14/12/2026", "default-eating-out", "Dinner")
        val after = { text: String -> (ConversationMemory().apply { talkedAboutCard(listOf(dinner), saved = false) }.next(text, null, categories, today, english) as NextStep.Propose).request }
        assertEquals("15", drafts(Interpretation(listOf(after("no, it was 15")))).single().amountText)
        assertEquals("13/12/2026", drafts(Interpretation(listOf(after("sorry, it was yesterday")))).single().dateText)
        assertEquals("default-leisure", drafts(Interpretation(listOf(after("put it in leisure")))).single().categoryId)
        assertEquals(2, drafts(Interpretation(listOf(after("and the same again yesterday")))).size)
    }

    // ---- Herramientas e instrucciones ----

    /** Las llamadas en inglés acaban siendo las mismas peticiones que en español. */
    @Test fun `english calls become the internal ones`() {
        val parse = { name: String, arguments: Map<String, Any?> -> ToolCallParser.parse(ToolCallRequest(name, arguments), categories, today) }
        val created = parse("add_transactions", mapOf("date" to "yesterday", "transactions" to listOf(mapOf("kind" to "income", "amount" to "1,200.50", "category" to "Other", "note" to "Salary"))))
        assertEquals(listOf(MovementDraft(TransactionType.INCOME, "1200,50", "13/12/2026", "default-other", "Salary")), drafts(Interpretation(listOf(created))))
        assertEquals(ParsedRequest.Delete(MovementQuery("cinema", null, null, TransactionType.EXPENSE), all = true),
            parse("delete_transaction", mapOf("search_text" to "cinema", "search_kind" to "expense", "all" to true)))
        assertEquals(ParsedRequest.RemoveLimit("default-leisure"), parse("category_limit", mapOf("category" to "Leisure", "remove" to true)))
        assertEquals(ParsedRequest.Ask(QuestionMetric.BY_CATEGORY, null, null), parse("ask_records", mapOf("metric" to "by_category")))
        assertEquals(ParsedRequest.Ask(QuestionMetric.SPENT, null, null), parse("ask_records", mapOf("metric" to "spent", "category" to "by_category")))
        assertEquals(ParsedRequest.Unusable, parse("send_money", mapOf("amount" to "20")))
    }

    /** Las herramientas son las mismas en los dos idiomas y admiten cualquier nombre de categoría. */
    @Test fun `english tools are valid json`() {
        val schemas = englishToolSchemas(listOf("The \"new\" house", "Fun\\Travel"))
        val names = schemas.map { JsonParser.parseString(it).asJsonObject["name"].asString }
        val spanish = assistantToolSchemas(today, emptyList()).map { JsonParser.parseString(it).asJsonObject["name"].asString }
        assertEquals(spanish.toSet(), names.map { canonicalCall(ToolCallRequest(it, emptyMap())).name }.toSet())
        assertEquals(AssistantToolNames.CREATE_MOVEMENTS, canonicalCall(ToolCallRequest("add_transaction", emptyMap())).name)
        assertEquals(AssistantToolNames.DELETE_MOVEMENT, canonicalCall(ToolCallRequest("delete_transactions", emptyMap())).name)
        assertTrue(englishToolSchemas(emptyList()).all { JsonParser.parseString(it).isJsonObject })
        // Gemma no ve los argumentos que se llaman como una palabra de JSON Schema.
        val reserved = setOf("type", "description", "properties", "required", "items", "enum", "nullable")
        schemas.map { JsonParser.parseString(it).asJsonObject["parameters"].asJsonObject["properties"].asJsonObject }.forEach { top ->
            val items = top["transactions"]?.asJsonObject?.get("items")?.asJsonObject?.get("properties")?.asJsonObject?.keySet().orEmpty()
            assertTrue((top.keySet() + items).none { it in reserved })
        }
    }

    /** El prompt inglés no puede crecer: el contexto de la GPU es corto y el español ya está probado. */
    @Test fun `english context has dates and a size like the spanish one`() {
        val context = english.context(today, categories)
        listOf("yesterday 2026-12-13", "Saturday 2026-12-12", "Eating out").forEach { assertTrue(it, it in context.instructions) }
        // El inglés gasta menos tokens por letra: con hasta un 5 % más de letras sigue ocupando menos.
        val size = { language: AssistantLanguage -> language.context(today, categories).let { it.instructions.length + it.toolSchemas.sumOf(String::length) } }
        assertTrue("${size(english)} ${size(AssistantLanguage.SPANISH)}", size(english) * 100 <= size(AssistantLanguage.SPANISH) * 105)
    }

    /** Un idioma sin reglas propias ve los textos en inglés, así que el asistente también habla inglés. */
    @Test fun `languages without rules fall back to english`() {
        assertEquals(listOf(AssistantLanguage.SPANISH, AssistantLanguage.ENGLISH, AssistantLanguage.ENGLISH), listOf("es", "en", "fr").map(AssistantLanguage::fromTag))
    }

    /** Importes leídos en una frase. */
    private fun amounts(text: String) = english.amounts.find(english.clean(text)).map { it.text }

    /** Interpreta un mensaje; por defecto, con un modelo que no ha entendido nada. */
    private fun refine(text: String, reply: ModelReply = lost) = english.refiner.refine(reply, text, categories, today)

    /** Borradores de la única propuesta de movimientos. */
    private fun drafts(result: Interpretation) =
        ((result.requests.single() as ParsedRequest.Ready).proposal as AssistantProposal.CreateMovements).drafts

    /** Respuesta con una llamada. */
    private fun call(name: String, vararg arguments: Pair<String, Any?>) = ModelReply.ToolCalls(listOf(ToolCallRequest(name, mapOf(*arguments))))
}
