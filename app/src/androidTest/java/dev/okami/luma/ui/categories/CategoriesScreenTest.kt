package dev.okami.luma.ui.categories

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.ui.string
import dev.okami.luma.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CategoriesScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val category = Category("food", "Alimentación", "🍎", false)

    @Test
    /**
     * Comprueba que cada categoría de la lista expone editar y eliminar con la categoría correcta.
     */
    fun listExposesEditAndDeleteActions() {
        var edited: Category? = null
        var deleted: Category? = null
        setScreen(CategoriesUiState(categories = listOf(category), isLoading = false),
            onEdit = { edited = it }, onDelete = { deleted = it })

        composeRule.onNodeWithText("Alimentación").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.edit)).performClick()
        composeRule.onNodeWithText(string(R.string.delete)).performClick()

        assertEquals(category, edited)
        assertEquals(category, deleted)
    }

    /** Monta la pantalla controlada con callbacks sin persistencia. */
    private fun setScreen(
        state: CategoriesUiState,
        onEdit: (Category) -> Unit = {},
        onDelete: (Category) -> Unit = {},
    ) {
        composeRule.setContent {
            LumaTheme {
                CategoriesScreen(
                    state = state,
                    onAdd = {},
                    onEdit = onEdit,
                    onDelete = onDelete,
                    onDismissForm = {},
                    onNameChange = {},
                    onEmojiChange = {},
                    onLimitChange = {},
                    onSave = {},
                    onDismissDelete = {},
                    onConfirmDelete = {},
                    onDismissError = {},
                )
            }
        }
    }
}
