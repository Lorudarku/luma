package dev.okami.luma.ui.welcome

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.assistant.ModelChoice
import dev.okami.luma.ui.common.DEFAULT_CURRENCY_CODE
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.formatMoneyDisplay
import kotlinx.coroutines.launch

/** Alto que necesitan el dibujo y el texto juntos con el tamaño de letra normal. */
private val FULL_PAGE_HEIGHT = 460.dp

/** Páginas de la guía de inicio, en orden; cada una cuenta una sola idea. */
private enum class WelcomePage { MONEY, ADD, ASSISTANT, PRIVACY, SECURITY }

/** Qué puede ofrecer la guía sobre el asistente: nada en móviles de 32 bits, activarlo o decir dónde está. */
enum class WelcomeAssistant { UNSUPPORTED, AVAILABLE, INSTALLED }

/**
 * Guía de inicio: qué hace Luma, cómo se apunta, el asistente opcional, dónde están los datos y cómo se
 * protegen.
 *
 * Entradas: situación del asistente en este móvil, si el móvil tiene bloqueo de pantalla (Luma no
 * puede abrirse sin él), texto del botón final, apertura de los ajustes de bloqueo y cierre, que
 * recibe si el usuario pidió activar el asistente.
 * Pasos: 1) sin asistente posible, su página no existe; 2) atrás retrocede una página y, en la
 * primera, lo atiende quien muestra la guía; 3) «Saltar» lleva a la última, donde se entra; 4) los
 * botones dependen de la página y ocupan siempre el mismo sitio.
 */
@Composable
fun WelcomeGuide(
    assistant: WelcomeAssistant,
    deviceSecure: Boolean,
    finishLabel: String,
    onSetUpLock: () -> Unit,
    onFinish: (installAssistant: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 1. Solo se cuenta lo que este móvil puede hacer.
    val pages = remember(assistant) {
        WelcomePage.entries.filter { it != WelcomePage.ASSISTANT || assistant != WelcomeAssistant.UNSUPPORTED }
    }
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    var wantsAssistant by rememberSaveable { mutableStateOf(false) }
    val page = pages[pager.currentPage]
    val goTo = { index: Int -> scope.launch { pager.animateScrollToPage(index) }; Unit }
    val next = { goTo(pager.currentPage + 1) }
    // 2. Desde la primera página, atrás sale de la guía.
    BackHandler(pager.currentPage > 0) { goTo(pager.currentPage - 1) }

    // La superficie da el color de texto del tema: quien muestra la guía no siempre aporta uno.
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // 3. La última página no se salta: explica la huella que se pide justo después.
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                if (page != pages.last()) TextButton(onClick = { goTo(pages.lastIndex) }) { Text(stringResource(R.string.welcome_skip)) }
            }
            HorizontalPager(pager, Modifier.weight(1f)) { index ->
                when (pages[index]) {
                    WelcomePage.MONEY -> PageContent(R.string.welcome_money_title, listOf(stringResource(R.string.welcome_money_body))) { MoneyPicture() }
                    WelcomePage.ADD -> PageContent(R.string.welcome_add_title, listOf(stringResource(R.string.welcome_add_body))) { AddPicture() }
                    WelcomePage.ASSISTANT -> PageContent(R.string.welcome_assistant_title, assistantTexts(assistant)) { AssistantPicture() }
                    WelcomePage.PRIVACY -> FactsPage(R.string.welcome_privacy_title, privacyFacts(assistant))
                    WelcomePage.SECURITY -> FactsPage(R.string.welcome_security_title, securityFacts(deviceSecure),
                        note = if (wantsAssistant && deviceSecure) stringResource(R.string.welcome_then_assistant) else null)
                }
            }
            PageDots(pager.currentPage, pages.size)
            // 4. El hueco del segundo botón se reserva para que el principal no se mueva entre páginas.
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().heightIn(min = 120.dp).padding(horizontal = 24.dp, vertical = 8.dp)) {
                val primary = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                when {
                    page == WelcomePage.ASSISTANT && assistant == WelcomeAssistant.AVAILABLE -> {
                        Button(onClick = { wantsAssistant = true; next() }, modifier = primary) { Text(stringResource(R.string.welcome_assistant_yes)) }
                        TextButton(onClick = { wantsAssistant = false; next() }, modifier = primary) { Text(stringResource(R.string.guide_later)) }
                    }
                    page != pages.last() -> Button(onClick = next, modifier = primary) { Text(stringResource(R.string.welcome_next)) }
                    !deviceSecure -> Button(onClick = onSetUpLock, modifier = primary) { Text(stringResource(R.string.welcome_set_lock)) }
                    else -> Button(onClick = { onFinish(wantsAssistant) }, modifier = primary) { Text(finishLabel) }
                }
            }
        }
    }
}

