package id.berkahtigaputeri.basicpos.ui.purchases

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PurchaseViewModel(
    private val repository: PosRepository
) : ViewModel() {
    val products: StateFlow<List<Product>> = repository.observeProducts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val purchases = repository.observePurchases()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val mutableMessage = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutableMessage.asStateFlow()

    private val mutableIsSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = mutableIsSaving.asStateFlow()

    private val mutableIsRecordingLoss = MutableStateFlow(false)
    val isRecordingLoss: StateFlow<Boolean> = mutableIsRecordingLoss.asStateFlow()

    fun dismissMessage() {
        mutableMessage.value = null
    }

    fun savePurchase(request: PurchaseRequest, onSaved: () -> Unit) {
        // Guard synchronously so two rapid taps cannot enqueue duplicate purchases.
        if (mutableIsSaving.value) return
        mutableIsSaving.value = true
        viewModelScope.launch {
            try {
                val saved = repository.recordPurchase(request)
                mutableMessage.value =
                    "Pembelian ${saved.purchaseNumber} tersimpan. Stok dan nilai modal rata-rata sudah diperbarui."
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Keep the form draft intact; the screen can display this validation/storage error.
                mutableMessage.value = error.message ?: "Pembelian tidak dapat disimpan."
            } finally {
                mutableIsSaving.value = false
            }
        }
    }

    fun recordLoss(request: StockLossRequest, onSaved: () -> Unit = {}) {
        // Set the flag before launching so repeated confirmation taps cannot enqueue
        // the same stock-loss operation while the Room transaction is still running.
        if (mutableIsRecordingLoss.value) return
        mutableIsRecordingLoss.value = true
        mutableMessage.value = null
        viewModelScope.launch {
            try {
                repository.recordStockLoss(request)
                mutableMessage.value = "Kehilangan stok berhasil dicatat."
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The dialog and draft remain available so the cashier can correct/retry.
                mutableMessage.value = error.message ?: "Kehilangan stok tidak dapat dicatat."
            } finally {
                mutableIsRecordingLoss.value = false
            }
        }
    }

    class Factory(
        private val repository: PosRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PurchaseViewModel::class.java)) {
                return PurchaseViewModel(repository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
