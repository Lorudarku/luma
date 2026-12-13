package dev.okami.luma.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.ui.categories.CategoriesRoute
import dev.okami.luma.ui.categories.CategoriesViewModel
import dev.okami.luma.ui.explorer.ActiveFilterChips
import dev.okami.luma.ui.explorer.ExplorerCategoriesContent
import dev.okami.luma.ui.explorer.ExplorerMovements
import dev.okami.luma.ui.explorer.ExplorerStatistics
import dev.okami.luma.ui.explorer.ExplorerViewModel
import dev.okami.luma.ui.explorer.FilterSheet
import dev.okami.luma.ui.explorer.PeriodHeader
import dev.okami.luma.ui.explorer.periodSwipe
import dev.okami.luma.ui.home.HomeActions
import dev.okami.luma.ui.home.HomeScreen
import dev.okami.luma.ui.recurring.RecurringExpensesRoute
import dev.okami.luma.ui.recurring.RecurringExpensesViewModel
import dev.okami.luma.ui.transactions.TransactionsRoute
import dev.okami.luma.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.launch

private enum class AppDestination(
    @param:StringRes val labelRes: Int,
    @param:StringRes val contentDescriptionRes: Int,
    @param:DrawableRes val iconRes: Int,
) {
    HOME(R.string.nav_home, R.string.nav_home_icon, R.drawable.ic_nav_home),
    TRANSACTIONS(R.string.nav_transactions, R.string.nav_transactions_icon, R.drawable.ic_nav_transactions),
    ANALYSIS(R.string.nav_analysis, R.string.nav_analysis_icon, R.drawable.ic_nav_statistics),
    PLANNING(R.string.nav_planning, R.string.nav_planning_icon, R.drawable.ic_nav_recurring),
}

/**
 * Organiza las cuatro superficies principales sin incorporar un framework de navegación.
 *
 * Entradas: ViewModels retenidos por la sesión, tema aplicado y su alternancia, y pantalla de
 * seguridad opcional.
 * Salida: Scaffold raíz con destino restaurable, barra inferior accesible y hoja de filtros común.
 * Pasos: 1) la seguridad, si está abierta, ocupa toda la pantalla; 2) cada destino recibe el periodo
 * compartido y la apertura de filtros; 3) la hoja de filtros se compone una sola vez.
 */
