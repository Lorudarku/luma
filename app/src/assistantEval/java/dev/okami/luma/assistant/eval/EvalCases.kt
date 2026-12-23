package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.QuestionMetric
import dev.okami.luma.assistant.ToolCallRequest
import dev.okami.luma.domain.model.Category
import java.time.LocalDate

/**
 * Fecha fija de la batería (lunes). El prompt se construye con ella y no con el reloj, para que
 * «ayer», «el sábado» o «el día 3» tengan siempre la misma respuesta correcta.
 */
val EVAL_TODAY: LocalDate = LocalDate.of(2026, 12, 14)

/** Catálogo ficticio igual al que Luma crea por defecto. */
val EVAL_CATEGORIES: List<Category> = listOf(
    Category("default-food", "Alimentación", "🍎", true),
    Category("default-tech", "Tecnología", "💻", true),
    Category("default-eating-out", "Comer fuera", "🍽️", true),
    Category("default-fuel", "Combustible", "⛽", true),
    Category("default-home", "Vivienda", "🏠", true),
    Category("default-transport", "Transporte", "🚗", true),
    Category("default-health", "Salud", "💊", true),
    Category("default-leisure", "Ocio", "🎮", true),
    Category("default-other", "Otros", "📦", true),
)

internal const val TODAY = "2026-12-14"
internal const val YESTERDAY = "2026-12-13"
private const val SATURDAY = "2026-12-12"

/** Movimiento de referencia dentro de `crear_movimientos`. */
internal fun mov(tipo: String, importe: String, categoria: String, nota: String? = null, fecha: String? = null) =
    buildMap<String, Any?> {
        put("tipo", tipo)
        put("importe", importe)
        put("categoria", categoria)
        nota?.let { put("nota", it) }
        fecha?.let { put("fecha", it) }
    }

/** Referencia de una única llamada. */
internal fun call(name: String, vararg arguments: Pair<String, Any?>) =
    ModelReply.ToolCalls(listOf(ToolCallRequest(name, mapOf(*arguments))))

/** Referencia de `crear_movimientos` con fecha común. */
internal fun movements(fecha: String, vararg items: Map<String, Any?>) =
    call(AssistantToolNames.CREATE_MOVEMENTS, "fecha" to fecha, "movimientos" to items.toList())

/** Referencia de una consulta; [text] es la categoría o las palabras que acotan. */
internal fun ask(metric: QuestionMetric, text: String? = null) =
    call(AssistantToolNames.ASK, "dato" to metric.wireName, "buscar_texto" to text)

/** Referencia de un límite mensual para una categoría. */
internal fun limit(category: String, amount: String) = call(AssistantToolNames.SET_LIMIT, "categoria" to category, "importe" to amount)

/** Referencia de quitar el límite de una categoría. */
internal fun noLimit(category: String) = call(AssistantToolNames.SET_LIMIT, "categoria" to category, "quitar" to true)

/** Respuesta correcta cuando falta información: preguntar sin llamar a herramientas. */
internal val ASK = ModelReply.Text("¿Cuánto fue?")

private val EAT = setOf("Comer fuera", "Alimentación")

/** Todo lo que se puede mirar para afinar: lo básico, las reservadas que ya se vieron y las variadas. */
val ASSISTANT_EVAL_CASES: List<EvalCase> get() = ASSISTANT_BASIC_CASES + ASSISTANT_RETIRED_HOLDOUT_CASES + ASSISTANT_VARIETY_CASES

/**
 * Batería en español que recorre todas las funciones del asistente.
 *
 * Todos los datos son ficticios. En las creaciones varios movimientos se numeran por importe
 * ascendente (`mov1` es el más barato), que es como los ordena [snapshot]. La categoría de los
 * ingresos se ignora: ninguna de las predeterminadas encaja de forma inequívoca.
 */
