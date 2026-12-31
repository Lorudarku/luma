package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo que Luma lee del mensaje sin el modelo: importes, fechas, sentido y nombre. */
class UserMessageTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val categories = listOf(Category("default-home", "Vivienda", "🏠", true), Category("default-eating-out", "Comer fuera", "🍽️", true))

    /** Fechas, plazos, horas, porcentajes y cantidades no son importes. */
    @Test fun `amounts are told apart from other numbers`() {
        mapOf(
            "12 de pan" to listOf("12"), "pan 1,20, fruta 4,75" to listOf("1,20", "4,75"), "1.250,50 € de alquiler" to listOf("1250,50"),
            "el día 3 pagué 60" to listOf("60"), "35 euros el 10 de cada mes" to listOf("35"), "el 3 de diciembre, 20" to listOf("20"),
            "hace 3 días gasté 8" to listOf("8"), "a las 20:30 cené por 15" to listOf("15"), "un 21% de 100 euros" to listOf("100"), "un veinte por ciento de 100 euros" to listOf("100"),
            "2 entradas a 9 euros" to listOf("9"), "veinte euros de pan" to listOf("20"), "mil doscientos euros" to listOf("1200"),
            "gasté 20 ayer" to listOf("20"), "apunta lo del cine" to emptyList(), "compré una camiseta" to emptyList(),
        ).forEach { (text, expected) -> assertEquals(text, expected, message(text).amounts.map { it.text }) }
        assertTrue(message("tengo -45,20 euros").amounts.single().negative)
    }

    /** Los precios dichos en voz alta se leen enteros, sin confundirlos con horas, fechas ni cuentas. */
    @Test fun `spoken prices keep their cents`() {
        mapOf(
            "doce con cincuenta en la frutería" to listOf("12,50"), "café uno ochenta" to listOf("1,80"), "23 euros con 50 en el japonés" to listOf("23,50"),
            "eh cuarenta y dos euros con diez" to listOf("42,10"), "cobré mil doscientos de la nómina" to listOf("1200"), "3 euros y 5 céntimos" to listOf("3,05"),
            "50 céntimos de pan" to listOf("0,50"), "cuatro cincuenta euros" to listOf("4,50"), "ciento cincuenta euros" to listOf("150"), "gasté veinte en pan" to listOf("20"),
            // Nada de esto lleva céntimos o ni siquiera es dinero.
            "10 euros con 20 amigos" to listOf("10"), "nueve euros y seis de pan" to listOf("9"), "fuimos los dos al cine" to emptyList(), "a las cuatro treinta" to emptyList(),
            "el once de marzo" to emptyList(), "compré doce huevos" to emptyList(), "una pizza de 14,50" to listOf("14,50"), "1.250 euros con 40" to listOf("1250,40"),
        ).forEach { (text, expected) -> assertEquals(text, expected, message(text).amounts.map { it.text }) }
    }

    /** Si el usuario duda entre dos importes, no se elige ninguno. */
    @Test fun `a choice between two amounts is no amount`() {
        listOf("unos 20 o 30 euros en la cena", "12,50 o 13 de pan", "veinte o treinta euros", "entre 10 y 15 euros en el bar", "fueron 40 y pico en la compra").forEach { assertEquals(it, emptyList<String>(), message(it).amounts.map { it.text }) }
        assertEquals(listOf("25"), message("unos 20 o 30 euros en la cena, 25").amounts.map { it.text })
    }

    /** Cada expresión da un solo día, nunca futuro. */
    @Test fun `dates are read from the sentence`() {
        mapOf(
            "ayer" to "2026-12-13", "ayr" to "2026-12-13", "antes de ayer" to "2026-12-12", "hace dos días" to "2026-12-12", "hace una semana" to "2026-12-07", "hace un mes" to "2026-11-14", "hace dos años" to "2024-12-14",
            "el sábado" to "2026-12-12", "el lunes" to "2026-12-07", "el día 20" to "2026-11-20", "el 3 de marzo" to "2026-03-03",
            "el 25 de diciembre" to "2025-12-25",
        ).forEach { (text, expected) -> assertEquals(text, listOf(LocalDate.parse(expected)), message(text).dates.map { it.date }) }
        assertTrue(message("el 31 de febrero").dates.isEmpty())
        assertTrue(message("la semana pasada").widerPeriod)
        assertFalse(message("el 3 de marzo").widerPeriod)
    }

    /** «Me ha cobrado» es un gasto y «me han pagado», un ingreso. */
    @Test fun `who pays whom`() {
        listOf("me ha cobrado 20", "pagué 20", "he devuelto 20 a Ana", "me costó 20").forEach { assertEquals(it, TransactionType.EXPENSE, message(it).flowIn()) }
        listOf("me han pagado 20", "cobré 20", "Ana me ha devuelto 20", "vendí la bici por 20", "la nómina, 20").forEach { assertEquals(it, TransactionType.INCOME, message(it).flowIn()) }
        assertNull(message("20 de pan").flowIn())
    }

    /** El nombre conserva las letras originales y no incluye la petición. */
    @Test fun `name of what was bought`() {
        assertEquals("Billete de tren", message("Apúntame 30 del Billete de tren de ayer").nameIn())
        assertEquals("camiseta", message("elimíname lo de la camiseta").nameIn())
        assertNull(message("bórrame los gastos de hoy").nameIn())
    }

    /** Las pistas de categoría exigen acuerdo y que la categoría siga existiendo. */
    @Test fun `category hints`() {
        assertEquals("default-home", message("la luz").hintIn())
        assertEquals("default-eating-out", message("dos cafés").hintIn())
        assertNull(message("un café y la luz").hintIn())
        assertNull(message("gasolina").hintIn())
    }

    /** El límite del que se acaba de hablar se puede cambiar o quitar con un pronombre. */
    @Test fun `limit follow up`() {
        listOf("súbelo a 300", "No, mejor 300", "vale, ponlo en 300 euros").forEach { assertEquals(it, ParsedRequest.SetLimit("x", "300"), AssistantLanguage.SPANISH.limitFollowUp.find(it, "x")) }
        assertEquals(ParsedRequest.RemoveLimit("x"), AssistantLanguage.SPANISH.limitFollowUp.find("Quítalo", "x"))
        listOf("súbelo a 300 y apunta 5 de café", "300 de alquiler", "quita el café de ayer", "súbelo").forEach { assertNull(it, AssistantLanguage.SPANISH.limitFollowUp.find(it, "x")) }
    }

    /** Mensaje con las categorías del test. */
    private fun message(text: String) = UserMessage(text, today, categories, AssistantLanguage.SPANISH)
}