@Composable
fun LumaApp(
    transactionsViewModel: TransactionsViewModel,
    recurringExpensesViewModel: RecurringExpensesViewModel,
    explorer: ExplorerViewModel,
    categoriesViewModel: CategoriesViewModel,
    darkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    securityContent: (@Composable (() -> Unit) -> Unit)? = null,
    showSecurityInitially: Boolean = false,
) {
    // 1. Seguridad y copias se muestran a pantalla completa, con atrás para volver.
    var security by remember { mutableStateOf(showSecurityInitially) }
    BackHandler(security) { security = false }
    if (security && securityContent != null) {
        securityContent { security = false }
        return
    }
    var destinationName by rememberSaveable {
        mutableStateOf(AppDestination.HOME.name)
    }
    val destination = AppDestination.valueOf(destinationName)
    val navigate = { target: AppDestination -> destinationName = target.name }
    // Los borradores de filtros no se guardan en SavedState: solo si la hoja está abierta.
    var showFilters by remember { mutableStateOf(false) }
    val openFilters = { showFilters = true }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                AppDestination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == destination,
                        onClick = { navigate(item) },
                        icon = {
                            Icon(
                                painter = painterResource(item.iconRes),
                                contentDescription = stringResource(item.contentDescriptionRes),
                            )
                        },
                        label = { Text(stringResource(item.labelRes)) },
                    )
                }
            }
        },
    ) { padding ->
        // 2. Una única rama visible conserva ownership claro y evita navegación en composables hoja.
        // consumeWindowInsets evita que los Scaffold de cada pantalla vuelvan a sumar la barra de
        // navegación del sistema que la NavigationBar inferior ya ocupa.
        val modifier = Modifier.padding(padding).consumeWindowInsets(padding)
        Column(modifier.fillMaxSize().statusBarsPadding()) {
            when (destination) {
                AppDestination.HOME -> {
                    HomeScreen(
                        explorer, transactionsViewModel, recurringExpensesViewModel, darkTheme,
                        HomeActions(
                            onToggleTheme = onToggleTheme,
                            onOpenSecurity = securityContent?.let { { security = true } },
                            onOpenFilters = openFilters,
                            onOpenTransactions = { navigate(AppDestination.TRANSACTIONS) },
                            onOpenAnalysis = { navigate(AppDestination.ANALYSIS) },
                        ),
                        Modifier.weight(1f).periodSwipe(explorer),
                    )
                    TransactionsRoute(transactionsViewModel, dialogsOnly = true)
                }
                AppDestination.TRANSACTIONS -> TransactionsRoute(
                    transactionsViewModel,
                    Modifier.weight(1f).periodSwipe(explorer),
                    headerContent = {
                        PeriodHeader(explorer, openFilters)
                        ActiveFilterChips(explorer)
                    },
                    listContent = { ExplorerMovements(explorer, transactionsViewModel) },
                )
                AppDestination.ANALYSIS -> ExplorerStatistics(explorer,
                    onDrillDown = { navigate(AppDestination.TRANSACTIONS) }, onOpenFilters = openFilters, Modifier.weight(1f).periodSwipe(explorer))
                AppDestination.PLANNING -> PlanningScreen(
                    recurringExpensesViewModel, categoriesViewModel, explorer, transactionsViewModel, openFilters, Modifier.weight(1f),
                )
            }
        }
    }
    // 3. Una sola hoja de filtros para todas las pantallas que comparten selección.
    if (showFilters) FilterSheet(explorer) { showFilters = false }
}

/**
 * Agrupa lo que se planifica: gastos mensuales y categorías, en dos pestañas.
 *
 * Entradas: ViewModels de reglas, categorías, explorador y editor; apertura de filtros y modificador.
 * Salida: título, pestañas y la pantalla elegida, que también se cambia deslizando a los lados;
 * categorías muestran el periodo porque sus importes
 * dependen de la selección compartida.
 */
@Composable
private fun PlanningScreen(
    recurring: RecurringExpensesViewModel,
    categories: CategoriesViewModel,
    explorer: ExplorerViewModel,
    transactions: TransactionsViewModel,
    onOpenFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // El pager permite cambiar de pestaña deslizando; las pestañas siguen siendo pulsables.
    val pager = rememberPagerState { PLANNING_TABS.size }
    val scope = rememberCoroutineScope()
    Column(modifier) {
        Text(stringResource(R.string.nav_planning), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() })
        PrimaryTabRow(selectedTabIndex = pager.currentPage, containerColor = MaterialTheme.colorScheme.background) {
            PLANNING_TABS.forEachIndexed { index, label ->
                Tab(selected = pager.currentPage == index, onClick = { scope.launch { pager.animateScrollToPage(index) } },
                    text = { Text(stringResource(label)) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalPager(pager, Modifier.weight(1f), verticalAlignment = Alignment.Top) { page ->
            if (page == 0) RecurringExpensesRoute(recurring, Modifier.fillMaxSize())
            else Column(Modifier.fillMaxSize()) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    PeriodHeader(explorer, onOpenFilters)
                    ActiveFilterChips(explorer)
                }
                CategoriesRoute(
                    categories,
                    Modifier.weight(1f),
                    onCategoryOpened = explorer::focusCategory,
                    onCategoryClosed = explorer::clearCategoryFocus,
                    dialogs = { TransactionsRoute(transactions, dialogsOnly = true) },
                    content = { state, actions ->
                        ExplorerCategoriesContent(explorer, transactions, state, actions)
                    },
                )
            }
        }
    }
}

/** Pestañas de Planificar, en el orden del pager. */
private val PLANNING_TABS = listOf(R.string.recurring_title, R.string.categories_title)
