@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.okami.luma.ui.explorer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.domain.model.*
import dev.okami.luma.ui.common.PastDatePickerField
import dev.okami.luma.ui.common.formatPeriodLabel
import dev.okami.luma.domain.validation.TransactionDateCodec

/**
 * Cabecera común de periodo: flechas para desplazarlo y su nombre, que abre periodo y filtros.
 *
 * Entradas: ViewModel compartido, acción para abrir la hoja de periodo y filtros y modificador.
 * Salida: una sola píldora «‹ Diciembre 2026 ▾ ›»; las flechas se desactivan en «todo el
 * histórico» y no avanzan al futuro. Los filtros activos se ven como chips debajo
 * ([ActiveFilterChips]), así que la cabecera no necesita otro botón.
 * Pasos: 1) nombre del periodo; 2) flecha atrás; 3) nombre pulsable con su indicador; 4) flecha adelante.
 */
@Composable
fun PeriodHeader(viewModel: ExplorerViewModel, onOpenFilters: () -> Unit, modifier: Modifier = Modifier) {
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val today = viewModel.today
    // 1. El mismo nombre que usan las tarjetas de Inicio.
    val label = formatPeriodLabel(filter.start, filter.end ?: today, filter.period, stringResource(R.string.explore_all))
    val canShift = filter.start != null
    val canGoNext = canShift && shiftedRange(filter, 1, today).first <= today
    val description = stringResource(R.string.period_change, label)
    Surface(modifier.fillMaxWidth(), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // 2-4. Flechas a los lados y el nombre en el centro, que abre la hoja.
            IconButton(onClick = { viewModel.shift(-1) }, enabled = canShift) {
                Icon(painterResource(R.drawable.ic_chevron_left), stringResource(R.string.period_previous))
            }
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).clickable(onClick = onOpenFilters)
                .semantics(mergeDescendants = true) { contentDescription = description },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Icon(painterResource(R.drawable.ic_expand), contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { viewModel.shift(1) }, enabled = canGoNext) {
                Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.period_next))
            }
        }
    }
}

/**
 * Gesto lateral para cambiar de periodo deslizando el dedo sobre una pantalla.
 *
 * Entradas: ViewModel compartido. Salida: modificador que, al soltar tras un desplazamiento horizontal
 * suficiente, va al periodo anterior (hacia la derecha) o al siguiente (hacia la izquierda).
 * Pasos: 1) ignora el gesto con todo el histórico o si llevaría al futuro, igual que las flechas;
 * 2) solo reclama arrastres horizontales, así el desplazamiento vertical de las listas sigue libre.
 */
@Composable
fun Modifier.periodSwipe(viewModel: ExplorerViewModel): Modifier {
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val today = viewModel.today
    // 1. Mismas reglas que las flechas de [PeriodHeader].
    val canShift = filter.start != null
    val canGoNext = canShift && shiftedRange(filter, 1, today).first <= today
    val threshold = with(LocalDensity.current) { PERIOD_SWIPE_THRESHOLD.toPx() }
    return pointerInput(canShift, canGoNext) {
        if (!canShift) return@pointerInput
        var drag = 0f
        // 2. detectHorizontalDragGestures solo se activa cuando el gesto empieza en horizontal.
        detectHorizontalDragGestures(
            onDragStart = { drag = 0f },
            onDragCancel = { drag = 0f },
            onDragEnd = {
                when {
                    drag > threshold -> viewModel.shift(-1)
                    drag < -threshold && canGoNext -> viewModel.shift(1)
                }
            },
        ) { _, amount -> drag += amount }
    }
}

/** Recorrido mínimo del dedo para cambiar de periodo, para no confundirlo con un toque. */
private val PERIOD_SWIPE_THRESHOLD = 72.dp

/**
 * Chips de los filtros activos que se quitan con un toque; no ocupa espacio si no hay ninguno.
 *
 * Entradas: ViewModel compartido, modificador y si se muestra la búsqueda como chip (Movimientos
 * ya la enseña en su propio campo).
 * Salida: fila desplazable de [InputChip] y, si lo hay, el error recuperable de filtros.
 */