/** Textos del asistente: qué hace y, según el caso, cuánto ocupa o dónde encontrarlo. */
@Composable
private fun assistantTexts(assistant: WelcomeAssistant): List<String> = listOf(
    stringResource(R.string.welcome_assistant_body),
    if (assistant == WelcomeAssistant.INSTALLED) stringResource(R.string.welcome_assistant_installed)
    else stringResource(R.string.welcome_assistant_download,
        Formatter.formatShortFileSize(LocalContext.current, ModelChoice.DEFAULT.sizeBytes)),
)

/** Un dato sobre la protección: icono, idea en pocas palabras y explicación; [warning] pide actuar. */
private class Fact(@param:DrawableRes val icon: Int, @param:StringRes val title: Int, @param:StringRes val text: Int, val warning: Boolean = false)

/**
 * Privacidad: dónde están los datos, para qué se usa internet y cuándo salen del móvil.
 *
 * Entrada: situación del asistente, lo único que se descarga. Debe coincidir siempre con PRIVACY.md.
 */
private fun privacyFacts(assistant: WelcomeAssistant): List<Fact> = listOf(
    Fact(R.drawable.ic_phone, R.string.welcome_privacy_local, R.string.welcome_privacy_local_text),
    if (assistant == WelcomeAssistant.UNSUPPORTED) Fact(R.drawable.ic_download, R.string.welcome_privacy_offline, R.string.welcome_privacy_offline_text)
    else Fact(R.drawable.ic_download, R.string.welcome_privacy_internet, R.string.welcome_privacy_internet_text),
    Fact(R.drawable.ic_arrow_up, R.string.welcome_privacy_export, R.string.welcome_privacy_export_text),
)

/**
 * Seguridad: cifrado, cómo se abre Luma y de quién dependen las copias.
 *
 * Entrada: si el móvil tiene bloqueo de pantalla; sin él, se avisa de lo que falta para poder entrar.
 */
private fun securityFacts(deviceSecure: Boolean): List<Fact> = listOf(
    Fact(R.drawable.ic_key, R.string.welcome_security_encrypted, R.string.welcome_security_encrypted_text),
    if (deviceSecure) Fact(R.drawable.ic_lock, R.string.welcome_security_unlock, R.string.welcome_security_unlock_text)
    else Fact(R.drawable.ic_lock, R.string.welcome_security_no_lock, R.string.welcome_security_no_lock_text, warning = true),
    Fact(R.drawable.ic_copy, R.string.welcome_security_backup, R.string.welcome_security_backup_text),
)

/**
 * Página de datos: título y una tarjeta con cada idea en su fila.
 *
 * Entradas: título, datos y nota final opcional. Salida: columna centrada que se desplaza si no cabe.
 */
