package id.berkahtigaputeri.basicpos.ui.cashier

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.BerkahPosTestApplication
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PurchaseLineInput
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CashierSavedStateRestorationTest {

    private val application: BerkahPosTestApplication
        get() = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as BerkahPosTestApplication

    @Test
    fun restoresCartByProductIdAndQuantityUsingCurrentRoomProduct() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8)
        val repository = application.container.production.posRepository
        val preferences = application.container.production.preferencesRepository
        repository.saveProduct(
            Product(
                name = "Saved draft $suffix",
                sku = "SAVED-$suffix",
                priceRupiah = 12_500L,
                stockQuantity = 5L,
                inputAverageCostRupiah = 10_000L
            )
        )
        val originalProduct = repository.observeProducts()
            .first { products -> products.any { it.sku == "SAVED-$suffix" } }
            .single { it.sku == "SAVED-$suffix" }

        val originalHandle = SavedStateHandle()
        val originalViewModel = CashierViewModel(
            repository = repository,
            preferencesRepository = preferences,
            savedStateHandle = originalHandle
        )
        withTimeout(10_000) { originalViewModel.isCartDraftReady.first { it } }

        originalViewModel.addProduct(originalProduct)

        val savedIds = requireNotNull(originalHandle.get<LongArray>("cashier.cart.productIds"))
        val savedQuantities = requireNotNull(originalHandle.get<LongArray>("cashier.cart.quantities"))
        assertEquals(listOf(originalProduct.id), savedIds.toList())
        assertEquals(listOf(1L), savedQuantities.toList())

        // Change stock through the inventory purchase workflow; product editing must not
        // directly alter stock. Then edit only the selling price while preserving stock.
        repository.recordPurchase(
            PurchaseRequest(
                lines = listOf(
                    PurchaseLineInput(
                        productId = originalProduct.id,
                        quantity = 1L,
                        unitPurchaseCostRupiah = 10_000L
                    )
                )
            )
        )
        val currentProduct = repository.observeProducts()
            .first { products -> products.any { it.id == originalProduct.id && it.stockQuantity == 6L } }
            .single { it.id == originalProduct.id }
        repository.saveProduct(currentProduct.copy(priceRupiah = 15_000L))

        // A new handle populated from the saved-state bundle simulates process recreation.
        val restoredHandle = SavedStateHandle(
            mapOf(
                "cashier.cart.productIds" to savedIds,
                "cashier.cart.quantities" to savedQuantities
            )
        )
        val restoredViewModel = CashierViewModel(
            repository = repository,
            preferencesRepository = preferences,
            savedStateHandle = restoredHandle
        )
        withTimeout(10_000) { restoredViewModel.isCartDraftReady.first { it } }

        val restoredItem = restoredViewModel.cart.value.single()
        assertEquals(originalProduct.id, restoredItem.product.id)
        assertEquals(1L, restoredItem.quantity)
        assertEquals(15_000L, restoredItem.product.priceRupiah)
        assertEquals(6L, restoredItem.product.stockQuantity)
    }

    @Test
    fun discardsCartWhenPreviousCheckoutWasInterrupted() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8)
        val repository = application.container.production.posRepository
        val preferences = application.container.production.preferencesRepository
        repository.saveProduct(
            Product(
                name = "Interrupted draft $suffix",
                sku = "INTERRUPTED-$suffix",
                priceRupiah = 10_000L,
                stockQuantity = 5L,
                inventoryValueRupiah = 25_000L
            )
        )
        val product = repository.observeProducts()
            .first { products -> products.any { it.sku == "INTERRUPTED-$suffix" } }
            .single { it.sku == "INTERRUPTED-$suffix" }

        val restoredHandle = SavedStateHandle(
            mapOf(
                "cashier.cart.productIds" to longArrayOf(product.id),
                "cashier.cart.quantities" to longArrayOf(2L),
                "cashier.checkout.inProgress" to true
            )
        )
        val viewModel = CashierViewModel(
            repository = repository,
            preferencesRepository = preferences,
            savedStateHandle = restoredHandle
        )
        withTimeout(10_000) { viewModel.isCartDraftReady.first { it } }

        assertTrue(viewModel.cart.value.isEmpty())
        assertTrue(viewModel.message.value.orEmpty().contains("Riwayat transaksi"))
        assertEquals(false, restoredHandle.get<Boolean>("cashier.checkout.inProgress"))
    }
}
