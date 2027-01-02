package dev.okami.luma.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.ui.assistant.AssistantModelSettings
import dev.okami.luma.ui.assistant.ModelDownloadGuide
import dev.okami.luma.ui.assistant.GuideActions
import dev.okami.luma.ui.assistant.GuideHost
import dev.okami.luma.ui.assistant.AssistantScreen
import dev.okami.luma.ui.assistant.AssistantViewModel
import dev.okami.luma.ui.assistant.ModelInstallerViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.ui.categories.CategoriesRoute
import dev.okami.luma.ui.categories.CategoriesViewModel
import dev.okami.luma.ui.explorer.ActiveFilterChips
import dev.okami.luma.ui.explorer.ExplorerMovements
import dev.okami.luma.ui.explorer.ExplorerViewModel
import dev.okami.luma.ui.explorer.FilterSheet
import dev.okami.luma.ui.explorer.MovementsSearchField
import dev.okami.luma.ui.explorer.PeriodHeader
import dev.okami.luma.ui.explorer.periodSwipe
import dev.okami.luma.ui.home.HomeActions
import dev.okami.luma.ui.home.HomeScreen
import dev.okami.luma.ui.recurring.RecurringExpensesRoute
import dev.okami.luma.ui.recurring.RecurringExpensesViewModel
import dev.okami.luma.ui.reminder.ReminderScreen
import dev.okami.luma.ui.settings.LicensesContent
import dev.okami.luma.ui.settings.PrivacyContent
import dev.okami.luma.ui.settings.SettingsFrame
import dev.okami.luma.ui.settings.SettingsMenu
import dev.okami.luma.ui.settings.SettingsPage
import dev.okami.luma.ui.transactions.TransactionsRoute
import dev.okami.luma.ui.transactions.TransactionsViewModel
import dev.okami.luma.ui.welcome.WelcomeGuide

private enum class AppDestination(
    @param:StringRes val labelRes: Int,
    @param:StringRes val contentDescriptionRes: Int,
    @param:DrawableRes val iconRes: Int,
) {
    HOME(R.string.nav_home, R.string.nav_home_icon, R.drawable.ic_nav_home),
    TRANSACTIONS(R.string.nav_transactions, R.string.nav_transactions_icon, R.drawable.ic_nav_transactions),
}

/**
 * Organiza las dos pantallas diarias (Inicio y Movimientos), el botón Añadir y Ajustes, sin
 * framework de navegación.
 *
 * Entradas: ViewModels retenidos por la sesión (incluido el del asistente), instalador del modelo
 * y selector de su archivo, tema aplicado y su alternancia, página de exportación (que se abre sola al
 * volver de elegir el archivo) y pantalla de seguridad opcional.
 * Salida: Scaffold raíz con destino restaurable, barra inferior Inicio · Añadir · Movimientos y
 * hoja de periodo y filtros común.
 * Pasos: 1) seguridad, guía, asistente y Ajustes, si están abiertos, ocupan toda la pantalla con su
 * «volver»; 2) cada destino recibe el periodo compartido y la apertura de filtros, y atrás lleva de
 * Movimientos a Inicio; 3) la hoja de filtros se compone una sola vez. Desde Inicio, atrás llega a la
 * confirmación de salida de la Activity.
 */
