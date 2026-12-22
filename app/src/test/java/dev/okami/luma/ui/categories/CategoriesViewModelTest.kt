package dev.okami.luma.ui.categories

import dev.okami.luma.MainDispatcherRule
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.repository.CategoryRepository
import dev.okami.luma.domain.validation.AmountInputError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CategoriesViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Comprueba que el catálogo observado termina la carga y que borrar exige confirmación. */
    @Test
    fun `observes the catalog and deletes only after confirmation`() = runTest {
        val category = Category("food", "Alimentación", "🍎", false)
        val repository = FakeCategoryRepository(listOf(category))
        val viewModel = CategoriesViewModel(repository)
        runCurrent()

        assertFalse(viewModel.uiState.value.isLoading)
        assertEquals(listOf(category), viewModel.uiState.value.categories)

        viewModel.requestDelete(category.id)
        assertTrue(repository.deleted.isEmpty())
        viewModel.confirmDelete()
        runCurrent()

        assertEquals(listOf(category.id), repository.deleted)
        assertNull(viewModel.uiState.value.pendingDeleteId)
    }

    /** Comprueba que un nombre vacío se rechaza sin escribir y que uno válido se guarda recortado. */
    @Test
    fun `validates the form before saving a trimmed category`() = runTest {
        val repository = FakeCategoryRepository(emptyList())
        val viewModel = CategoriesViewModel(repository) { "new-id" }
        runCurrent()

        viewModel.showAddForm()
        viewModel.updateName("   ")
        viewModel.save()
        assertTrue(viewModel.uiState.value.form.invalidName)

        viewModel.updateName("  Mascotas  ")
        viewModel.updateEmoji("🐶")
        viewModel.save()
        runCurrent()

        assertEquals(listOf(Category("new-id", "Mascotas", "🐶", false)), viewModel.uiState.value.categories)
        assertFalse(viewModel.uiState.value.isFormVisible)
    }

    /** El límite es opcional: se rechaza si no es válido, se guarda exacto, sobrevive a otra edición y se quita vaciándolo. */
    @Test
    fun `saves keeps and clears the monthly limit`() = runTest {
        val repository = FakeCategoryRepository(listOf(Category("food", "Comida", "🍎", true)))
        val viewModel = CategoriesViewModel(repository)
        runCurrent()
        fun current() = viewModel.uiState.value.categories.single()

        viewModel.edit(current())
        viewModel.updateLimit("0")
        viewModel.save()
        assertEquals(AmountInputError.NON_POSITIVE, viewModel.uiState.value.form.limitError)
        viewModel.updateLimit("200,50")
        viewModel.save()
        runCurrent()
        assertEquals(Category("food", "Comida", "🍎", true, Money(20050, "EUR")), current())

        viewModel.edit(current())
        viewModel.updateName("Alimentación")
        viewModel.save()
        runCurrent()
        assertEquals(Money(20050, "EUR"), current().monthlyLimit)

        viewModel.edit(current())
        viewModel.updateLimit(" ")
        viewModel.save()
        runCurrent()
        assertNull(current().monthlyLimit)
    }

    private class FakeCategoryRepository(initial: List<Category>) : CategoryRepository {
        private val categories = MutableStateFlow(initial)
        val deleted = mutableListOf<String>()

        /** Expone el catálogo mutable usado por el ViewModel. */
        override fun observeCategories(): Flow<List<Category>> = categories

        /** Añade una categoría y publica la lista resultante. */
        override suspend fun add(category: Category) {
            categories.value += category
        }

        /** Sustituye una categoría por identificador. */
        override suspend fun update(category: Category) {
            categories.value = categories.value.map { if (it.id == category.id) category else it }
        }

        /** Registra y elimina una categoría del catálogo simulado. */
        override suspend fun delete(id: String) {
            deleted += id
            categories.value = categories.value.filterNot { it.id == id }
        }
    }
}
