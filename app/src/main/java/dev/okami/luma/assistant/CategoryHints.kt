package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category

/**
 * Categoría de serie que corresponde a palabras corrientes, sin el modelo.
 *
 * Los modelos pequeños mandan la luz a Combustible o la farmacia a una categoría nueva. Esta lista
 * corta de palabras inequívocas lo evita; todo lo demás lo sigue eligiendo el modelo. Solo apunta a
 * categorías de serie que sigan existiendo: nunca sustituye a una creada por el usuario.
 */
object CategoryHints {
    private val WORDS_BY_CATEGORY = mapOf(
        "default-food" to "super supermercado mercado compra fruta fruteria verdura verduleria carne carniceria pescado pescaderia pan " +
            "panaderia leche huevos comida alimentacion mercadona carrefour lidl aldi eroski consum alcampo hipercor",
        "default-tech" to "movil telefono ordenador portatil tablet auriculares cargador teclado raton monitor pantalla impresora consola " +
            "informatica software electronica televisor tele smartwatch",
        "default-eating-out" to "restaurante bar cafeteria cafe cena cene cenar cenamos comimos desayune desayunamos almorce merende almuerzo desayuno merienda tapas cana canas cerveza cervezas vino " +
            "tostada bocadillo hamburguesa pizza pizzeria kebab sushi helado burger menu glovo",
        "default-fuel" to "gasolina gasoil gasoleo diesel carburante combustible gasolinera repostar reposte",
        "default-home" to "alquiler hipoteca luz gas electricidad calefaccion comunidad ibi casa piso internet fibra wifi mueble " +
            "muebles ferreteria fontanero electricista",
        "default-transport" to "taxi uber cabify bus autobus metro tren renfe tranvia avion vuelo parking aparcamiento peaje taller coche " +
            "moto itv patinete",
        "default-health" to "farmacia medico dentista medicina medicinas medicamento medicamentos optica gafas fisio fisioterapeuta " +
            "psicologo hospital clinica lentillas gimnasio gym",
        "default-leisure" to "cine teatro concierto museo netflix spotify hbo disney videojuego juego steam discoteca copa copas fiesta " +
            "libro entrada festival partido",
    ).flatMap { (id, words) -> words.split(' ').map { it to id } }.toMap()

    /**
     * Categoría a la que apuntan unas palabras.
     *
     * Entradas: palabras normalizadas y catálogo. Salida: identificador, o `null` si no hay pistas o
     * apuntan a categorías distintas («un café en el tren»): entonces decide el modelo.
     */
    fun find(words: List<String>, categories: List<Category>): String? =
        words.mapNotNull { WORDS_BY_CATEGORY[it] ?: WORDS_BY_CATEGORY[singular(it)] }.distinct().singleOrNull()
            ?.takeIf { id -> categories.any { it.id == id } }
}

/**
 * Forma singular aproximada de una palabra normalizada («cafes» → «cafe», «trenes» → «tren»).
 *
 * Vale como prefijo del singular, que es como se busca en las notas; las palabras cortas no cambian.
 */
fun singular(word: String): String = when {
    word.length < 5 || !word.endsWith("s") -> word
    word.length > 5 && word.endsWith("es") && word[word.length - 3] in "lnrdjs" -> word.dropLast(2)
    else -> word.dropLast(1)
}