@Composable
fun ActiveFilterChips(viewModel: ExplorerViewModel, modifier: Modifier = Modifier, showText: Boolean = true) {
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    // Sin criterios activos ni errores no se reserva espacio.
    val textChip = showText && filter.text.isNotEmpty()
    val others = filter.copy(text = "").isSelection
    if (filter.currencies.isEmpty() && !others && !textChip && !error) return
    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            filter.currencies.forEach { currency -> RemovableChip(currency) {
                viewModel.apply(filter.copy(currencies = filter.currencies - currency, minimum = null, maximum = null, order = TransactionOrder.NEWEST))
            } }
            filter.types.forEach { type -> RemovableChip(stringResource(if (type == TransactionType.EXPENSE) R.string.expenses else R.string.income)) {
                viewModel.apply(filter.copy(types = filter.types - type))
            } }
            filter.categoryIds.forEach { id -> RemovableChip(catalog.firstOrNull { it.id == id }?.let { "${it.emoji} ${it.name}" } ?: stringResource(R.string.no_category)) {
                viewModel.apply(filter.copy(categoryIds = filter.categoryIds - id))
            } }
            if (filter.uncategorized) RemovableChip(stringResource(R.string.no_category)) { viewModel.apply(filter.copy(uncategorized = false)) }
            if (textChip) RemovableChip("“${filter.text}”") { viewModel.apply(filter.copy(text = "")) }
            if (filter.minimum != null || filter.maximum != null) {
                val currency = filter.currencies.single()
                RemovableChip("${filter.minimum?.let { minorInput(it, currency) }.orEmpty()} – ${filter.maximum?.let { minorInput(it, currency) }.orEmpty()} $currency") {
                    viewModel.apply(filter.copy(minimum = null, maximum = null))
                }
            }
            if (filter.recurrence != RecurrenceFilter.ALL) RemovableChip(stringResource(recurrenceLabel(filter.recurrence))) { viewModel.apply(filter.copy(recurrence = RecurrenceFilter.ALL)) }
            if (filter.description != DescriptionFilter.ALL) RemovableChip(stringResource(descriptionLabel(filter.description))) { viewModel.apply(filter.copy(description = DescriptionFilter.ALL)) }
        }
        if (error) TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.explore_error), color = MaterialTheme.colorScheme.error) }
    }
}

/**
 * Chip seleccionado que se retira al pulsarlo, con descripción accesible de la acción.
 *
 * Entradas: texto visible y acción de retirada.
 */
@Composable
private fun RemovableChip(label: String, onRemove: () -> Unit) {
    val description = stringResource(R.string.filters_remove, label)
    InputChip(selected = true, onClick = onRemove, label = { Text(label) },
        trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize)) },
        modifier = Modifier.semantics { contentDescription = description })
}

/**
 * Hoja inferior con todos los criterios; edita una copia y solo la aplica al confirmar.
 *
 * Entradas: ViewModel compartido y cierre.
 * Efectos: los borradores viven en `remember` (no en SavedState) y no sobreviven al bloqueo.
 * Pasos: 1) escala (semana, mes, año o todo); 2) tipo, moneda si hay varias y categorías; 3) «Más
 * filtros» plegado: fechas concretas, texto, importe, recurrencia, descripción y orden; 4) filtros
 * guardados; 5) aplicar valida en el ViewModel.
 */
