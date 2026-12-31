package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** El texto del usuario manda sobre lo que proponga el modelo, y nada se borra ni se cambia sin pedirlo. */
class RequestRefinerTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val categories = listOf(
        Category("default-food", "Alimentación", "🍎", true),
        Category("default-eating-out", "Comer fuera", "🍽️", true),
        Category("default-leisure", "Ocio", "🎮", true, monthlyLimit = Money(20_000, "EUR")),
        Category("default-home", "Vivienda", "🏠", true),
        Category("default-fuel", "Combustible", "⛽", true),
        Category("cats", "Gatos", "🐱", false),
    )

    // ---- Lo más grave: tocar lo que no se ha pedido ----

    /** Un borrado que propone el modelo sin que nadie lo pida se convierte en un gasto o en nada. */
    @Test fun `a deletion nobody asked for is never proposed`() {
        val delete = call("borrar_movimiento", "buscar_texto" to "cine", "todos" to true)
        assertEquals(listOf("9"), drafts(refine("Apunta lo del cine, 9 euros", delete)).map { it.amountText })
        assertTrue(refine("Apunta lo del cine", delete).requests.isEmpty())
        assertTrue(refine("Hola", delete).requests.isEmpty())
        assertTrue(refine("Hola", call("borrar_pago_mensual", "buscar_texto" to "luz")).requests.isEmpty())
        assertTrue(refine("Hola", call("borrar_categoria", "nombre" to "Ocio")).requests.isEmpty())
        assertTrue(refine("Hola", call("limite_categoria", "categoria" to "Ocio", "quitar" to true)).requests.isEmpty())
    }

    /** Un borrado mezclado con otras acciones también necesita una palabra que lo pida. */
    @Test fun `mixed actions keep only what was asked`() {
        val both = calls(
            "crear_movimientos" to mapOf("movimientos" to listOf(mapOf("importe" to "5", "nota" to "Café"))),
            "borrar_movimiento" to mapOf("buscar_texto" to "taxi"),
        )
        assertEquals(1, refine("Gasté 5 en café en el taxi", both).requests.size)
        assertEquals(2, refine("Gasté 5 en café y borra el taxi", both).requests.size)
    }

    /** Si el modelo pide «todos» y el usuario nombró uno de cada, solo se propone uno de cada. */
    @Test fun `several deletions stay singular`() {
        val both = calls("borrar_movimiento" to mapOf("buscar_texto" to "café", "todos" to true), "borrar_movimiento" to mapOf("buscar_texto" to "taxi", "todos" to true))
        val singular = refine("Borra el café y el taxi", both).requests.map { (it as ParsedRequest.Delete).all }
        assertEquals(listOf(false, false), singular)
        assertEquals(listOf(true, true), refine("Borra todos los cafés y los taxis", both).requests.map { (it as ParsedRequest.Delete).all })
        val mixed = calls("borrar_movimiento" to mapOf("buscar_texto" to "taxi", "todos" to true),
            "crear_movimientos" to mapOf("movimientos" to listOf(mapOf("importe" to "5", "nota" to "Café"))))
        assertEquals(false, (refine("Borra el taxi y apunta 5 de café", mixed).requests.first() as ParsedRequest.Delete).all)
    }

    /** Lo que no ha pasado, no es del usuario o es una pregunta no se apunta aunque el modelo lo proponga. */
    @Test fun `what did not happen is never recorded`() {
        val create = call("crear_movimientos", "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "80", "categoria" to "Ocio")))
        listOf(
            "Casi me compro unas zapatillas de 80", "Al final no compré las entradas de 80", "El móvil que quiero cuesta 80", "Si me toca la lotería gasto 80",
            "Mi hermana se ha gastado 80 en un bolso", "¿Cuánto es 80 por 4?", "Voy a comprar un libro de 80",
            "Estuve a punto de comprar una tele de 80", "Vi un abrigo de 80 pero no me lo he llevado", "Mi vecino paga 80 de alquiler", "Mañana tengo que pagar 80 de luz",
            "El mes que viene serán 80 de viaje", "Ojalá me hubiera comprado la chaqueta de 80", "Estoy pensando en cambiar de móvil, son 80", "Devolví los zapatos, esos 80 no cuentan", "¿Es mucho gastar 80 en comida?",
        ).forEach { assertTrue(it, refine(it, create).requests.isEmpty()) }
        listOf("Me he comprado unas zapatillas de 80", "Casi 80 euros en el cine", "Sí, 80 de cine", "Apunta 80 que se ha gastado Ana", "¿Me apuntas 80 de cine?", "Lo que quería me costó 80",
            "Esta mañana pagué 80 de cine", "Pagué la cuota del mes que viene, 80", "Mi compra de ayer, 80", "80 de cine, pero no con Ana", "Mi hermano me ha pagado 80")
            .forEach { assertEquals(it, listOf("80"), drafts(refine(it, create)).map { draft -> draft.amountText }) }
    }

    /** Una cifra sola no basta: si el verbo no cuenta un pago o un cobro del usuario, no se propone nada, diga lo que diga el modelo. */
    @Test fun `an amount alone is not a movement`() {
        val replies = listOf(
            call("crear_movimientos", "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "80", "categoria" to "Ocio"))),
            call("limite_categoria", "categoria" to "Ocio", "importe" to "80"), call("ajustar_saldo", "saldo_real" to "80"),
        )
        listOf(
            "Me han ofrecido un curso por 80 euros", "El mecánico me pide 80 por la rueda", "Mi cuñada gana 80 al mes", "Mis primos tienen 80 euros", "Han subido el pan a 80", "El aceite está a 80",
            "Tendría que ahorrar 80 euros", "Quiero ahorrar 80 euros", "He visto un abrigo por 80", "Luis me debe 80",
        ).forEach { text -> replies.forEach { assertTrue(text, refine(text, it).requests.isEmpty()) } }
        listOf(
            "Quiero apuntar 80 de cine", "Me pidió 80 y se los pagué", "Me han dado 80", "He subido al teleférico, 80", "La cena ha salido por 80", "Me han cobrado 80 por subir la maleta", "Si no recuerdo mal, 80 de cine",
            "Tuve que pagar 80 de multa", "Panadería 80", "80 de la secretaría",
        ).forEach { assertEquals(it, listOf("80"), drafts(refine(it, replies.first())).map { draft -> draft.amountText }) }
    }

    /** Pedir algo a Luma con «necesito», «podrías» o «tengo que» no es un plan: se hace. */
    @Test fun `requests to Luma are not plans`() {
        val create = call("crear_movimientos", "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "80", "categoria" to "Ocio")))
        listOf("Necesito añadir 80 de cine", "Podrías añadir un gasto de 80 en cine", "Necesito que me apuntes 80 de cine", "Quiero que añadas 80 de cine", "Me gustaría meter 80 de cine")
            .forEach { assertEquals(it, listOf("80"), drafts(refine(it, create)).map { draft -> draft.amountText }) }
        val monthly = call("crear_pago_mensual", "tipo" to "gasto", "importe" to "80", "dia_del_mes" to 1)
        listOf("Necesito crear un gasto mensual de 80 el día 1", "Podrías crear un gasto mensual de 80", "Tengo que pagar 80 al mes de gimnasio").forEach { text ->
            val proposal = (refine(text, monthly).requests.singleOrNull() as? ParsedRequest.Ready)?.proposal
            assertEquals(text, "80", (proposal as? AssistantProposal.CreateMonthly)?.draft?.amountText)
        }
        assertTrue(refine("Tengo que pagar 80 de multa", create).requests.isEmpty())
    }

    /** Las cuentas las hace Luma con decimales exactos, acierte o no el modelo. */
    @Test fun `unit prices and halves are computed exactly`() {
        val wrong = call("crear_movimientos", "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "9", "categoria" to "Ocio")))
        mapOf(
            "Tres entradas a 9 euros cada una" to "27", "2 cervezas a 1,35" to "2,70", "A medias con Ana, 40 en total" to "20",
            "A medias con Ana, 25,25 en total" to "12,63", "A medias con Ana, puse 20" to "20", "La cena fueron 60 entre tres" to "20", "100 entre 3 amigos" to "33,33",
            "60 euros entre dos camisetas" to "60", "El día 3 fruta a 9 euros" to "9",
            "Un jersey de 40 euros con un 25% de descuento" to "30", "Unas botas que costaban 59,99 con un veinte por ciento de descuento" to "47,99",
            "Pagué 30 euros con un 25% de descuento" to "30",
        ).forEach { (text, expected) -> assertEquals(text, listOf(expected), drafts(refine(text, wrong)).map { it.amountText }) }
    }

    /** El modelo no convierte un gasto en ingreso si nada habla de cobrar; una propina o un bizum los decide él. */
    @Test fun `income needs a word for it`() {
        val income = call("crear_movimientos", "movimientos" to listOf(mapOf("tipo" to "ingreso", "importe" to "15")))
        assertEquals(TransactionType.EXPENSE, drafts(refine("Unas flores, 15 euros", income)).single().type)
        listOf("Me han soltado 15 euros por mi cumple", "Propinas 15 euros", "Bizum de Ana 15", "Me han pagado 15").forEach { assertEquals(it, TransactionType.INCOME, drafts(refine(it, income)).single().type) }
        listOf("Me han cobrado 15 en el bar", "Me ha costado 15 la entrada").forEach { assertEquals(it, TransactionType.EXPENSE, drafts(refine(it, income)).single().type) }
    }

    /** Si el usuario cuenta un cobro o un gasto sin importe y el modelo no lo ve, se pregunta cuánto fue. */
    @Test fun `a movement without amount is asked back`() {
        val unreadable = call("inventada")
        assertTrue(refine("Me han pagado la clase", unreadable).missingAmount)
        assertFalse(refine("Hola", unreadable).missingAmount)
        assertFalse(refine("Al final no compré el libro", unreadable).missingAmount)
    }

    /** Si solo se dice el periodo, la fecha cae dentro de él; la del modelo vale si ya lo hace. */
    @Test fun `a period keeps the date inside it`() {
        /** Fecha propuesta para un mensaje cuando el modelo responde con otra. */
        fun dateOf(text: String, model: String) =
            drafts(refine(text, call("crear_movimientos", "fecha" to model, "movimientos" to listOf(mapOf("importe" to "60"))))).single().dateText
        assertEquals("13/12/2026", dateOf("El finde gasté 60 en copas", "2026-12-14"))
        assertEquals("12/12/2026", dateOf("El finde gasté 60 en copas", "2026-12-12"))
        assertEquals("13/12/2026", dateOf("La semana pasada gasté 60 en pan", "2026-12-14"))
        assertEquals("30/11/2026", dateOf("En noviembre gasté 60 en ropa", "2026-12-14"))
        assertEquals("14/12/2026", dateOf("Este mes he gastado 60 en ropa", "2026-12-14"))
    }

    /** Contar algo que ya pasó no es pedir una corrección ni un borrado. */
    @Test fun `past events are new movements`() {
        val create = call("crear_movimientos", "movimientos" to listOf(mapOf("importe" to "30")))
        listOf("La cena fue ayer, 30 euros", "He cambiado las ruedas por 30 euros", "Cancelé el viaje y me cobraron 30").forEach {
            assertEquals(it, "30", drafts(refine(it, create)).single().amountText)
        }
        assertTrue(refine("El taxi del sábado fue ayer", ModelReply.Text("")).requests.single() is ParsedRequest.Edit)
    }

    /** «Borra los gastos de noviembre» se limita a noviembre; un periodo que no se entiende no se ignora. */
    @Test fun `a deletion never covers more than what was said`() {
        val everything = call("borrar_movimiento", "todos" to true)
        val november = refine("Borra todos los gastos de noviembre", everything).requests.single() as ParsedRequest.Delete
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30), november.query.period?.let { it.start to it.end })
        assertEquals(TransactionType.EXPENSE, november.query.type)
        assertTrue(refine("Borra todo", everything).requests.isEmpty())
    }

    /** Las palabras de búsqueda que el usuario no dijo no eligen qué se borra. */
    @Test fun `invented search words are dropped`() {
        val delete = refine("Borra el taxi de ayer", call("borrar_movimiento", "buscar_texto" to "supermercado")).requests.single() as ParsedRequest.Delete
        assertEquals("taxi" to "13/12/2026", delete.query.text to delete.query.dateText)
    }

    /** Una edición solo pone valores que el usuario ha dicho. */
    @Test fun `edits only use what was said`() {
        val edit = refine("El café de ayer no fueron 3, fueron 2,50", call("editar_movimiento",
            "buscar_texto" to "café", "nuevo_importe" to "2.50", "nueva_categoria" to "Vivienda", "nueva_nota" to "Desayuno")).requests.single() as ParsedRequest.Edit
        assertEquals("2,50", edit.changes.amountText)
        assertEquals("3", edit.query.amountText)
        assertEquals(false to null, edit.changes.changeCategory to edit.changes.description)
        assertEquals("13/12/2026", edit.query.dateText)
        assertNull(edit.changes.dateText)
    }

    // ---- Límites ----

    /** Límites dichos de formas distintas, con el modelo acertando o eligiendo otra herramienta. */
    @Test fun `limits come from the sentence`() {
        val expense = call("crear_movimientos", "movimientos" to listOf(mapOf("importe" to "250", "categoria" to "Alimentación")))
        val monthly = call("crear_pago_mensual", "importe" to "250", "dia_del_mes" to 1, "categoria" to "Alimentación")
        val right = call("limite_categoria", "categoria" to "Alimentación", "importe" to "250")
        listOf(expense, monthly, right, ModelReply.Text("¿Algo más?")).forEach { reply ->
            listOf("Ponme un límite de 250 € al mes en alimentación", "No quiero gastar más de 250 al mes en comida",
                "Presupuesto de 250 para la alimentación").forEach { text ->
                assertEquals(text, ParsedRequest.SetLimit("default-food", "250"), refine(text, reply).requests.single())
            }
        }
    }

    /** Una categoría que no se ha nombrado la propone el modelo; si tampoco, la elige el usuario. */
    @Test fun `unknown category is left to the user`() {
        assertEquals(ParsedRequest.SetLimit(null, "80"), refine("Ponme un límite de 80 euros", ModelReply.Text("")).requests.single())
    }

    /** Sin importe se pregunta; «sube 50» suma al límite que ya había. */
    @Test fun `limit amounts are never invented`() {
        val invented = refine("Ponme un límite en ocio", call("limite_categoria", "categoria" to "Ocio", "importe" to "100"))
        assertTrue(invented.missingAmount && invented.requests.isEmpty())
        assertEquals("250,00", limitOf("Sube 50 el límite de ocio"))
        assertEquals("150,00", limitOf("Baja 50 euros el límite de ocio"))
        assertEquals("300", limitOf("Sube el límite de ocio a 300"))
    }

    /** Quitar un límite no borra la categoría, y «ya no quiero gastar más de» lo pone. */
    @Test fun `removing a limit needs an order`() {
        val wrong = call("borrar_categoria", "nombre" to "Ocio")
        assertEquals(ParsedRequest.RemoveLimit("default-leisure"), refine("Quita el límite de ocio", wrong).requests.single())
        assertEquals("100", limitOf("Ya no quiero gastar más de 100 en ocio"))
    }

    /** Un gasto o un mensual no se convierten en límite aunque el modelo se confunda. */
    @Test fun `expenses are not limits`() {
        val limit = call("limite_categoria", "categoria" to "Ocio", "importe" to "30")
        assertEquals("30", drafts(refine("He gastado 30 en ocio", limit)).single().amountText)
        val rule = refine("Pago 30 al mes de fibra, el día 5", limit).requests.single() as ParsedRequest.Ready
        assertEquals(5, (rule.proposal as AssistantProposal.CreateMonthly).dayOfMonth)
    }

    /** Si el modelo acierta, las palabras del usuario no estropean la respuesta. */
    @Test fun `correct replies survive`() {
        listOf("Limita ocio a 150", "Que no pase de 150 en ocio este mes", "Quiero gastar menos de 150 en ocio", "Pon un máximo de 150 euros al mes para ocio").forEach { text ->
            val reply = call("limite_categoria", "categoria" to "Ocio", "importe" to "150")
            assertEquals(text, ParsedRequest.SetLimit("default-leisure", "150"), refine(text, reply).requests.single())
        }
        val balance = refine("Tengo 1.950 euros en realidad", call("ajustar_saldo", "saldo_real" to "1950")).requests.single()
        assertEquals(ParsedRequest.AdjustBalance("1950", false), balance)
        val water = call("crear_movimientos", "movimientos" to listOf(mapOf("importe" to "3", "categoria" to "Alimentación")))
        assertEquals("default-food", drafts(refine("3 de agua", water)).single().categoryId)
    }

    /** Con interrogación y sin pedir un cambio es una pregunta; pedir un favor no. */
    @Test fun `question marks are read with care`() {
        listOf("¿Me he pasado del límite de ocio?", "¿Voy bien con el presupuesto de comida?").forEach {
            assertTrue(it, refine(it, ModelReply.Text("")).requests.single() is ParsedRequest.Ask)
        }
        assertEquals(ParsedRequest.RemoveLimit("default-leisure"), refine("¿Puedes quitar el límite de ocio?", ModelReply.Text("")).requests.single())
        assertEquals("50", limitOf("¿Me pones un límite de 50 en ocio?"))
    }

    /** Una consulta que nadie ha hecho es un gasto, o falta el importe; lo que no va de dinero no se contesta. */
    @Test fun `questions nobody asked`() {
        val ask = call("consultar", "dato" to "dinero_actual", "categoria" to "Otros")
        assertEquals("8", drafts(refine("Bus 8 euros", ask)).single().amountText)
        assertTrue(refine("Anota la cena de ayer", ask).missingAmount)
        assertTrue(refine("¿Quién ganó el partido?", call("consultar", "dato" to "dinero_actual")).requests.isEmpty())
        assertTrue(refine("¿Cuál es mi compra más cara?", call("consultar", "dato" to "mayor_gasto")).requests.single() is ParsedRequest.Ask)
        assertTrue(refine("¿Algo en Mercadona?", call("consultar", "dato" to "gastado", "buscar_texto" to "Mercadona")).requests.single() is ParsedRequest.Ask)
    }

    /** Preguntar por un límite no lo cambia. */
    @Test fun `questions never change anything`() {
        val limit = call("limite_categoria", "categoria" to "Ocio", "importe" to "30")
        assertTrue(refine("¿Cuánto me queda del límite de ocio?", limit).requests.single() is ParsedRequest.Ask)
    }

    // ---- Movimientos ----

    /** Los duplicados del modelo desaparecen; repetir un importe cuenta si el usuario lo dijo dos veces. */
    @Test fun `one draft per amount said`() {
        val duplicated = call("crear_movimientos", "movimientos" to List(3) { mapOf("importe" to "5", "nota" to "Pan") })
        assertEquals(1, drafts(refine("5 de pan", duplicated)).size)
        assertEquals(2, drafts(refine("5 de pan y 5 de fruta", duplicated)).size)
        assertEquals(listOf("1,80", "2,50"), drafts(refine("1,80 de café y 2,50 de tostada",
            call("crear_movimientos", "movimientos" to listOf(mapOf("importe" to "4.30"))))).map { it.amountText })
    }

    /** Fecha, tipo y categoría de cada importe salen de las palabras que lo rodean. */
    @Test fun `each amount keeps its own details`() {
        val drafts = drafts(refine("Hoy he pagado 30 de gasolina y ayer cobré 15 de una apuesta", ModelReply.ToolCalls(emptyList())))
        assertEquals(listOf("14/12/2026", "13/12/2026"), drafts.map { it.dateText })
        assertEquals(listOf(TransactionType.EXPENSE, TransactionType.INCOME), drafts.map { it.type })
        assertEquals("default-fuel", drafts.first().categoryId)
    }

    /** La lista de palabras corrige al modelo, pero no a una categoría propia del usuario. */
    @Test fun `own categories win over the word list`() {
        val pick = { category: String -> call("crear_movimientos", "movimientos" to listOf(mapOf("importe" to "50", "categoria" to category))) }
        assertEquals("default-home", drafts(refine("50 de la luz", pick("Combustible"))).single().categoryId)
        assertEquals("cats", drafts(refine("50 de comida para el gato", pick("Gatos"))).single().categoryId)
    }

    /** Sin importe, el modelo no puede inventarlo. */
    @Test fun `missing amount is asked for`() {
        val result = refine("Apunta la compra", call("crear_movimientos", "movimientos" to listOf(mapOf("importe" to "20"))))
        assertTrue(result.missingAmount && result.requests.isEmpty())
    }

    /** Interpreta un mensaje con las categorías del test. */
    private fun refine(text: String, reply: ModelReply) = AssistantLanguage.SPANISH.refiner.refine(reply, text, categories, today)

    /** Importe del límite que se propone para un mensaje al que el modelo no supo responder. */
    private fun limitOf(text: String) = (refine(text, ModelReply.Text("")).requests.single() as ParsedRequest.SetLimit).amountText

    /** Borradores de la única propuesta de movimientos. */
    private fun drafts(result: Interpretation) =
        ((result.requests.single() as ParsedRequest.Ready).proposal as AssistantProposal.CreateMovements).drafts

    /** Respuesta con una llamada. */
    private fun call(name: String, vararg arguments: Pair<String, Any?>) = calls(name to mapOf(*arguments))

    /** Respuesta con varias llamadas. */
    private fun calls(vararg calls: Pair<String, Map<String, Any?>>) = ModelReply.ToolCalls(calls.map { ToolCallRequest(it.first, it.second) })
}
