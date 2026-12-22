package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.QuestionMetric

private const val THURSDAY = "2026-12-10"
private const val FRIDAY = "2026-12-11"

/**
 * Frases reservadas: miden si las mejoras valen para frases nuevas.
 *
 * Se escribieron antes de tocar instrucciones y reglas, y no se usan para afinar: si una falla, se
 * informa, pero no se añade una regla para ella. Si algún día se afina con estas frases, hay que
 * pasarlas a [ASSISTANT_EVAL_CASES] y escribir otras.
 */
val ASSISTANT_HOLDOUT_CASES: List<EvalCase> = listOf(
    // Gastos.
    EvalCase("nueva-gasto-01", EvalFeature.EXPENSE, "Me he dejado 23,80 en la pescadería",
        movements(TODAY, mov("gasto", "23.80", "Alimentación"))),
    EvalCase("nueva-gasto-02", EvalFeature.EXPENSE, "El dentista me ha cobrado 70 euros",
        movements(TODAY, mov("gasto", "70", "Salud"))),
    EvalCase("nueva-gasto-03", EvalFeature.EXPENSE, "Billete de tren 14,60",
        movements(TODAY, mov("gasto", "14.60", "Transporte"))),
    EvalCase("nueva-gasto-04", EvalFeature.EXPENSE, "Unos auriculares por 39,90",
        movements(TODAY, mov("gasto", "39.90", "Tecnología"))),
    EvalCase("nueva-gasto-05", EvalFeature.EXPENSE, "Veinte euros de gasolina",
        movements(TODAY, mov("gasto", "20", "Combustible"))),
    // Ingresos.
    EvalCase("nueva-ingreso-01", EvalFeature.INCOME, "Me ha tocado la lotería, 50 euros",
        movements(TODAY, mov("ingreso", "50", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("nueva-ingreso-02", EvalFeature.INCOME, "Hacienda me ha devuelto 312,45 €",
        movements(TODAY, mov("ingreso", "312.45", "Otros")), ignored = setOf("mov1.categoria")),
    EvalCase("nueva-ingreso-03", EvalFeature.INCOME, "Mi jefa me ha pagado 90 de horas extra",
        movements(TODAY, mov("ingreso", "90", "Otros")), ignored = setOf("mov1.categoria")),
    // Varios.
    EvalCase("nueva-varios-01", EvalFeature.SEVERAL, "Pan 1,20, fruta 4,75 y detergente 3,60",
        movements(TODAY, mov("gasto", "1.20", "Alimentación"), mov("gasto", "3.60", "Vivienda"), mov("gasto", "4.75", "Alimentación")),
        accepted = mapOf("mov2.categoria" to setOf("Alimentación", "Otros"))),
    EvalCase("nueva-varios-02", EvalFeature.SEVERAL, "El viernes 18 de pizza y 9 de bolera",
        movements(FRIDAY, mov("gasto", "9", "Ocio"), mov("gasto", "18", "Comer fuera"))),
    EvalCase("nueva-varios-03", EvalFeature.SEVERAL, "Me han pagado 300 por unas clases y he pagado 45 de internet",
        movements(TODAY, mov("gasto", "45", "Vivienda"), mov("ingreso", "300", "Otros")),
        ignored = setOf("mov2.categoria"), accepted = mapOf("mov1.categoria" to setOf("Tecnología"))),
    EvalCase("nueva-varios-04", EvalFeature.SEVERAL, "Ayer 7,50 en el parking y hoy 22 en una camiseta",
        movements(TODAY, mov("gasto", "7.50", "Transporte", fecha = YESTERDAY), mov("gasto", "22", "Otros")),
        ignored = setOf("mov2.categoria")),
    // Fechas.
    EvalCase("nueva-fechas-01", EvalFeature.DATES, "El jueves compré unas entradas de concierto por 48",
        movements(THURSDAY, mov("gasto", "48", "Ocio"))),
    EvalCase("nueva-fechas-02", EvalFeature.DATES, "Hace tres días gasté 16,30 en la frutería",
        movements(FRIDAY, mov("gasto", "16.30", "Alimentación"))),
    EvalCase("nueva-fechas-03", EvalFeature.DATES, "El 2 de diciembre pagué 64 de agua",
        movements("2026-12-02", mov("gasto", "64", "Vivienda"))),
    EvalCase("nueva-fechas-04", EvalFeature.DATES, "El día 9 me costó 27 la cena",
        movements("2026-12-09", mov("gasto", "27", "Comer fuera"))),
    // Mensuales.
    EvalCase("nueva-mensual-01", EvalFeature.MONTHLY, "Spotify 10,99 todos los meses el día 20",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "10.99", "dia_del_mes" to 20, "categoria" to "Ocio")),
    EvalCase("nueva-mensual-02", EvalFeature.MONTHLY, "El seguro del coche son 42 al mes, lo pasan el día 3",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "gasto", "importe" to "42", "dia_del_mes" to 3, "categoria" to "Transporte"),
        accepted = mapOf("categoria" to setOf("Otros"))),
    EvalCase("nueva-mensual-03", EvalFeature.MONTHLY, "Mis padres me dan 100 euros el día 15 de cada mes",
        call(AssistantToolNames.CREATE_MONTHLY, "tipo" to "ingreso", "importe" to "100", "dia_del_mes" to 15, "categoria" to "Otros"),
        ignored = setOf("categoria")),
    // Borrar mensuales.
    EvalCase("nueva-borrar-mensual-01", EvalFeature.DELETE_MONTHLY, "Ya no pago Spotify todos los meses, elimínalo",
        call(AssistantToolNames.DELETE_MONTHLY, "buscar_texto" to "Spotify")),
    EvalCase("nueva-borrar-mensual-02", EvalFeature.DELETE_MONTHLY, "Borra el gasto mensual del seguro",
        call(AssistantToolNames.DELETE_MONTHLY, "buscar_texto" to "seguro")),
    // Editar.
    EvalCase("nueva-editar-01", EvalFeature.EDIT, "El tren de ayer costó 16, no 14,60",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "tren", "buscar_fecha" to YESTERDAY, "buscar_importe" to "14.60", "nuevo_importe" to "16"),
        optional = setOf("buscar_fecha", "buscar_importe")),
    EvalCase("nueva-editar-02", EvalFeature.EDIT, "Pon lo de la bolera en Ocio",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "bolera", "nueva_categoria" to "Ocio")),
    EvalCase("nueva-editar-03", EvalFeature.EDIT, "La cena del viernes fue el jueves",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "cena", "buscar_fecha" to FRIDAY, "nueva_fecha" to THURSDAY),
        optional = setOf("buscar_fecha")),
    EvalCase("nueva-editar-04", EvalFeature.EDIT, "Cambia el importe de la farmacia a 8,20",
        call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "farmacia", "nuevo_importe" to "8.20")),
    // Borrar uno.
    EvalCase("nueva-borrar-01", EvalFeature.DELETE, "Quita la pizza del viernes",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "pizza", "buscar_fecha" to FRIDAY)),
    EvalCase("nueva-borrar-02", EvalFeature.DELETE, "Borra el último café",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "café")),
    EvalCase("nueva-borrar-03", EvalFeature.DELETE, "Elimina lo de la camiseta de 22 euros",
        call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "camiseta", "buscar_importe" to "22"),
        optional = setOf("buscar_importe")),
    // Borrar varios.
    EvalCase("nueva-borrar-varios-01", EvalFeature.DELETE_MANY, "Elimina todo lo de ayer",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to YESTERDAY)),
    EvalCase("nueva-borrar-varios-02", EvalFeature.DELETE_MANY, "Borra todos los ingresos de hoy",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to TODAY, "buscar_tipo" to "ingreso")),
    EvalCase("nueva-borrar-varios-03", EvalFeature.DELETE_MANY, "Quita los gastos del jueves",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to THURSDAY, "buscar_tipo" to "gasto")),
    EvalCase("nueva-borrar-varios-04", EvalFeature.DELETE_MANY, "Borra todos los cafés",
        call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_texto" to "café")),
    // Categorías.
    EvalCase("nueva-categoria-01", EvalFeature.CREATE_CATEGORY, "Créame una categoría de Viajes ✈️",
        call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "Viajes", "emoji" to "✈️")),
    EvalCase("nueva-categoria-02", EvalFeature.CREATE_CATEGORY, "Necesito una categoría para los niños",
        call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "Niños", "emoji" to "👶"),
        accepted = mapOf("nombre" to setOf("Los niños"))),
    EvalCase("nueva-borrar-categoria-01", EvalFeature.DELETE_CATEGORY, "Borra la categoría Ocio",
        call(AssistantToolNames.DELETE_CATEGORY, "nombre" to "Ocio")),
    // Saldo.
    EvalCase("nueva-saldo-01", EvalFeature.ADJUST_BALANCE, "He contado y tengo 412,30 euros, corrige el saldo",
        call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "412.30")),
    EvalCase("nueva-saldo-02", EvalFeature.ADJUST_BALANCE, "Ajusta el saldo a 1.000 euros",
        call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "1000")),
    // Consultas.
    EvalCase("nueva-consulta-01", EvalFeature.ASK, "¿Cuánto me he gastado en restaurantes este año?",
        ask(QuestionMetric.SPENT, "restaurantes"), accepted = mapOf("buscar_texto" to setOf("Comer fuera"))),
    EvalCase("nueva-consulta-02", EvalFeature.ASK, "¿Cuál es el gasto más alto de la semana pasada?", ask(QuestionMetric.LARGEST)),
    EvalCase("nueva-consulta-03", EvalFeature.ASK, "¿Cuánto dinero me queda?", ask(QuestionMetric.BALANCE_NOW)),
    EvalCase("nueva-consulta-04", EvalFeature.ASK, "¿En qué se me va el dinero?", ask(QuestionMetric.BY_CATEGORY)),
    // Falta algo o no es de Luma.
    EvalCase("nueva-pregunta-01", EvalFeature.QUESTION, "Ayer compré pan", ASK),
    EvalCase("nueva-pregunta-02", EvalFeature.QUESTION, "Borra", ASK),
    EvalCase("nueva-pregunta-03", EvalFeature.QUESTION, "Cuéntame un chiste", ASK),
    // Límites por categoría.
    EvalCase("nueva-limite-01", EvalFeature.LIMIT, "No quiero gastar más de 120 euros al mes en ocio", limit("Ocio", "120")),
    EvalCase("nueva-limite-02", EvalFeature.LIMIT, "Tope de 80 € para transporte", limit("Transporte", "80")),
    EvalCase("nueva-limite-03", EvalFeature.LIMIT, "Elimina el tope de transporte", noLimit("Transporte")),
    EvalCase("nueva-limite-04", EvalFeature.LIMIT, "¿Cuánto puedo gastar todavía en ocio este mes?", ask(QuestionMetric.LIMIT, "Ocio")),
    EvalCase("nueva-limite-05", EvalFeature.LIMIT, "Baja el límite de comer fuera a 90", limit("Comer fuera", "90")),
    EvalCase("nueva-limite-06", EvalFeature.LIMIT, "Ponme un presupuesto mensual de 400 para vivienda", limit("Vivienda", "400")),
)