@Composable
private fun FactsPage(title: Int, facts: List<Fact>, note: String? = null) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() })
        LumaCard(Modifier.widthIn(max = 480.dp).fillMaxWidth(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            facts.forEach { FactRow(it) }
        }
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Fila de un dato; el lector de pantalla lee juntos el título y la explicación. */
@Composable
private fun FactRow(fact: Fact) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(shape = CircleShape, color = if (fact.warning) colors.errorContainer else colors.primaryContainer) {
            Icon(painterResource(fact.icon), contentDescription = null, modifier = Modifier.padding(10.dp).size(24.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(fact.title), style = MaterialTheme.typography.titleMedium, color = if (fact.warning) colors.error else colors.onSurface)
            Text(stringResource(fact.text), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

/**
 * Contenido de una página: dibujo, título y uno o dos párrafos.
 *
 * Entradas: título, párrafos (el segundo, más discreto) y dibujo. Salida: columna centrada que se
 * desplaza si no cabe.
 * Pasos: 1) mide el alto según el tamaño de letra; 2) si no cabe todo, como en horizontal o con el
 * texto ampliado, el texto va primero y el dibujo queda debajo.
 */
@Composable
private fun PageContent(title: Int, texts: List<String>, picture: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // 1. El dibujo acompaña: nunca debe empujar el texto fuera de la pantalla.
    val textFirst = maxHeight < FULL_PAGE_HEIGHT * LocalDensity.current.fontScale
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    ) {
        // 2. Mismo contenido en los dos órdenes.
        if (!textFirst) PagePicture(picture)
        PageText(title, texts)
        if (textFirst) PagePicture(picture)
    }
}

/** Marco del dibujo; repite lo que dice el texto con datos de ejemplo, así que el lector de pantalla lo omite. */
@Composable
private fun PagePicture(picture: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.widthIn(max = 400.dp).fillMaxWidth().clearAndSetSemantics {}, shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.heightIn(min = 280.dp).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), content = picture)
    }
}

/** Título y párrafos; un alto mínimo común evita que el dibujo y el título salten de una página a otra. */
@Composable
private fun PageText(title: Int, texts: List<String>) {
    Column(Modifier.widthIn(max = 480.dp).heightIn(min = 176.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() })
        texts.forEachIndexed { index, text ->
            Text(text, textAlign = TextAlign.Center,
                style = if (index == 0) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                color = if (index == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Puntos de avance; el lector de pantalla anuncia «Página 2 de 4» al cambiar. */
@Composable
private fun PageDots(current: Int, count: Int) {
    val description = stringResource(R.string.welcome_page, current + 1, count)
    Row(
        Modifier.padding(vertical = 12.dp).clearAndSetSemantics {
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(count) { index ->
            Box(Modifier.size(8.dp).clip(CircleShape)
                .background(if (index == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

/** Dibujo de Inicio: cuánto tienes y en qué se ha ido, con cifras inventadas. */
@Composable
private fun MoneyPicture() {
    LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.home_now_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatMoneyDisplay(124_000, DEFAULT_CURRENCY_CODE), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.home_where_money_goes), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SampleRow("🍎", stringResource(R.string.welcome_sample_food), null, 18_640)
        SampleRow("🎮", stringResource(R.string.welcome_sample_leisure), null, 4_500)
    }
}

/** Dibujo del botón Añadir y de dos gastos apuntados, uno de ellos mensual. */
@Composable
private fun ColumnScope.AddPicture() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primary) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null)
            Text(stringResource(R.string.nav_add), style = MaterialTheme.typography.labelLarge)
        }
    }
    LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SampleRow("☕", stringResource(R.string.welcome_sample_coffee), stringResource(R.string.today), -250)
        SampleRow("🏠", stringResource(R.string.welcome_sample_rent), stringResource(R.string.monthly_expense), -65_000)
    }
}

/** Dibujo de una frase dicha al asistente y los dos gastos que prepara con ella. */
@Composable
private fun ColumnScope.AssistantPicture() {
    Surface(Modifier.align(Alignment.End), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.welcome_sample_phrase), style = MaterialTheme.typography.bodyMedium)
        }
    }
    LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SampleRow("☕", stringResource(R.string.welcome_sample_coffee), null, -500)
        SampleRow("⛽", stringResource(R.string.welcome_sample_fuel), null, -2_000)
    }
}

/**
 * Fila de ejemplo de un dibujo.
 *
 * Entradas: emoji, concepto, detalle opcional e importe ficticio en céntimos (negativo si es un gasto).
 */
@Composable
private fun SampleRow(emoji: String, title: String, detail: String?, amountMinor: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Text(emoji)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatMoneyDisplay(amountMinor, DEFAULT_CURRENCY_CODE), style = MaterialTheme.typography.titleSmall)
    }
}
