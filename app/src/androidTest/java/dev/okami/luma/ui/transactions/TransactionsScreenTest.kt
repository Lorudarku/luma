package dev.okami.luma.ui.transactions

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.okami.luma.R
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.validation.AmountInputError
import dev.okami.luma.ui.string
import dev.okami.luma.ui.theme.LumaTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TransactionsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    /**
     * Verifica que la pantalla muestra errores de importe, fecha y descripción a la vez.
     *
     * Pasos: monta el formulario con errores, comprueba mensajes (con el móvil en horizontal hay que
     * desplazarse para verlos) y pulsa revisar para comprobar
     * que la acción se expone al ViewModel.
     */
    fun formShowsAllValidationErrorsAndReviewAction() {
        val callbacks = Callbacks()
        setScreen(
            emptyState().copy(
                isFormVisible = true,
                form = TransactionFormState(
                    dateText = "fecha inválida",
                    amountError = AmountInputError.EMPTY,
                    invalidDate = true,
                    descriptionTooLong = true,
                ),
            ),
            callbacks,
        )

        composeRule.onNodeWithText(string(R.string.amount_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.invalid_date)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.description_too_long))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.review)).performClick()

        assertTrue(callbacks.reviewClicked)
    }

    @Test
    /**
     * Verifica que eliminar requiere un segundo consentimiento explícito.
     *
     * Pasos: monta el estado de diálogo pendiente, comprueba su mensaje y confirma la acción.
     */
    fun deleteRequiresExplicitConfirmation() {
        val callbacks = Callbacks()
        setScreen(
            emptyState().copy(pendingDeleteId = "transaction-1"),
            callbacks,
        )

        composeRule.onNodeWithText(string(R.string.delete_transaction_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.delete)).performClick()

        assertTrue(callbacks.deleteConfirmed)
    }

    @Test
    /**
     * Verifica que el detalle de un movimiento expone editar, eliminar y el interruptor mensual,
     * también para ingresos.
     */
    fun detailSheetExposesActionsForIncomeToo() {
        val callbacks = Callbacks()
        val income = transaction().copy(type = TransactionType.INCOME)
        composeRule.setContent {
            LumaTheme {
                TransactionDetailSheet(income, category = null, isMonthlyActive = false, onDismiss = {},
                    onEdit = { callbacks.edited = income }, onDelete = { callbacks.deleted = income },
                    onRecurrenceChange = { callbacks.recurrenceEnabled = it })
            }
        }

        composeRule.onNodeWithContentDescription(string(R.string.monthly_expense)).performClick()
        composeRule.onNodeWithText(string(R.string.edit)).performClick()
        composeRule.onNodeWithText(string(R.string.delete)).performClick()

        assertEquals(true, callbacks.recurrenceEnabled)
        assertEquals(income, callbacks.edited)
        assertEquals(income, callbacks.deleted)
    }

    /**
     * Monta la pantalla pura con callbacks de prueba y un tema estable.
     *
     * Entradas: estado a renderizar y recolector de callbacks.
     * Efectos: reemplaza el contenido de la regla Compose para el caso actual.
     * Pasos: aplica el tema, conecta cada interacción y deja la pantalla lista para assertions.
     */
    private fun setScreen(state: TransactionsUiState, callbacks: Callbacks) {
        // 1. Las lambdas registran interacciones sin introducir un repositorio real.
        composeRule.setContent {
            LumaTheme {
                TransactionsScreen(
                    state = state,
                    onDismissForm = {},
                    onTypeChange = {},
                    onAmountChange = {},
                    onDateChange = {},
                    onDescriptionChange = {},
                    onCategoryChange = {},
                    onRepeatMonthlyChange = {},
                    onReview = { callbacks.reviewClicked = true },
                    onDismissSave = {},
                    onConfirmSave = {},
                    onDismissDelete = {},
                    onConfirmDelete = { callbacks.deleteConfirmed = true },
                    onDismissRecurrence = {},
                    onConfirmRecurrence = {},
                    onDismissError = {},
                )
            }
        }
    }

    /**
     * Construye el estado base de la pantalla sin diálogos abiertos.
     *
     * Salida: estado mínimo reutilizable por los tests de UI.
     */
    private fun emptyState() = TransactionsUiState(
        form = TransactionFormState(dateText = "30/08/2026"),
    )

    /**
     * Crea una transacción ficticia estable para verificar el contenido de una fila.
     *
     * Salida: modelo de dominio sin datos reales ni efectos externos.
     */
    private fun transaction() = Transaction(
        id = "transaction-1",
        type = TransactionType.EXPENSE,
        money = Money(1_250, "EUR"),
        occurredAt = Instant.parse("2026-08-30T10:00:00Z"),
        description = "Compra ficticia",
    )

    private class Callbacks {
        var reviewClicked = false
        var deleteConfirmed = false
        var edited: Transaction? = null
        var deleted: Transaction? = null
        var recurrenceEnabled: Boolean? = null
    }
}