@Composable
fun FilterSheet(viewModel: ExplorerViewModel, onDismiss: () -> Unit) {
    val current by viewModel.filter.collectAsStateWithLifecycle()
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val currencies by viewModel.currencies.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf(current) }
    var start by remember { mutableStateOf(current.start?.let(TransactionDateCodec::format).orEmpty()) }
    var end by remember { mutableStateOf(current.end?.let(TransactionDateCodec::format).orEmpty()) }
    var minimum by remember { mutableStateOf(current.minimum?.let { minorInput(it, current.currencies.single()) }.orEmpty()) }
    var maximum by remember { mutableStateOf(current.maximum?.let { minorInput(it, current.currencies.single()) }.orEmpty()) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    // Los criterios poco usados empiezan plegados salvo que alguno esté activo.
    var advanced by remember { mutableStateOf(current.text.isNotEmpty() || current.minimum != null || current.maximum != null ||
        current.recurrence != RecurrenceFilter.ALL || current.description != DescriptionFilter.ALL || (current.start != null && current.period == null)) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.filters_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { viewModel.clear(); onDismiss() }) { Text(stringResource(R.string.explore_clear)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 1. Periodo: las cuatro escalas de siempre; las fechas concretas, debajo.
                SheetSectionTitle(stringResource(R.string.filters_period))
                val today = viewModel.today
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(StatisticsPeriod.WEEK to R.string.explore_week, StatisticsPeriod.MONTH to R.string.explore_month,
                        StatisticsPeriod.YEAR to R.string.explore_year, null to R.string.analysis_all).forEach { (period, label) ->
                        val chosen = if (period == null) start.isEmpty() else start.isNotEmpty() && draft.period == period
                        FilterChip(chosen, onClick = {
                            // La escala se ancla en el final visible, como el gesto lateral.
                            val anchor = current.end?.coerceAtMost(today) ?: today
                            draft = draft.copy(period = period)
                            val range = period?.let { periodRange(it, anchor) }
                            start = range?.first?.let(TransactionDateCodec::format).orEmpty()
                            end = TransactionDateCodec.format(range?.second?.coerceAtMost(today) ?: today)
                        }, label = { Text(stringResource(label)) })
                    }
                }
                // 2. Lo que más se filtra: tipo y categoría (y moneda si hay varias).
                SheetSectionTitle(stringResource(R.string.explore_type))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransactionType.entries.forEach { type -> FilterChip(selected = type in draft.types,
                        onClick = { draft = draft.copy(types = toggle(draft.types, type)) },
                        label = { Text(stringResource(if (type == TransactionType.EXPENSE) R.string.expenses else R.string.income)) }) }
                }
                if (currencies.size > 1) {
                    SheetSectionTitle(stringResource(R.string.explore_currency))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        currencies.forEach { currency -> FilterChip(currency in draft.currencies, onClick = {
                            draft = draft.copy(currencies = toggle(draft.currencies, currency), minimum = null, maximum = null, order = TransactionOrder.NEWEST)
                            minimum = ""; maximum = ""
                        }, label = { Text(currency) }) }
                    }
                }
                SheetSectionTitle(stringResource(R.string.categories_title))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(draft.uncategorized, { draft = draft.copy(uncategorized = !draft.uncategorized) }, label = { Text(stringResource(R.string.explore_uncategorized)) })
                    catalog.forEach { category -> FilterChip(category.id in draft.categoryIds,
                        { draft = draft.copy(categoryIds = toggle(draft.categoryIds, category.id)) },
                        label = { Text("${category.emoji} ${category.name}") }) }
                }
                // 3. Todo lo demás queda plegado para no abrumar.
                TextButton(onClick = { advanced = !advanced }) {
                    Text(stringResource(R.string.filters_more))
                    Icon(painterResource(R.drawable.ic_expand), contentDescription = null)
                }
                if (advanced) {
                    SheetSectionTitle(stringResource(R.string.filters_dates))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PastDatePickerField(value = start, onDateSelected = { start = it; draft = draft.copy(period = null) }, today = today,
                            label = stringResource(R.string.explore_from), errorText = null, modifier = Modifier.weight(1f))
                        PastDatePickerField(value = end, onDateSelected = { end = it; draft = draft.copy(period = null) }, today = today,
                            label = stringResource(R.string.explore_to), errorText = null, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(draft.text, { draft = draft.copy(text = it.take(200)) }, label = { Text(stringResource(R.string.explore_search)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.explore_amount_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(minimum, { minimum = it }, enabled = draft.currencies.size == 1,
                            label = { Text(stringResource(R.string.explore_minimum)) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(maximum, { maximum = it }, enabled = draft.currencies.size == 1,
                            label = { Text(stringResource(R.string.explore_maximum)) }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    SheetSectionTitle(stringResource(R.string.monthly_expense))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecurrenceFilter.entries.forEach { value -> FilterChip(value == draft.recurrence,
                            { draft = draft.copy(recurrence = value) }, label = { Text(stringResource(recurrenceLabel(value))) }) }
                    }
                    SheetSectionTitle(stringResource(R.string.explore_description))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DescriptionFilter.entries.forEach { value -> FilterChip(value == draft.description,
                            { draft = draft.copy(description = value) }, label = { Text(stringResource(descriptionLabel(value))) }) }
                    }
                    SheetSectionTitle(stringResource(R.string.explore_order))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TransactionOrder.entries.forEach { value -> FilterChip(value == draft.order,
                            onClick = { draft = draft.copy(order = value) },
                            enabled = value in setOf(TransactionOrder.NEWEST, TransactionOrder.OLDEST) || draft.currencies.size == 1,
                            label = { Text(stringResource(orderLabel(value))) }) }
                    }
                    // 4. Filtros guardados cifrados en la base de la sesión.
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.explore_save_name)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                saved.forEach { entry -> Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.load(entry); onDismiss() }, modifier = Modifier.weight(1f)) { Text(entry.name) }
                    TextButton(onClick = { viewModel.delete(entry.name) }) { Text(stringResource(R.string.delete)) }
                } }
                if (error) Text(stringResource(R.string.explore_invalid), color = MaterialTheme.colorScheme.error)
            }
            // 5. Las acciones quedan siempre visibles bajo el contenido desplazable.
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
                Button(onClick = {
                    error = !viewModel.applyDraft(draft, start, end, minimum, maximum)
                    if (!error) { if (name.isNotBlank()) viewModel.save(name); onDismiss() }
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.explore_apply)) }
            }
        }
    }
}