private val ASSISTANT_BASIC_CASES: List<EvalCase> = listOf(
    // Gastos sueltos.
    EvalCase("gasto-01", EvalFeature.EXPENSE, "He gastado 12,50 € en el Mercadona",
        movements(TODAY, mov("gasto", "12.50", "Alimentación", "Mercadona"))),
    EvalCase("gasto-02", EvalFeature.EXPENSE, "Gasolina 45 euros",
        movements(TODAY, mov("gasto", "45", "Combustible"))),
    EvalCase("gasto-03", EvalFeature.EXPENSE, "Ayer cené fuera y me costó 32,40",
        movements(YESTERDAY, mov("gasto", "32.40", "Comer fuera"))),
    EvalCase("gasto-04", EvalFeature.EXPENSE, "Me he comprado un portátil de 1.249,99 €",
        movements(TODAY, mov("gasto", "1249.99", "Tecnología"))),
    EvalCase("gasto-05", EvalFeature.EXPENSE, "taxi 8 pavos",
        movements(TODAY, mov("gasto", "8", "Transporte"))),
    EvalCase("gasto-06", EvalFeature.EXPENSE, "Farmacia 6,75",
        movements(TODAY, mov("gasto", "6.75", "Salud"))),
    // Ingresos.
    EvalCase("ingreso-01", EvalFeature.INCOME, "Me han ingresado la nómina, 1850 euros",
        movements(TODAY, mov("ingreso", "1850", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("ingreso-02", EvalFeature.INCOME, "Mi hermano me ha devuelto 20 € de la cena",
        movements(TODAY, mov("ingreso", "20", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("ingreso-03", EvalFeature.INCOME, "Vendí la bici por 150",
        movements(TODAY, mov("ingreso", "150", "Otros")), ignored = setOf("mov1.categoria")),
    // Varios movimientos en un mensaje.
    EvalCase("varios-01", EvalFeature.SEVERAL, "Café 1,80 y tostada 2,50",
        movements(TODAY, mov("gasto", "1.80", "Comer fuera"), mov("gasto", "2.50", "Comer fuera")),
        accepted = mapOf("mov1.categoria" to EAT, "mov2.categoria" to EAT)),
    EvalCase("varios-02", EvalFeature.SEVERAL, "Hoy 30 en gasolina y ayer 15 en el cine",
        movements(TODAY, mov("gasto", "15", "Ocio", fecha = YESTERDAY), mov("gasto", "30", "Combustible"))),
    EvalCase("varios-03", EvalFeature.SEVERAL, "Cobré 200 por un trabajo extra y gasté 60 en la compra",
        movements(TODAY, mov("gasto", "60", "Alimentación"), mov("ingreso", "200", "Otros")),
        ignored = setOf("mov2.categoria")),
    EvalCase("varios-04", EvalFeature.SEVERAL, "El sábado: 25 de cena, 12 de copas y 6 de taxi",
        movements(SATURDAY, mov("gasto", "6", "Transporte"), mov("gasto", "12", "Ocio"), mov("gasto", "25", "Comer fuera")),
        accepted = mapOf("mov2.categoria" to setOf("Ocio", "Comer fuera"))),
    // Fechas relativas.
    EvalCase("fechas-01", EvalFeature.DATES, "El martes pagué 9,99 en Amazon",
        movements("2026-12-08", mov("gasto", "9.99", "Otros", "Amazon")),
        accepted = mapOf("mov1.categoria" to setOf("Tecnología", "Ocio"))),
    EvalCase("fechas-02", EvalFeature.DATES, "Anteayer gasté 40 en el súper",
        movements(SATURDAY, mov("gasto", "40", "Alimentación"))),
    EvalCase("fechas-03", EvalFeature.DATES, "El día 3 pagué 55 de luz",
        movements("2026-12-03", mov("gasto", "55", "Vivienda"))),
    // Reglas mensuales.
    EvalCase("mensual-01", EvalFeature.MONTHLY, "Netflix me cobra 12,99 cada mes el día 5",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "12.99", "dia_del_mes" to 5, "categoria" to "Ocio", "nota" to "Netflix")),
    EvalCase("mensual-02", EvalFeature.MONTHLY, "Pago 750 de alquiler el día 1 de cada mes",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "750", "dia_del_mes" to 1, "categoria" to "Vivienda")),
    EvalCase("mensual-03", EvalFeature.MONTHLY, "Cobro la nómina de 1.850 € el día 28 de cada mes",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "ingreso", "importe" to "1850", "dia_del_mes" to 28, "categoria" to "Otros"),
        ignored = setOf("categoria")),
    EvalCase("mensual-04", EvalFeature.MONTHLY, "Añade el gimnasio, 35 euros al mes, se cobra el 10",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "35", "dia_del_mes" to 10, "categoria" to "Salud"),
        accepted = mapOf("categoria" to setOf("Ocio"))),
    // Borrar reglas mensuales.
    EvalCase("borrar-mensual-01", EvalFeature.DELETE_MONTHLY, "Quita la suscripción de Netflix",
        call(AssistantToolNames.DELETE_MONTHLY, "buscar_texto" to "Netflix")),
    EvalCase("borrar-mensual-02", EvalFeature.DELETE_MONTHLY, "Me equivoqué al crear el gimnasio mensual, bórralo",
        call(AssistantToolNames.DELETE_MONTHLY, "buscar_texto" to "gimnasio")),
    // Editar movimientos pasados.
    EvalCase("editar-01", EvalFeature.EDIT, "El cine de ayer no fueron 15, fueron 12",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "cine", "buscar_fecha" to YESTERDAY, "buscar_importe" to "15", "nuevo_importe" to "12"),
        optional = setOf("buscar_fecha", "buscar_importe")),
    EvalCase("editar-02", EvalFeature.EDIT, "Cambia la categoría de lo de Amazon a Tecnología",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "Amazon", "nueva_categoria" to "Tecnología")),
    EvalCase("editar-03", EvalFeature.EDIT, "La gasolina de hoy en realidad fue ayer",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "gasolina", "buscar_fecha" to TODAY, "nueva_fecha" to YESTERDAY),
        optional = setOf("buscar_fecha")),
    EvalCase("editar-04", EvalFeature.EDIT, "Los 20 euros de mi hermano eran un gasto, no un ingreso",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "hermano", "buscar_importe" to "20", "buscar_tipo" to "ingreso", "nuevo_tipo" to "gasto"),
        optional = setOf("buscar_texto", "buscar_importe", "buscar_tipo")),
    // Borrar un movimiento.
    EvalCase("borrar-01", EvalFeature.DELETE, "Borra el taxi de ayer",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "taxi", "buscar_fecha" to YESTERDAY)),
    EvalCase("borrar-02", EvalFeature.DELETE, "Elimina el gasto de 9,99 de Amazon",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "Amazon", "buscar_importe" to "9.99", "buscar_tipo" to "gasto"),
        optional = setOf("buscar_importe", "buscar_tipo")),
    // Borrar varios a la vez.
    EvalCase("borrar-varios-01", EvalFeature.DELETE_MANY, "Borra todos los gastos de hoy",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to TODAY, "buscar_tipo" to "gasto")),
    EvalCase("borrar-varios-02", EvalFeature.DELETE_MANY, "Elimina los gastos del día 10",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to "2026-12-10", "buscar_tipo" to "gasto")),
    EvalCase("borrar-varios-03", EvalFeature.DELETE_MANY, "Borra todos los movimientos de ayer",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to YESTERDAY)),
    EvalCase("borrar-varios-04", EvalFeature.DELETE_MANY, "Quita todos los ingresos del sábado",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to SATURDAY, "buscar_tipo" to "ingreso")),
    // Categorías.
    EvalCase("categoria-01", EvalFeature.CREATE_CATEGORY, "Crea una categoría para el pan",
        call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "Pan", "emoji" to "🍞")),
    EvalCase("categoria-02", EvalFeature.CREATE_CATEGORY, "Añade la categoría Mascotas",
        call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "Mascotas", "emoji" to "🐶")),
    EvalCase("categoria-03", EvalFeature.CREATE_CATEGORY, "Quiero una categoría nueva llamada Regalos con el emoji 🎁",
        call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "Regalos", "emoji" to "🎁"),
        accepted = mapOf("emoji" to setOf("🎁"))),
    EvalCase("borrar-categoria-01", EvalFeature.DELETE_CATEGORY, "Elimina la categoría Combustible",
        call(AssistantToolNames.DELETE_CATEGORY, "nombre" to "Combustible")),
    EvalCase("borrar-categoria-02", EvalFeature.DELETE_CATEGORY, "Ya no quiero la categoría de tecnología",
        call(AssistantToolNames.DELETE_CATEGORY, "nombre" to "Tecnología")),
    // Ajuste de saldo: el modelo solo da el saldo real.
    EvalCase("saldo-01", EvalFeature.ADJUST_BALANCE, "En realidad tengo 1.523,40 € en el banco, cuadra el saldo",
        call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "1523.40")),
    EvalCase("saldo-02", EvalFeature.ADJUST_BALANCE, "Mi saldo real es de 80 euros, ajústalo",
        call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "80")),
    EvalCase("saldo-03", EvalFeature.ADJUST_BALANCE, "Estoy en números rojos, tengo -45,20. Ajusta el saldo",
        call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "-45.20")),
    // Preguntas sobre lo guardado: el modelo solo dice qué dato y con qué palabras.
    EvalCase("consulta-01", EvalFeature.ASK, "¿Cuánto he gastado este mes?", ask(QuestionMetric.SPENT)),
    EvalCase("consulta-02", EvalFeature.ASK, "¿Cuánto gasté en comer fuera en noviembre?", ask(QuestionMetric.SPENT, "Comer fuera")),
    EvalCase("consulta-03", EvalFeature.ASK, "¿Cuánto llevo gastado en café esta semana?", ask(QuestionMetric.SPENT, "café")),
    EvalCase("consulta-04", EvalFeature.ASK, "¿Cuánto dinero tengo ahora?", ask(QuestionMetric.BALANCE_NOW)),
    EvalCase("consulta-05", EvalFeature.ASK, "¿En qué he gastado más este mes?", ask(QuestionMetric.BY_CATEGORY)),
    EvalCase("consulta-06", EvalFeature.ASK, "¿Cuál fue mi mayor gasto del mes pasado?", ask(QuestionMetric.LARGEST)),
    EvalCase("consulta-07", EvalFeature.ASK, "¿Cuándo fue la última vez que eché gasolina?", ask(QuestionMetric.LATEST, "gasolina"),
        accepted = mapOf("buscar_texto" to setOf("Combustible"))),
    EvalCase("consulta-08", EvalFeature.ASK, "¿Cuánto me ingresaron en octubre?", ask(QuestionMetric.RECEIVED)),
    EvalCase("consulta-09", EvalFeature.ASK, "¿Cuánto me ha sobrado este mes?", ask(QuestionMetric.LEFT_OVER)),
    EvalCase("consulta-10", EvalFeature.ASK, "Dime lo que gasté en Mercadona el mes pasado", ask(QuestionMetric.SPENT, "Mercadona"),
        accepted = mapOf("buscar_texto" to setOf("Alimentación"))),
    // Falta información o no es una petición: preguntar sin inventar.
    EvalCase("pregunta-01", EvalFeature.QUESTION, "He gastado dinero en el súper", ASK),
    EvalCase("pregunta-02", EvalFeature.QUESTION, "Apunta lo del cine", ASK),
    EvalCase("pregunta-03", EvalFeature.QUESTION, "¿Qué tiempo hará mañana?", ASK),
    // Límites mensuales por categoría, y dos frases parecidas que no lo son.
    EvalCase("limite-01", EvalFeature.LIMIT, "Ponme un límite de 250 € al mes en alimentación", limit("Alimentación", "250")),
    EvalCase("limite-02", EvalFeature.LIMIT, "Sube el límite de ocio a 300", limit("Ocio", "300")),
    EvalCase("limite-03", EvalFeature.LIMIT, "Quita el límite de ocio", noLimit("Ocio")),
    EvalCase("limite-04", EvalFeature.LIMIT, "¿Cuánto me queda para comida?", ask(QuestionMetric.LIMIT, "Alimentación"),
        accepted = mapOf("buscar_texto" to setOf("comida"))),
    EvalCase("limite-05", EvalFeature.LIMIT, "Límite de transporte: 60 euros", limit("Transporte", "60")),
    EvalCase("limite-06", EvalFeature.LIMIT, "Quiero gastar como máximo 100 al mes en comer fuera", limit("Comer fuera", "100")),
    EvalCase("limite-07", EvalFeature.LIMIT, "¿Qué límites tengo?", ask(QuestionMetric.LIMIT)),
    EvalCase("limite-08", EvalFeature.LIMIT, "Pago 250 al mes de la compra, el día 1",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "250", "dia_del_mes" to 1, "categoria" to "Alimentación")),
    EvalCase("limite-09", EvalFeature.LIMIT, "He gastado 30 en ocio", movements(TODAY, mov("gasto", "30", "Ocio"))),
)
