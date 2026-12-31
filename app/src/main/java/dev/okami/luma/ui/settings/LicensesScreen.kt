package dev.okami.luma.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.ui.common.LumaCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Textos de licencia incluidos en la app: título visible y archivo en `assets`. */
private val LICENSE_FILES = listOf(
    R.string.licenses_luma to "LUMA-LICENSE.txt",
    R.string.licenses_apache to "APACHE-2.0-LICENSE.txt",
    R.string.licenses_third_party to "THIRD_PARTY_NOTICES.txt",
    R.string.licenses_litertlm_notices to "LITERTLM-THIRD-PARTY-NOTICES.txt",
    R.string.licenses_sqlcipher to "SQLCIPHER-LICENSE.txt",
    R.string.licenses_libtomcrypt to "LIBTOMCRYPT-LICENSE.txt",
)

/** Líneas por bloque al mostrar un aviso largo, para no componer un único texto de megas. */
private const val LINES_PER_BLOCK = 40

/**
 * Licencias: atribución del modelo del asistente y textos completos de las licencias incluidas.
 *
 * Entrada: modificador. Efectos: lee el texto elegido de `assets` fuera del hilo principal.
 * Pasos: 1) lista con la nota del modelo y los archivos; 2) al elegir uno, su texto por bloques;
 * atrás vuelve a la lista.
 */
@Composable
fun LicensesContent(modifier: Modifier = Modifier) {
    var openFile by rememberSaveable { mutableStateOf<String?>(null) }
    val file = openFile
    if (file != null) {
        BackHandler { openFile = null }
        LicenseText(file, modifier)
        return
    }
    // 1. La atribución de Gemma va primero: es el requisito propio del asistente.
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            LumaCard(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.licenses_model_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.licenses_model_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) {
                val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                LICENSE_FILES.forEach { (title, name) ->
                    ListItem(headlineContent = { Text(stringResource(title)) }, colors = colors,
                        modifier = Modifier.fillMaxWidth().clickable { openFile = name })
                }
            }
        }
    }
}

/**
 * Texto de un archivo de licencia, seleccionable y en bloques perezosos.
 *
 * Entradas: nombre del archivo en `assets` y modificador.
 */
@Composable
private fun LicenseText(name: String, modifier: Modifier) {
    val context = LocalContext.current
    // 2. Los avisos nativos ocupan megas: se leen en IO y se pintan por bloques.
    val blocks by produceState(emptyList<String>(), name) {
        value = withContext(Dispatchers.IO) {
            context.assets.open(name).bufferedReader().useLines { lines -> lines.chunked(LINES_PER_BLOCK) { it.joinToString("\n") }.toList() }
        }
    }
    SelectionContainer(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            items(blocks) { block ->
                Text(block, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
