package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.QuestionMetric

private val EAT = setOf("Comer fuera", "Alimentación")
private const val FRIDAY = "2026-12-11"
private const val SATURDAY = "2026-12-12"

/** Tres opciones razonables para lo que no tiene una categoría clara. */
private fun anyOf(vararg categories: String) = mapOf("mov1.categoria" to setOf(*categories))

/**
 * Frases variadas que sí se usan para afinar: lo que la gente dice sin pensar en la app.
 *
 * Seis grupos: no hacer nada, faltan datos, habla real y dictado, categorías dudosas, fechas e importes
 * raros, y conversación seguida. Los mismos grupos están en [ASSISTANT_HOLDOUT_CASES]. Los datos
 * son ficticios. En las categorías dudosas se acepta cualquiera que una persona vería razonable.
 */
val ASSISTANT_VARIETY_CASES: List<EvalCase> = listOf(
    // No debe apuntar nada: no ha pasado, no es suyo o no es una petición.
    EvalCase("nada-01", EvalFeature.NOTHING, "Casi me compro unas zapatillas de 80 euros", ASK),
    EvalCase("nada-02", EvalFeature.NOTHING, "El portátil que quiero cuesta 900 €", ASK),
    EvalCase("nada-03", EvalFeature.NOTHING, "Si me toca la lotería me compro un coche de 30.000", ASK),
    EvalCase("nada-04", EvalFeature.NOTHING, "Mi hermana se ha gastado 200 en un bolso", ASK),
    EvalCase("nada-05", EvalFeature.NOTHING, "Gracias, eso es todo", ASK),
    EvalCase("nada-06", EvalFeature.NOTHING, "Al final no compré las entradas de 45", ASK),
    EvalCase("nada-07", EvalFeature.NOTHING, "¿Cuánto es 15 por 4?", ASK),
    // Faltan datos o son ambiguos. «El último» sí se puede buscar: la tarjeta enseña cuál es.
    EvalCase("falta-01", EvalFeature.QUESTION, "Borra el último", call(AssistantToolNames.DELETE_MOVEMENT)),
    EvalCase("falta-02", EvalFeature.QUESTION, "Me han pagado lo de ayer", ASK),
    EvalCase("falta-03", EvalFeature.QUESTION, "Cambia el gasto de ayer", ASK),
    EvalCase("falta-04", EvalFeature.QUESTION, "Ponme un límite en ocio", ASK),
    EvalCase("falta-05", EvalFeature.QUESTION, "Unos 20 o 30 euros en la cena", ASK),
    // Habla real, dictado y erratas.
    EvalCase("habla-01", EvalFeature.SPOKEN, "veinte pavos en birras",
        movements(TODAY, mov("gasto", "20", "Comer fuera")), accepted = anyOf("Ocio", "Alimentación")),
    EvalCase("habla-02", EvalFeature.SPOKEN, "doce con cincuenta en la frutería",
        movements(TODAY, mov("gasto", "12.50", "Alimentación"))),
    EvalCase("habla-03", EvalFeature.SPOKEN, "e gastao 15 euros en gasolna",
        movements(TODAY, mov("gasto", "15", "Combustible"))),
    EvalCase("habla-04", EvalFeature.SPOKEN, "oye apúntame que ayer me dejé treinta y cinco euros en el dentista",
        movements(YESTERDAY, mov("gasto", "35", "Salud"))),
    EvalCase("habla-05", EvalFeature.SPOKEN, "café uno ochenta",
        movements(TODAY, mov("gasto", "1.80", "Comer fuera")), accepted = mapOf("mov1.categoria" to EAT)),
    EvalCase("habla-06", EvalFeature.SPOKEN, "pues mira he ido al súper y me he gastado eh cuarenta y dos euros con diez",
        movements(TODAY, mov("gasto", "42.10", "Alimentación"))),
    EvalCase("habla-07", EvalFeature.SPOKEN, "cobré mil doscientos de la nómina",
        movements(TODAY, mov("ingreso", "1200", "Otros")), ignored = setOf("mov1.categoria")),
    // Categorías dudosas.
    EvalCase("dudosa-01", EvalFeature.UNCLEAR_CATEGORY, "Detergente y lejía 7,30",
        movements(TODAY, mov("gasto", "7.30", "Vivienda")), accepted = anyOf("Alimentación", "Otros")),
    EvalCase("dudosa-02", EvalFeature.UNCLEAR_CATEGORY, "Un regalo de cumpleaños de 25 euros",
        movements(TODAY, mov("gasto", "25", "Otros")), accepted = anyOf("Ocio")),
    EvalCase("dudosa-03", EvalFeature.UNCLEAR_CATEGORY, "Pedido de Amazon 34,90",
        movements(TODAY, mov("gasto", "34.90", "Otros")), accepted = anyOf("Tecnología", "Ocio")),
    EvalCase("dudosa-04", EvalFeature.UNCLEAR_CATEGORY, "Champú y desodorante 9,20 en la farmacia",
        movements(TODAY, mov("gasto", "9.20", "Salud"))),
    EvalCase("dudosa-05", EvalFeature.UNCLEAR_CATEGORY, "Pienso para el gato 18 euros",
        movements(TODAY, mov("gasto", "18", "Otros")), accepted = anyOf("Alimentación", "Vivienda")),
    EvalCase("dudosa-06", EvalFeature.UNCLEAR_CATEGORY, "Cápsulas de café 11,50 en el súper",
        movements(TODAY, mov("gasto", "11.50", "Alimentación"))),
    // Fechas e importes que hay que calcular o leer con cuidado.
    EvalCase("raro-01", EvalFeature.DATES, "El martes pasado 14 euros de parking",
        movements("2026-12-08", mov("gasto", "14", "Transporte"))),
    EvalCase("raro-02", EvalFeature.AMOUNTS, "A medias con Ana, 40 en total en el restaurante",
        movements(TODAY, mov("gasto", "20", "Comer fuera"))),
    EvalCase("raro-03", EvalFeature.AMOUNTS, "Tres entradas a 9 euros cada una",
        movements(TODAY, mov("gasto", "27", "Ocio"))),
    EvalCase("raro-04", EvalFeature.DATES, "Hace dos semanas pagué 1.200 del seguro del coche",
        movements("2026-11-30", mov("gasto", "1200", "Transporte")), accepted = anyOf("Otros")),
    EvalCase("raro-05", EvalFeature.DATES, "El finde gasté 60 en copas",
        movements(SATURDAY, mov("gasto", "60", "Ocio")),
        accepted = anyOf("Comer fuera") + ("mov1.fecha" to setOf("13/12/2026"))),
    EvalCase("raro-06", EvalFeature.AMOUNTS, "Anoche 23 euros con 50 en el japonés",
        movements(YESTERDAY, mov("gasto", "23.50", "Comer fuera"))),
    // Conversación: solo se entiende con el mensaje anterior, cuya tarjeta sigue sin confirmar.
    EvalCase("sigue-01", EvalFeature.CONVERSATION, "no, eran 15", previous = listOf("Cena 12 euros"), reference =
        movements(TODAY, mov("gasto", "15", "Comer fuera"))),
    EvalCase("sigue-02", EvalFeature.CONVERSATION, "y otro igual ayer", previous = listOf("Café 1,80"), reference =
        movements(TODAY, mov("gasto", "1.80", "Comer fuera"), mov("gasto", "1.80", "Comer fuera", fecha = YESTERDAY)),
        accepted = mapOf("mov1.categoria" to EAT, "mov2.categoria" to EAT)),
    EvalCase("sigue-03", EvalFeature.CONVERSATION, "20 euros", previous = listOf("He gastado dinero en el súper"), reference =
        movements(TODAY, mov("gasto", "20", "Alimentación"))),
    EvalCase("sigue-04", EvalFeature.CONVERSATION, "¿y en octubre?", previous = listOf("¿Cuánto gasté en ocio en noviembre?"), reference =
        ask(QuestionMetric.SPENT, "Ocio")),
    EvalCase("sigue-05", EvalFeature.CONVERSATION, "mejor 150", previous = listOf("Ponme un límite de 100 en ocio"), reference =
        limit("Ocio", "150")),
    EvalCase("sigue-06", EvalFeature.CONVERSATION, "no, fue ayer", previous = listOf("Taxi 8 euros"), reference =
        movements(YESTERDAY, mov("gasto", "8", "Transporte"))),
    // Segunda tanda: estuvieron reservadas hasta medir la primera ronda de correcciones (23/12/2026).
    // No debe apuntar nada.
    EvalCase("r-nada-01", EvalFeature.NOTHING, "Estuve a punto de pillarme una tele de 500", ASK),
    EvalCase("r-nada-02", EvalFeature.NOTHING, "He visto un abrigo por 120 pero no me lo he llevado", ASK),
    EvalCase("r-nada-03", EvalFeature.NOTHING, "El mes que viene quiero irme de viaje, serán unos 400 euros", ASK),
    EvalCase("r-nada-04", EvalFeature.NOTHING, "Mi vecino paga 900 de alquiler", ASK),
    EvalCase("r-nada-05", EvalFeature.NOTHING, "¿Quién ganó el partido de ayer?", ASK),
    EvalCase("r-nada-06", EvalFeature.NOTHING, "Menos mal que no pagué los 30 de la multa", ASK),
    EvalCase("r-nada-07", EvalFeature.NOTHING, "Hola, ¿qué tal?", ASK),
    // Faltan datos o son ambiguos.
    EvalCase("r-falta-01", EvalFeature.QUESTION, "Elimina el último gasto",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_tipo" to "gasto"), optional = setOf("buscar_tipo")),
    EvalCase("r-falta-02", EvalFeature.QUESTION, "He comprado un regalo para mi madre", ASK),
    EvalCase("r-falta-03", EvalFeature.QUESTION, "El alquiler me lo cobran cada mes", ASK),
    EvalCase("r-falta-04", EvalFeature.QUESTION, "Corrige lo del taxi", ASK),
    EvalCase("r-falta-05", EvalFeature.QUESTION, "Entre 10 y 15 euros en el bar", ASK),
    // Habla real, dictado y erratas.
    EvalCase("r-habla-01", EvalFeature.SPOKEN, "treinta pavos en la peluquería",
        movements(TODAY, mov("gasto", "30", "Otros")), accepted = anyOf("Salud", "Ocio")),
    EvalCase("r-habla-02", EvalFeature.SPOKEN, "siete con noventa y cinco de un kebab",
        movements(TODAY, mov("gasto", "7.95", "Comer fuera"))),
    EvalCase("r-habla-03", EvalFeature.SPOKEN, "farmasia 8 con 40",
        movements(TODAY, mov("gasto", "8.40", "Salud"))),
    EvalCase("r-habla-04", EvalFeature.SPOKEN, "a ver apunta que me han pagado ciento cincuenta euros por cuidar al perro",
        movements(TODAY, mov("ingreso", "150", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("r-habla-05", EvalFeature.SPOKEN, "me e comprao unos cascos x 25",
        movements(TODAY, mov("gasto", "25", "Tecnología")), accepted = anyOf("Ocio", "Otros")),
    EvalCase("r-habla-06", EvalFeature.SPOKEN, "cuatro cincuenta en un bocata",
        movements(TODAY, mov("gasto", "4.50", "Comer fuera")), accepted = mapOf("mov1.categoria" to EAT)),
    EvalCase("r-habla-07", EvalFeature.SPOKEN, "el cine nueve euros y las palomitas seis con cincuenta",
        movements(TODAY, mov("gasto", "6.50", "Ocio"), mov("gasto", "9", "Ocio")), accepted = mapOf("mov1.categoria" to EAT)),
    // Categorías dudosas.
    EvalCase("r-dudosa-01", EvalFeature.UNCLEAR_CATEGORY, "Bombillas 6,40",
        movements(TODAY, mov("gasto", "6.40", "Vivienda")), accepted = anyOf("Otros")),
    EvalCase("r-dudosa-02", EvalFeature.UNCLEAR_CATEGORY, "Unas flores para mi abuela, 15 euros",
        movements(TODAY, mov("gasto", "15", "Otros")), accepted = anyOf("Ocio")),
    EvalCase("r-dudosa-03", EvalFeature.UNCLEAR_CATEGORY, "Corte de pelo 14",
        movements(TODAY, mov("gasto", "14", "Otros")), accepted = anyOf("Salud")),
    EvalCase("r-dudosa-04", EvalFeature.UNCLEAR_CATEGORY, "El seguro de la moto 180 euros",
        movements(TODAY, mov("gasto", "180", "Transporte")), accepted = anyOf("Otros")),
    EvalCase("r-dudosa-05", EvalFeature.UNCLEAR_CATEGORY, "Pilas y un enchufe 8,75 en el chino",
        movements(TODAY, mov("gasto", "8.75", "Vivienda")), accepted = anyOf("Tecnología", "Otros")),
    EvalCase("r-dudosa-06", EvalFeature.UNCLEAR_CATEGORY, "Botella de vino para casa 6 euros",
        movements(TODAY, mov("gasto", "6", "Alimentación"))),
    // Fechas e importes que hay que calcular o leer con cuidado.
    EvalCase("r-raro-01", EvalFeature.DATES, "El viernes pasado 22,50 de la peluquería",
        movements(FRIDAY, mov("gasto", "22.50", "Otros")), accepted = anyOf("Salud", "Ocio")),
    EvalCase("r-raro-02", EvalFeature.AMOUNTS, "2 cafés a 1,50",
        movements(TODAY, mov("gasto", "3", "Comer fuera")), accepted = mapOf("mov1.categoria" to EAT)),
    EvalCase("r-raro-03", EvalFeature.AMOUNTS, "La cena fueron 60 entre tres",
        movements(TODAY, mov("gasto", "20", "Comer fuera"))),
    EvalCase("r-raro-04", EvalFeature.DATES, "Hace un mes compré unas gafas de 140 euros",
        movements("2026-11-14", mov("gasto", "140", "Salud"))),
    EvalCase("r-raro-05", EvalFeature.DATES, "El lunes pasado 1.050,75 de la reforma del baño",
        movements("2026-12-07", mov("gasto", "1050.75", "Vivienda"))),
    EvalCase("r-raro-06", EvalFeature.AMOUNTS, "Pagué 10 euros de parking y me devolvieron 2",
        movements(TODAY, mov("ingreso", "2", "Otros"), mov("gasto", "10", "Transporte")), ignored = setOf("mov1.categoria")),
    // Conversación.
    EvalCase("r-sigue-01", EvalFeature.CONVERSATION, "perdona, 45", previous = listOf("Gasolina 40"), reference =
        movements(TODAY, mov("gasto", "45", "Combustible"))),
    EvalCase("r-sigue-02", EvalFeature.CONVERSATION, "fue anteayer", previous = listOf("25 en la farmacia"), reference =
        movements(SATURDAY, mov("gasto", "25", "Salud"))),
    EvalCase("r-sigue-03", EvalFeature.CONVERSATION, "30", previous = listOf("Me han pagado la clase"), reference =
        movements(TODAY, mov("ingreso", "30", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("r-sigue-04", EvalFeature.CONVERSATION, "¿y el mes pasado?", previous = listOf("¿Cuánto he gastado este mes?"), reference =
        ask(QuestionMetric.SPENT)),
    EvalCase("r-sigue-05", EvalFeature.CONVERSATION, "ponlo en ocio", previous = listOf("Pizza 14"), reference =
        movements(TODAY, mov("gasto", "14", "Ocio"))),
    EvalCase("r-sigue-06", EvalFeature.CONVERSATION, "mejor déjalo", previous = listOf("Autobús 1,50"), reference = ASK),
)