/** Título de un grupo de criterios dentro de la hoja de filtros. */
@Composable
private fun SheetSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Alterna una selección visual sin mutar el conjunto compartido. */
private fun <T> toggle(values: Set<T>, value: T): Set<T> = if (value in values) values - value else values + value

/** Formatea un límite exacto editable según la escala ISO de su moneda. */
private fun minorInput(minor: Long, currency: String): String = java.math.BigDecimal.valueOf(minor, java.util.Currency.getInstance(currency).defaultFractionDigits).toPlainString()

/** Resuelve etiqueta localizada de recurrencia. */
private fun recurrenceLabel(value: RecurrenceFilter): Int = when (value) {
    RecurrenceFilter.ALL -> R.string.explore_all
    RecurrenceFilter.NONE -> R.string.explore_non_recurring
    RecurrenceFilter.LINKED -> R.string.explore_recurring
    RecurrenceFilter.ACTIVE -> R.string.explore_active
    RecurrenceFilter.INACTIVE -> R.string.explore_inactive
}

/** Resuelve etiqueta localizada para presencia de descripción. */
private fun descriptionLabel(value: DescriptionFilter): Int = when (value) {
    DescriptionFilter.ALL -> R.string.explore_all
    DescriptionFilter.PRESENT -> R.string.explore_present
    DescriptionFilter.EMPTY -> R.string.explore_empty
}

/** Resuelve etiqueta localizada de ordenación. */
private fun orderLabel(value: TransactionOrder): Int = when (value) {
    TransactionOrder.NEWEST -> R.string.explore_newest
    TransactionOrder.OLDEST -> R.string.explore_oldest
    TransactionOrder.LARGEST -> R.string.explore_largest
    TransactionOrder.SMALLEST -> R.string.explore_smallest
}
