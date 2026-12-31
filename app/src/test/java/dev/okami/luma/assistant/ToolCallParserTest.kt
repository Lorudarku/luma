package dev.okami.luma.assistant

import com.google.gson.JsonParser
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Salida del modelo tratada como no confiable: cada campo se normaliza o se deja para revisar. */
class ToolCallParserTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val categories = listOf(
        Category("food", "Alimentación", "🍎", true),
        Category("fuel", "Combustible", "⛽", true),
        Category("out", "Comer fuera", "🍽️", true),
    )

    /** Varios movimientos con fecha común: cada uno hereda la fecha salvo que traiga la suya. */
    @Test fun `movements use shared date unless they carry their own`() {
        val result = parse(
            AssistantToolNames.CREATE_MOVEMENTS,
            mapOf(
                "fecha" to "2026-12-13",
                "movimientos" to listOf(
                    mapOf("tipo" to "gasto", "importe" to "30.00", "categoria" to "Combustible", "nota" to "gasolina"),
                    mapOf("tipo" to "ingreso", "importe" to 1200.0, "fecha" to "2026-12-14", "categoria" to "comer FUERA"),
                ),
            ),
        )
        val drafts = (result as ParsedRequest.Ready).proposal.let { it as AssistantProposal.CreateMovements }.drafts
        assertEquals(MovementDraft(TransactionType.EXPENSE, "30,00", "13/12/2026", "fuel", "gasolina"), drafts[0])
        assertEquals(MovementDraft(TransactionType.INCOME, "1200", "14/12/2026", "out", ""), drafts[1])
    }

    /** Sin fecha en ninguna parte, el movimiento es de hoy. */
    @Test fun `missing date defaults to today`() {
        val result = parse(AssistantToolNames.CREATE_MOVEMENTS, mapOf("movimientos" to listOf(mapOf("importe" to "5"))))
        val draft = ((result as ParsedRequest.Ready).proposal as AssistantProposal.CreateMovements).drafts.single()
        assertEquals("14/12/2026", draft.dateText)
        assertEquals(TransactionType.EXPENSE, draft.type)
    }

    /** Una fecha ilegible queda vacía para que el validador la señale; nunca se adivina. */
    @Test fun `unreadable date is left empty`() {
        assertEquals("", ToolCallParser.parseDate("2026-13-45", today))
        assertEquals("", ToolCallParser.parseDate("el martes", today))
        assertEquals("13/12/2026", ToolCallParser.parseDate("ayer", today))
        assertNull(ToolCallParser.parseDate(null, today))
    }

    /** Importes: sin coma flotante en el texto, separadores de miles reconocidos y coma decimal. */
    @Test fun `amounts are normalised exactly`() {
        assertEquals("1200", ToolCallParser.normalizeAmount("1.200"))
        assertEquals("1200,50", ToolCallParser.normalizeAmount("1.200,50"))
        assertEquals("1200", ToolCallParser.normalizeAmount("1,200"))
        assertEquals("1200,50", ToolCallParser.normalizeAmount("1,200.50"))
        assertEquals("12,50", ToolCallParser.normalizeAmount("12.50 €"))
        assertEquals("13,99", ToolCallParser.normalizeAmount("13,99 euros"))
        assertEquals("12,5", ToolCallParser.normalizeAmount(12.5))
        assertEquals("1200", ToolCallParser.normalizeAmount(1200.0))
        assertEquals("0,1", ToolCallParser.normalizeAmount(0.1))
        assertNull(ToolCallParser.normalizeAmount("  "))
        assertNull(ToolCallParser.normalizeAmount(listOf(1)))
    }

    /** Categorías: exactas sin acentos ni mayúsculas, o una única coincidencia parcial. */
    @Test fun `categories resolve only when unambiguous`() {
        assertEquals("food", ToolCallParser.resolveCategory("alimentacion", categories))
        assertEquals("out", ToolCallParser.resolveCategory("Comer", categories))
        assertNull(ToolCallParser.resolveCategory("Ocio", categories))
        assertNull(ToolCallParser.resolveCategory("", categories))
    }

    /** Tipos con sinónimos; lo desconocido no se interpreta. */
    @Test fun `types accept synonyms`() {
        assertEquals(TransactionType.INCOME, ToolCallParser.parseType("Ingreso"))
        assertEquals(TransactionType.EXPENSE, ToolCallParser.parseType("pago"))
        assertNull(ToolCallParser.parseType("transferencia"))
        assertNull(ToolCallParser.parseType(3))
    }

    /** Respuestas sin sentido no producen tarjeta. */
    @Test fun `unusable calls are rejected`() {
        assertEquals(ParsedRequest.Unusable, parse("borrar_todo", emptyMap()))
        assertEquals(ParsedRequest.Unusable, parse(AssistantToolNames.CREATE_MOVEMENTS, mapOf("movimientos" to "texto")))
        assertEquals(ParsedRequest.Unusable, parse(AssistantToolNames.CREATE_MOVEMENTS, mapOf("movimientos" to emptyList<Any>())))
        val tooMany = List(MAX_DRAFTS_PER_REQUEST + 1) { mapOf("importe" to "1") }
        assertEquals(ParsedRequest.Unusable, parse(AssistantToolNames.CREATE_MOVEMENTS, mapOf("movimientos" to tooMany)))
        assertEquals(ParsedRequest.Unusable, parse(AssistantToolNames.CREATE_MONTHLY, mapOf("importe" to "9", "dia_del_mes" to 32)))
        assertEquals(ParsedRequest.Unusable, parse(AssistantToolNames.CREATE_MONTHLY, mapOf("importe" to "9", "dia_del_mes" to 5.5)))
        assertEquals(ParsedRequest.Unusable, parse(AssistantToolNames.EDIT_MOVEMENT, mapOf("buscar_texto" to "cine")))
    }

    /** Un objeto suelto en vez de lista se acepta como lista de uno. */
    @Test fun `single object is accepted as a list`() {
        val result = parse(AssistantToolNames.CREATE_MOVEMENTS, mapOf("movimientos" to mapOf("importe" to "4")))
        assertEquals(1, ((result as ParsedRequest.Ready).proposal as AssistantProposal.CreateMovements).drafts.size)
    }

    /** Gasto mensual con día numérico (el JSON llega como Double). */
    /** Borrar varios lleva la marca «todos», la fecha y el tipo. */
    @Test fun `delete all reads type and flag`() {
        val result = ToolCallParser.parse(AssistantToolNames.DELETE_MOVEMENT,
            mapOf("buscar_fecha" to "hoy", "buscar_tipo" to "gasto", "todos" to true), categories, today) as ParsedRequest.Delete
        assertTrue(result.all)
        assertEquals(TransactionType.EXPENSE, result.query.type)
        assertEquals("14/12/2026", result.query.dateText)
        val single = ToolCallParser.parse(AssistantToolNames.DELETE_MOVEMENT, mapOf("buscar_texto" to "cine", "todos" to "sí"), categories, today)
        assertFalse((single as ParsedRequest.Delete).all)
    }

    /** «Nómina de 1.000 el día 1» es un ingreso mensual; borrar un mensual busca por texto. */
    @Test fun `monthly income and monthly delete`() {
        val income = ToolCallParser.parse(AssistantToolNames.CREATE_MONTHLY,
            mapOf("tipo" to "ingreso", "importe" to "1.000", "dia_del_mes" to 1, "nota" to "Nómina"), categories, today)
        val monthly = (income as ParsedRequest.Ready).proposal as AssistantProposal.CreateMonthly
        assertEquals(TransactionType.INCOME, monthly.draft.type)
        assertEquals("1000", monthly.draft.amountText)
        assertEquals(1, monthly.dayOfMonth)
        val delete = ToolCallParser.parse(AssistantToolNames.DELETE_MONTHLY, mapOf("buscar_texto" to "netflix"), categories, today)
        assertEquals("netflix", (delete as ParsedRequest.DeleteMonthly).query.text)
    }

    @Test fun `monthly expense reads day and amount`() {
        val result = parse(AssistantToolNames.CREATE_MONTHLY, mapOf("importe" to "13.99", "dia_del_mes" to 5.0, "nota" to "Netflix"))
        val monthly = (result as ParsedRequest.Ready).proposal as AssistantProposal.CreateMonthly
        assertEquals(5, monthly.dayOfMonth)
        assertEquals("13,99", monthly.draft.amountText)
        assertEquals("Netflix", monthly.draft.description)
    }

    /** Una categoría nueva desconocida no borra la actual del movimiento. */
    @Test fun `edit ignores unknown category and keeps search criteria`() {
        val result = parse(
            AssistantToolNames.EDIT_MOVEMENT,
            mapOf("buscar_texto" to "cine", "buscar_fecha" to "2026-12-12", "buscar_importe" to "15", "nuevo_importe" to "18", "nueva_categoria" to "Viajes"),
        ) as ParsedRequest.Edit
        assertEquals(MovementQuery("cine", "12/12/2026", "15"), result.query)
        assertEquals("18", result.changes.amountText)
        assertFalse(result.changes.changeCategory)
    }

    /** Las descripciones de herramientas son JSON válido aunque una categoría tenga comillas. */
    /** El ajuste solo lleva el saldo real, con signo y separadores de miles. */
    @Test fun `balance adjustment reads the real balance`() {
        fun adjust(value: Any?) = ToolCallParser.parse(AssistantToolNames.ADJUST_BALANCE, mapOf("saldo_real" to value), categories, today)
        assertEquals(ParsedRequest.AdjustBalance("1950", false), adjust("1.950"))
        assertEquals(ParsedRequest.AdjustBalance("1950,5", false), adjust(1950.5))
        assertEquals(ParsedRequest.AdjustBalance("30", true), adjust("-30 €"))
        assertEquals(ParsedRequest.AdjustBalance("0", false), adjust("0"))
        assertEquals(ParsedRequest.Unusable, adjust(null))
        assertEquals(ParsedRequest.Unusable, adjust("euros"))
    }

    /** Luma calcula la diferencia: gasto si cuenta de más, ingreso si de menos, nada si cuadra. */
    @Test fun `adjustment movement`() {
        assertEquals(TransactionType.EXPENSE to 17_700L, adjustmentMovement(212_700, 195_000))
        assertEquals(TransactionType.INCOME to 5_000L, adjustmentMovement(-2_000, 3_000))
        assertNull(adjustmentMovement(100, 100))
        assertTrue(runCatching { adjustmentMovement(Long.MIN_VALUE, 1) }.exceptionOrNull() is ArithmeticException)
    }

    /** Un límite necesita importe, salvo que se pida quitarlo. */
    @Test fun `limits are parsed`() {
        assertEquals(ParsedRequest.SetLimit(null, "250"), parse("limite_categoria", mapOf("categoria" to "Inventada", "importe" to 250)))
        assertTrue(parse("limite_categoria", mapOf("categoria" to "Ocio", "quitar" to true)) is ParsedRequest.RemoveLimit)
        assertEquals(ParsedRequest.Unusable, parse("limite_categoria", mapOf("categoria" to "Ocio")))
    }

    @Test fun `tool schemas are valid json`() {
        val schemas = assistantToolSchemas(today, listOf("Casa \"nueva\"", "Ocio\\Viajes"))
        assertEquals(10, schemas.size)
        schemas.forEach { assertTrue(JsonParser.parseString(it).isJsonObject) }
        assertTrue(assistantToolSchemas(today, emptyList()).all { JsonParser.parseString(it).isJsonObject })
    }

    /** Las instrucciones llevan hoy y la semana resuelta, y las categorías. */
    @Test fun `instructions include calendar and categories`() {
        val text = buildAssistantInstructions(today, categories)
        assertTrue(text.contains("ayer 2026-12-13"))
        assertTrue(text.contains("sábado 2026-12-12"))
        assertTrue(text.contains("Comer fuera"))
    }

    /** Categoría nueva: nombre con mayúscula inicial y emoji; sin emoji válido se usa uno genérico. */
    @Test fun `new category reads name and emoji`() {
        assertEquals(ParsedRequest.Ready(AssistantProposal.CreateCategory("Pan", "🍞")),
            parse("crear_categoria", mapOf("nombre" to " pan ", "emoji" to "🍞")))
        assertEquals(ParsedRequest.Ready(AssistantProposal.CreateCategory("Pan", DEFAULT_CATEGORY_EMOJI)),
            parse("crear_categoria", mapOf("nombre" to "pan", "emoji" to "pan")))
        assertEquals(ParsedRequest.Ready(AssistantProposal.CreateCategory("Pan", DEFAULT_CATEGORY_EMOJI)),
            parse("crear_categoria", mapOf("nombre" to "pan")))
        assertEquals(ParsedRequest.Unusable, parse("crear_categoria", mapOf("emoji" to "🍞")))
        assertEquals(ParsedRequest.DeleteCategory("Pan"), parse("borrar_categoria", mapOf("nombre" to "Pan")))
        assertEquals(ParsedRequest.Unusable, parse("borrar_categoria", emptyMap()))
        // El modelo a veces pega el emoji al nombre: se quita de los extremos.
        assertEquals(ParsedRequest.Ready(AssistantProposal.CreateCategory("Pan", "🍞")),
            parse("crear_categoria", mapOf("nombre" to "Pan 🍞", "emoji" to "🍞")))
        assertEquals(ParsedRequest.DeleteCategory("Tecnología"), parse("borrar_categoria", mapOf("nombre" to "Tecnología 💻")))
        assertEquals(ParsedRequest.DeleteCategory("Ocio & viajes"), parse("borrar_categoria", mapOf("nombre" to "Ocio & viajes")))
    }

    /** Las palabras que describen la petición no se exigen en la nota del movimiento. */
    @Test fun `generic words are not search words`() {
        assertEquals(emptyList<String>(), MovementMatcher.searchWords("todos los gastos de hoy"))
        assertEquals(listOf("cafe"), MovementMatcher.searchWords("el último café"))
    }

    /** Una categoría se busca por nombre exacto, después parcial y después por palabras. */
    @Test fun `categories are matched by name`() {
        assertEquals(listOf("fuel"), MovementMatcher.matchCategories("combustible", categories).map { it.id })
        assertEquals(listOf("out"), MovementMatcher.matchCategories("comer", categories).map { it.id })
        assertEquals(listOf("out"), MovementMatcher.matchCategories("la de comer fuera de casa", categories).map { it.id })
        assertTrue(MovementMatcher.matchCategories("viajes", categories).isEmpty())
    }

    /** Fechas dichas por el usuario, leídas sin el modelo. */
    @Test fun `user date hints`() {
        fun said(text: String, on: LocalDate = today) = AssistantLanguage.SPANISH.dates.mentions(normalize(text), on).singleOrNull()?.date
        assertEquals(LocalDate.of(2026, 12, 13), said("los gastos de ayer"))
        assertEquals(LocalDate.of(2026, 12, 12), said("anteayer"))
        assertEquals(LocalDate.of(2026, 12, 14), said("los de hoy"))
        assertEquals(LocalDate.of(2026, 12, 3), said("los del día 3"))
        assertEquals(LocalDate.of(2026, 11, 20), said("los del dia 20"))
        assertNull(said("los del día 31 y algo", LocalDate.of(2026, 12, 1)))
        assertNull(said("cinco de café"))
    }

    private fun parse(name: String, arguments: Map<String, Any?>) = ToolCallParser.parse(name, arguments, categories, today)
}