@Composable
fun LumaApp(
    transactionsViewModel: TransactionsViewModel,
    recurringExpensesViewModel: RecurringExpensesViewModel,
    explorer: ExplorerViewModel,
    categoriesViewModel: CategoriesViewModel,
    assistantViewModel: AssistantViewModel,
    modelInstaller: ModelInstallerViewModel,
    onPickModel: () -> Unit,
    exportContent: @Composable () -> Unit,
    showExport: Boolean,
    darkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    securityContent: (@Composable (() -> Unit) -> Unit)? = null,
    showSecurityInitially: Boolean = false,
) {
    // 1. Seguridad y copias, y Ajustes, se muestran a pantalla completa, con atrás para volver.
    var security by remember { mutableStateOf(showSecurityInitially) }
    var settingsName by rememberSaveable { mutableStateOf<String?>(null) }
    val settings = settingsName?.let(SettingsPage::valueOf)
    // El selector de archivos bloquea Luma: al desbloquear se vuelve a la exportación pendiente.
    LaunchedEffect(showExport) { if (showExport) settingsName = SettingsPage.EXPORT.name }
    // La pestaña se guarda antes de las pantallas completas para volver a la misma al cerrarlas.
    var destinationName by rememberSaveable { mutableStateOf(AppDestination.HOME.name) }
    BackHandler(security) { security = false }
    if (security && securityContent != null) {
        securityContent { security = false }
        return
    }
    var showAssistant by rememberSaveable { mutableStateOf(false) }
    // La guía de descarga se abre sola si se pidió el asistente en la guía de inicio, o una vez a quien ya
    // usaba Luma y no la ha visto, mientras no haya ningún modelo.
    val install by modelInstaller.state.collectAsStateWithLifecycle()
    val guideActions = { onClose: () -> Unit ->
        GuideActions(modelInstaller::download, modelInstaller::cancelDownloads, onPickModel, onClose = {
            modelInstaller.closeGuide()
            onClose()
        }, onProbeInternet = modelInstaller::probeInternet)
    }
    if (modelInstaller.guideOpen) {
        BackHandler(onBack = modelInstaller::closeGuide)
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
            SettingsFrame(stringResource(R.string.assistant_title), modelInstaller::closeGuide) {
                ModelDownloadGuide(install, modelInstaller.guideStep, { modelInstaller.guideStep = it }, guideActions {})
            }
        }
        return
    }
    if (showAssistant) {
        AssistantScreen(assistantViewModel, install, GuideHost(modelInstaller.guideStep, { modelInstaller.guideStep = it },
            guideActions { showAssistant = false })) { showAssistant = false }
        return
    }
    if (settings != null) {
        SettingsHost(settings, { settingsName = it?.name }, recurringExpensesViewModel, categoriesViewModel,
            AssistantSettingsDeps(assistantViewModel, modelInstaller, modelInstaller::openGuide),
            darkTheme, onToggleTheme, securityContent?.let { { security = true } }, exportContent)
        return
    }
    val destination = AppDestination.valueOf(destinationName)
    val navigate = { target: AppDestination -> destinationName = target.name }
    // Inicio es la raíz: desde otra pestaña, atrás vuelve a ella antes de ofrecer salir.
    BackHandler(destination != AppDestination.HOME) { navigate(AppDestination.HOME) }
    // Los borradores de filtros no se guardan en SavedState: solo si la hoja está abierta.
    var showFilters by remember { mutableStateOf(false) }
    val openFilters = { showFilters = true }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavItem(AppDestination.HOME, destination, navigate)
                // Añadir es una acción, no un destino: abre el formulario sobre la pantalla actual.
                NavigationBarItem(
                    selected = false,
                    onClick = transactionsViewModel::showAddForm,
                    icon = {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary) {
                            Icon(painterResource(R.drawable.ic_add), contentDescription = null,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                        }
                    },
                    label = { Text(stringResource(R.string.nav_add)) },
                )
                NavItem(AppDestination.TRANSACTIONS, destination, navigate)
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
                        explorer, recurringExpensesViewModel,
                        HomeActions(
                            onOpenSettings = { settingsName = SettingsPage.MENU.name },
                            onOpenFilters = openFilters,
                            onOpenTransactions = { navigate(AppDestination.TRANSACTIONS) },
                            onManageRecurring = { settingsName = SettingsPage.RECURRING.name },
                            onOpenAssistant = if (modelInstaller.supported) ({ showAssistant = true }) else null,
                            onAdd = transactionsViewModel::showAddForm,
                        ),
                        Modifier.weight(1f).periodSwipe(explorer),
                    )
                    TransactionsRoute(transactionsViewModel)
                }
                AppDestination.TRANSACTIONS -> TransactionsRoute(
                    transactionsViewModel,
                    Modifier.weight(1f).periodSwipe(explorer),
                    headerContent = {
                        PeriodHeader(explorer, openFilters)
                        MovementsSearchField(explorer)
                        ActiveFilterChips(explorer, showText = false)
                    },
                    listContent = { ExplorerMovements(explorer, transactionsViewModel) },
                )
            }
        }
    }
    // 3. Una sola hoja de filtros para todas las pantallas que comparten selección.
    if (showFilters) FilterSheet(explorer) { showFilters = false }
}

