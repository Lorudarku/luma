package dev.okami.luma.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** La misma página que se publica en la web (`docs/privacy`), incluida en la app para leerla sin internet. */
private const val PRIVACY_FILE = "index.html"

/** Idioma de la política para quien usa Luma en uno en el que no está escrita. */
private const val FALLBACK_LANGUAGE = "en"

/**
 * Política de privacidad completa, en el idioma de los textos de Luma.
 *
 * Entrada: modificador. Efectos: lee la página de `assets` fuera del hilo principal; no usa internet.
 */
@Composable
fun PrivacyContent(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val language = stringResource(R.string.language_tag)
    val blocks by produceState(emptyList<AnnotatedString>(), language) {
        value = withContext(Dispatchers.IO) {
            val page = context.assets.open(PRIVACY_FILE).bufferedReader().use { it.readText() }
            privacyBlocks(privacySection(page, language)).map { AnnotatedString.fromHtml(it) }
        }
    }
    // Cada bloque va aparte: en un único texto, Android junta los párrafos sin espacio entre ellos.
    SelectionContainer(modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            blocks.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/**
 * Extrae de la página pública el texto de un idioma.
 *
 * Entradas: página HTML completa y código de idioma. Salida: contenido de su `<section>`, o el de
 * [FALLBACK_LANGUAGE] si la política no está en ese idioma.
 */
internal fun privacySection(page: String, language: String): String {
    fun section(tag: String) = page.substringAfter("<section lang=\"$tag\"", "").substringAfter('>').substringBefore("</section>")
    return section(language).ifEmpty { section(FALLBACK_LANGUAGE) }.trim()
}

/** Separa el texto de un idioma en títulos, párrafos y listas. Entrada: su HTML. Salida: un trozo de HTML por bloque. */
internal fun privacyBlocks(section: String): List<String> =
    Regex("<(h1|h2|p|ul)>.*?</\\1>", RegexOption.DOT_MATCHES_ALL).findAll(section).map { it.value }.toList()
