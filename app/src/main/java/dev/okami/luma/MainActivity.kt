package dev.okami.luma

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import dev.okami.luma.data.CsvExportRepository
import dev.okami.luma.demo.DemoData
import dev.okami.luma.reminder.DailyReminder
import dev.okami.luma.security.DatabaseKeyManager
import dev.okami.luma.security.EncryptedBackupRepository
import dev.okami.luma.security.PendingBackup
import dev.okami.luma.security.VaultSession
import dev.okami.luma.security.VaultSessionManager
import dev.okami.luma.security.VaultStatus
import dev.okami.luma.ui.LumaApp
import dev.okami.luma.ui.assistant.AssistantViewModel
import dev.okami.luma.ui.assistant.ModelInstallerViewModel
import dev.okami.luma.ui.categories.CategoriesViewModel
import dev.okami.luma.ui.common.ExitConfirmation
import dev.okami.luma.ui.explorer.ExplorerViewModel
import dev.okami.luma.ui.export.ExportScreen
import dev.okami.luma.ui.export.ExportViewModel
import dev.okami.luma.ui.recurring.RecurringExpensesViewModel
import dev.okami.luma.ui.security.LockedScreen
import dev.okami.luma.ui.security.SecurityScreen
import dev.okami.luma.ui.security.SecurityViewModel
import dev.okami.luma.ui.theme.LumaTheme
import dev.okami.luma.ui.theme.ThemePreferenceStore
import dev.okami.luma.ui.transactions.TransactionsViewModel
import dev.okami.luma.ui.welcome.WelcomeGuide
import dev.okami.luma.ui.welcome.WelcomeStore
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {
    private val vault: VaultSessionManager by viewModels()
    // El instalador del modelo sobrevive al bloqueo que provoca abrir el selector de archivos.
    private val modelInstaller: ModelInstallerViewModel by viewModels {
        (application as LumaApplication).let { ModelInstallerViewModel.factory(it.modelStore, it.modelDownloads) }
    }
    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) modelInstaller.import(uri)
    }
    private var authenticating = false
    private val themePreference by lazy { ThemePreferenceStore(applicationContext) }
    private val welcomeStore by lazy { WelcomeStore(applicationContext) }
    // La guía de inicio va antes que la huella: mientras está abierta no se pide ni se crea nada.
    private var welcomeOpen by mutableStateOf(false)
    private var deviceSecure by mutableStateOf(true)
    private val exportDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        // La copia ya está cifrada: se escribe ahora, con Luma bloqueada, y nunca queda un archivo vacío.
        vault.deliverBackup(uri)
    }
    // El CSV lleva los datos sin cifrar: la pantalla avisa y pide confirmación antes de abrir el selector.
    private val exportCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vault.csvDocument = uri
    }
    private val importDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vault.document = uri
        else if (vault.recovering) vault.cancelRecovery()
    }
    private val credential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        authenticating = false
        // La pantalla de credencial detuvo Luma; volver de ella no es una entrada nueva.
        vault.automaticUnlock.consume()
        if (result.resultCode == RESULT_OK && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) vault.authenticated()
    }

    /**
     * Prepara la ventana antes de montar Compose; crea los ViewModels solo tras desbloquear.
     *
     * Pasos: 1) oculta superposiciones de otras apps; 2) resuelve el tema elegido (o el del sistema) y ajusta el
     * contraste de las barras del sistema; 3) compone la confirmación de salida y después la guía de inicio
     * (solo la primera vez), el bloqueo o la sesión abierta.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Un arranque nuevo no espera ningún selector: una copia que quedó sin guardar ya no sirve.
        if (savedInstanceState == null) PendingBackup(applicationContext).discard()
        // Quien ya tiene datos conoce Luma: al actualizar no se le muestra la guía.
        welcomeOpen = !welcomeStore.seen && !DatabaseKeyManager.hasLocalVault(applicationContext)
        // 1. Las capturas se permiten por decisión del usuario; las superposiciones siguen ocultas.
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        enableEdgeToEdge()
        setContent {
            // 2. La elección explícita prevalece; sin ella, Luma sigue al sistema.
            var darkOverride by remember { mutableStateOf(themePreference.readDarkTheme()) }
            val darkTheme = darkOverride ?: isSystemInDarkTheme()
            DisposableEffect(darkTheme) {
                // Los iconos de las barras del sistema siguen al tema de la app, no solo al del sistema.
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                // La barra inferior de Luma ya pinta su fondo; sin esto Android añade un velo claro.
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                onDispose {}
            }
            val toggleTheme = {
                val next = !darkTheme
                darkOverride = next
                themePreference.writeDarkTheme(next)
            }
            // 3. El bloqueo debe desmontar también los secretos de Compose cuando la Activity está parada.
            val status by vault.status.collectAsState()
            LumaTheme(darkTheme = darkTheme) {
                // Antes que el resto: solo atiende «atrás» cuando ninguna pantalla puede retroceder.
                ExitConfirmation(onExit = ::finish)
                val session = vault.session
                if (welcomeOpen) WelcomeGuide(
                    modelInstaller.welcomeAssistant, deviceSecure, stringResource(R.string.welcome_enter),
                    onSetUpLock = ::openLockSettings, onFinish = ::finishWelcome,
                    modifier = Modifier.systemBarsPadding(),
                ) else if (status == VaultStatus.OPEN && session != null) {
                    key(session) {
                        SessionContent(session, darkTheme, toggleTheme)
                    }
                } else LockedScreen(status, ::authenticate, onRecover = {
                    if (!vault.recovering) vault.beginRecovery()
                    importDocument.launch(arrayOf("*/*"))
                }, restored = vault.restored)
            }
        }
    }

    /**
     * Monta la app desbloqueada con ViewModels ligados al propietario de la sesión.
     *
     * Entradas: sesión abierta (al bloquear, su almacén de ViewModels se limpia con ella), tema
     * aplicado y acción para alternarlo.
     * Efectos: compone la recuperación pendiente o la app completa con su pantalla de seguridad.
     * Pasos: 1) obtiene cada ViewModel con su factory; 2) si hay recuperación en curso solo muestra
     * esa pantalla; 3) en otro caso compone [LumaApp] con la seguridad accesible desde la cabecera.
     */
    @Composable
    private fun SessionContent(session: VaultSession, darkTheme: Boolean, onToggleTheme: () -> Unit) {
        // 1. Las factories reciben repositorios de esta sesión; nada queda en ámbito global.
        val container = session.container
        val transactions = ViewModelProvider(session, TransactionsViewModel.factory(
            container.transactionRepository, container.categoryRepository,
            container.recurringExpenseRepository,
        ))[TransactionsViewModel::class.java]
        val categories = ViewModelProvider(session, CategoriesViewModel.factory(
            container.categoryRepository,
        ))[CategoriesViewModel::class.java]
        val recurring = ViewModelProvider(session, RecurringExpensesViewModel.factory(
            container.recurringExpenseRepository, container.categoryRepository, container.monthlySuggestionRepository,
        ))[RecurringExpensesViewModel::class.java]
        val explorer = ViewModelProvider(session, ExplorerViewModel.factory(
            container.explorerRepository, container.categoryRepository,
        ))[ExplorerViewModel::class.java]
        // El asistente vive con la sesión: al bloquear se libera el modelo y se olvida el chat.
        val assistant = ViewModelProvider(session, AssistantViewModel.factory(
            container.transactionRepository, container.recurringExpenseRepository,
            container.categoryRepository, (application as LumaApplication).modelStore,
            adjustmentNote = getString(R.string.assistant_adjust_note),
        ))[AssistantViewModel::class.java]
        val security = ViewModelProvider(session, SecurityViewModel.factory(
            EncryptedBackupRepository(applicationContext, session.database),
        ))[SecurityViewModel::class.java]

        val export = ViewModelProvider(session, ExportViewModel.factory(
            CsvExportRepository(applicationContext, session.database),
        ))[ExportViewModel::class.java]

        // La demo siembra datos ficticios en una bóveda vacía; fuera de ella no hace nada.
        androidx.compose.runtime.LaunchedEffect(session) { DemoData.seedIfEmpty(container) }
        if (vault.recovering) {
            // 2. Una recuperación iniciada desde el bloqueo no da acceso al resto de la app.
            BackHandler { vault.cancelRecovery() }
            SecurityScreen(
                security,
                vault.document, onConsumed = { vault.document = null }, onChooseDestination = {},
                onImport = { importDocument.launch(arrayOf("*/*")) }, onBack = vault::cancelRecovery,
                onErase = {}, recoveryOnly = true, onRestored = vault::completeRecovery,
            )
        } else {
            // 3. Exportar, importar y borrar pasan siempre por la pantalla de seguridad.
            LumaApp(transactions, recurring, explorer, categories, assistant, modelInstaller,
                onPickModel = { pickModel.launch(arrayOf("application/octet-stream", "*/*")) },
                exportContent = {
                    ExportScreen(export, vault.csvDocument, onConsumed = { vault.csvDocument = null },
                        onChooseFile = { exportCsv.launch("luma-${LocalDate.now()}.csv") })
                },
                showExport = vault.csvDocument != null,
                darkTheme = darkTheme, onToggleTheme = onToggleTheme,
                securityContent = { onBack ->
                    SecurityScreen(
                        security,
                        vault.document, onConsumed = { vault.document = null },
                        onChooseDestination = { exportDocument.launch("luma-${LocalDate.now()}.lumabackup") },
                        onImport = { vault.beginRecovery(); importDocument.launch(arrayOf("application/octet-stream", "*/*")) },
                        onBack = onBack, onErase = vault::erase,
                        delivery = vault.backupDelivery, onDeliveryShown = vault::consumeDelivery,
                    )
                }, showSecurityInitially = vault.document != null || vault.backupDelivery != null)
        }
    }

    /**
     * Cierra la guía de inicio y entra en Luma por primera vez.
     *
     * Entrada: si el usuario pidió el asistente. Efectos: no se vuelve a abrir sola; la descarga del
     * asistente se ofrece al entrar solo si la pidió; se pide la huella o el PIN.
     */
    private fun finishWelcome(installAssistant: Boolean) {
        welcomeStore.markSeen()
        welcomeOpen = false
        if (installAssistant) modelInstaller.openGuide(explained = true) else modelInstaller.closeGuide()
        authenticate()
    }

    /** Abre el ajuste de Android para poner PIN, patrón o contraseña; si el móvil no lo tiene, los de seguridad. */
    private fun openLockSettings() {
        try {
            startActivity(Intent(DevicePolicyManager.ACTION_SET_NEW_PASSWORD))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
    }

    /** Pide la huella o la credencial sin esperar al botón, una vez por entrada; ver [AutomaticUnlock]. */
    private fun authenticateIfDue() {
        if (!welcomeOpen && vault.automaticUnlock.isDue(vault.status.value, authenticating)) authenticate()
    }

    /** Prepara Keystore en IO y pide autenticación; no exige hardware ni abre anticipadamente Room. */
    private fun authenticate() {
        if (authenticating) return
        authenticating = true
        lifecycleScope.launch {
            try {
                // 1. Se exige una credencial configurada, no una gama de hardware determinada.
                withContext(Dispatchers.IO) { vault.keyManager.prepare() }
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    authenticating = false
                    return@launch
                }
                vault.automaticUnlock.consume()
                if (BuildConfig.DEMO_VAULT) {
                    // Demo de depuración: su clave no exige autenticación y solo contiene datos ficticios.
                    authenticating = false
                    vault.authenticated()
                    return@launch
                }
                if (Build.VERSION.SDK_INT < 30) {
                    @Suppress("DEPRECATION")
                    val intent = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(getString(R.string.vault_title), getString(R.string.vault_unlock))
                    credential.launch(requireNotNull(intent))
                } else {
                    // 2. Cada entrada exige un diálogo nuevo además de la restricción Keystore.
                    val prompt = BiometricPrompt(this@MainActivity, ContextCompat.getMainExecutor(this@MainActivity), object : BiometricPrompt.AuthenticationCallback() {
                        /** Autoriza una apertura después de la confirmación del sistema. */
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            authenticating = false
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) vault.authenticated()
                        }
                        /** Una cancelación conserva el bloqueo y los archivos; si fue por salir de Luma, llega al volver. */
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            authenticating = false
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) authenticateIfDue()
                        }
                    })
                    prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
                        .setTitle(getString(R.string.vault_title))
                        .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
                        .build())
                }
            } catch (error: CancellationException) {
                authenticating = false
                throw error
            } catch (_: Exception) {
                authenticating = false
                vault.fail()
            }
        }
    }

    /**
     * Al volver a primer plano: retoma la descarga del asistente si falta y renueva la alarma del
     * recordatorio (Android la olvida si se fuerza el cierre).
     */
    override fun onStart() {
        super.onStart()
        // Solo con Wi-Fi salvo que el usuario haya aceptado datos móviles; ver ModelDownloadController.
        (application as LumaApplication).modelDownloads.startIfWanted()
        DailyReminder(this).schedule()
    }

    /**
     * Pide el desbloqueo al entrar; aquí ya se conoce el resultado de los selectores de archivos y de la
     * credencial. Relee si el móvil tiene bloqueo: el usuario puede volver de ponerlo desde la guía de inicio.
     */
    override fun onResume() {
        super.onResume()
        deviceSecure = getSystemService(KeyguardManager::class.java).isDeviceSecure
        authenticateIfDue()
    }

    /** Bloquea al abandonar la aplicación; rotación no destruye la sesión vigente. */
    override fun onStop() {
        vault.automaticUnlock.onStop(isChangingConfigurations, authenticating)
        if (!isChangingConfigurations) vault.lock()
        super.onStop()
    }
}