/**
 * Elemento de la barra inferior para un destino.
 *
 * Entradas: destino, destino visible y acción de navegación.
 */
@Composable
private fun RowScope.NavItem(item: AppDestination, current: AppDestination, navigate: (AppDestination) -> Unit) {
    NavigationBarItem(
        selected = item == current,
        onClick = { navigate(item) },
        icon = { Icon(painterResource(item.iconRes), contentDescription = stringResource(item.contentDescriptionRes)) },
        label = { Text(stringResource(item.labelRes)) },
    )
}

/** Lo que necesita la página de Ajustes del asistente. */
private class AssistantSettingsDeps(
    val viewModel: AssistantViewModel,
    val installer: ModelInstallerViewModel,
    val onOpenGuide: () -> Unit,
)

/**
 * Ajustes a pantalla completa: el menú y sus páginas de gestión.
 *
 * Entradas: página visible, cambio de página (`null` cierra Ajustes), ViewModels de mensualidades,
 * categorías y asistente, tema y su alternancia, apertura opcional de seguridad y página de exportación.
 * Pasos: 1) atrás sube un nivel; 2) cada página lleva su barra con «volver».
 */
@Composable
private fun SettingsHost(page: SettingsPage, onPage: (SettingsPage?) -> Unit, recurring: RecurringExpensesViewModel,
    categories: CategoriesViewModel, assistant: AssistantSettingsDeps, darkTheme: Boolean, onToggleTheme: () -> Unit,
    onOpenSecurity: (() -> Unit)?, exportContent: @Composable () -> Unit) {
    // 1. Desde una página se vuelve al menú; desde el menú se cierra.
    val back = { onPage(if (page == SettingsPage.MENU) null else SettingsPage.MENU) }
    BackHandler(onBack = back)
    // 2. Barras de sistema respetadas como en el resto de la app.
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        when (page) {
            SettingsPage.MENU -> SettingsFrame(stringResource(R.string.settings_title), back) {
                SettingsMenu(darkTheme, onToggleTheme, onPage, onOpenSecurity, showAssistant = assistant.installer.supported)
            }
            SettingsPage.RECURRING -> SettingsFrame(stringResource(R.string.recurring_title), back) {
                RecurringExpensesRoute(recurring, Modifier.fillMaxSize())
            }
            SettingsPage.CATEGORIES -> SettingsFrame(stringResource(R.string.categories_title), back) {
                CategoriesRoute(categories, Modifier.fillMaxSize())
            }
            SettingsPage.ASSISTANT -> SettingsFrame(stringResource(R.string.settings_assistant), back) {
                AssistantModelSettings(assistant.viewModel, assistant.installer, assistant.onOpenGuide)
            }
            SettingsPage.REMINDER -> SettingsFrame(stringResource(R.string.reminder_title), back) { ReminderScreen() }
            SettingsPage.EXPORT -> SettingsFrame(stringResource(R.string.export_title), back) { exportContent() }
            // Aquí Luma ya está abierta: el móvil tiene bloqueo y al terminar se vuelve al menú.
            SettingsPage.WELCOME -> SettingsFrame(stringResource(R.string.settings_welcome), back) {
                WelcomeGuide(assistant.installer.welcomeAssistant, deviceSecure = true, stringResource(R.string.guide_finish),
                    onSetUpLock = {}, onFinish = { installAssistant ->
                        back()
                        if (installAssistant) assistant.installer.openGuide(explained = true)
                    })
            }
            SettingsPage.PRIVACY -> SettingsFrame(stringResource(R.string.settings_privacy), back) { PrivacyContent() }
            SettingsPage.LICENSES -> SettingsFrame(stringResource(R.string.settings_licenses), back) {
                LicensesContent()
            }
        }
    }
}
