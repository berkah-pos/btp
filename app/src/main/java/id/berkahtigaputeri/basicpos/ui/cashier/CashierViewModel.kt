package id.berkahtigaputeri.basicpos.ui.cashier

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import id.berkahtigaputeri.basicpos.BuildConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import id.berkahtigaputeri.basicpos.domain.model.CheckoutLine
import id.berkahtigaputeri.basicpos.domain.model.CheckoutRequest
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.domain.model.StaticQrisConfiguration
import id.berkahtigaputeri.basicpos.domain.model.SaleReceipt
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import id.berkahtigaputeri.basicpos.ui.qristransfer.PersonalQrisTransferSessionManager
import id.berkahtigaputeri.basicpos.ui.qristransfer.PersonalQrisTransferSessionSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CashierCartItem(
    val product: Product,
    val quantity: Long
)

@OptIn(ExperimentalCoroutinesApi::class)
class CashierViewModel(
    private val repository: PosRepository,
    preferencesRepository: UserPreferencesRepository
) : ViewModel() {
    val staticQrisConfiguration: StateFlow<StaticQrisConfiguration> =
        preferencesRepository.staticQrisConfiguration.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            StaticQrisConfiguration()
        )
    private val query = MutableStateFlow("")
    private val inventory = repository.observeProducts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val searchQuery: StateFlow<String> = query.asStateFlow()

    val products: StateFlow<List<Product>> = query
        .flatMapLatest(repository::observeProducts)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val mutableCart = MutableStateFlow<List<CashierCartItem>>(emptyList())
    val cart: StateFlow<List<CashierCartItem>> = mutableCart.asStateFlow()

    private val mutableMessage = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutableMessage.asStateFlow()

    private val mutableReceipt = MutableStateFlow<SaleReceipt?>(null)
    val receipt: StateFlow<SaleReceipt?> = mutableReceipt.asStateFlow()

    private val mutableSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = mutableSubmitting.asStateFlow()

    /** Process-local QR lifecycle with no Room, DataStore, or backup dependency. */
    val personalQrisTransferSessionManager = PersonalQrisTransferSessionManager()
    val personalQrisTransferSession: StateFlow<PersonalQrisTransferSessionSnapshot> =
        personalQrisTransferSessionManager.state

    init {
        viewModelScope.launch {
            inventory.collect { latestProducts ->
                val latestById = latestProducts.associateBy { it.id }
                mutableCart.value = mutableCart.value.map { item ->
                    val latest = latestById[item.product.id]
                    item.copy(
                        product = latest ?: item.product.copy(stockQuantity = 0)
                    )
                }
            }
        }
    }

    fun updateQuery(value: String) {
        query.value = value
    }

    fun addProductByBarcode(barcode: String) {
        if (mutableSubmitting.value) return
        viewModelScope.launch {
            try {
                val product = repository.findProductByBarcode(barcode)
                if (product == null) {
                    mutableMessage.value = "Barcode $barcode belum terdaftar. Tambahkan pada menu Produk."
                } else {
                    addProduct(product)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value = error.message ?: "Barcode tidak dapat diproses."
            }
        }
    }

    fun addProduct(product: Product) {
        if (mutableSubmitting.value) return
        val current = mutableCart.value
        val existing = current.firstOrNull { it.product.id == product.id }
        val nextQuantity = runCatching {
            Math.addExact(existing?.quantity ?: 0L, 1L)
        }.getOrElse {
            mutableMessage.value = "Jumlah produk terlalu besar."
            return
        }
        if (product.stockQuantity < nextQuantity) {
            mutableMessage.value = "Stok ${product.name} tidak mencukupi."
            return
        }
        mutableCart.value = if (existing == null) {
            current + CashierCartItem(product, 1L)
        } else {
            current.map {
                if (it.product.id == product.id) it.copy(quantity = nextQuantity) else it
            }
        }
        mutableMessage.value = null
    }

    fun changeQuantity(productId: Long, delta: Long) {
        if (mutableSubmitting.value) return
        mutableCart.value = mutableCart.value.mapNotNull { item ->
            if (item.product.id != productId) return@mapNotNull item
            val next = runCatching { Math.addExact(item.quantity, delta) }.getOrNull()
                ?: run {
                    mutableMessage.value = "Jumlah produk terlalu besar."
                    return@mapNotNull item
                }
            when {
                next <= 0 -> null
                next > item.product.stockQuantity -> {
                    mutableMessage.value = "Jumlah melebihi stok ${item.product.name}."
                    item
                }
                else -> item.copy(quantity = next)
            }
        }
    }

    fun removeProduct(productId: Long) {
        if (mutableSubmitting.value) return
        mutableCart.value = mutableCart.value.filterNot { it.product.id == productId }
    }

    fun dismissMessage() {
        mutableMessage.value = null
    }

    fun clearReceipt() {
        mutableReceipt.value = null
    }

    fun activePersonalQrisTransferQrBitmap() =
        personalQrisTransferSessionManager.activeQrBitmap()

    fun invalidatePersonalQrisTransferSession() {
        personalQrisTransferSessionManager.invalidate()
    }

    fun onPersonalQrisTransferApplicationStopped() {
        personalQrisTransferSessionManager.onApplicationStopped()
    }

    fun validatePendingPersonalQrisTransferForRefresh(
        transactionId: Long,
        expectedAmountRupiah: Long,
        onValidated: () -> Unit
    ) {
        if (transactionId <= 0L || expectedAmountRupiah <= 0L) return
        viewModelScope.launch {
            try {
                val existing = repository.getPendingPersonalQrisTransferReceipt(transactionId)
                if (existing?.sale?.totalRupiah == expectedAmountRupiah) {
                    onValidated()
                } else {
                    mutableMessage.value =
                        "Transaksi QRIS Transfer tidak lagi berstatus pending atau nominalnya berubah."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value =
                    error.message ?: "Transaksi pending tidak dapat diperiksa."
            }
        }
    }

    /** Save a validated draft QR using the same atomic stock/sale/item checkout. */
    fun checkoutPersonalQrisTransfer(
        discountRupiah: Long,
        taxRupiah: Long,
        expectedTotalRupiah: Long
    ) {
        if (mutableSubmitting.value) return
        if (!BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED) {
            mutableMessage.value = "QRIS Transfer Pribadi hanya tersedia pada build pengujian."
            return
        }
        if (expectedTotalRupiah <= 0L || discountRupiah < 0L || taxRupiah < 0L) {
            mutableMessage.value = "Nominal transaksi tidak valid."
            return
        }

        val snapshot = personalQrisTransferSessionManager.state.value
        val session = snapshot.session
        val sessionAmount = session?.validationResult?.transferAmount?.rupiah
        if (
            snapshot.state != id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSessionState.ACTIVE ||
            snapshot.pendingTransactionId != null ||
            session?.pendingTransactionId != null ||
            sessionAmount != expectedTotalRupiah ||
            personalQrisTransferSessionManager.activeQrBitmap() == null
        ) {
            mutableMessage.value =
                "Pindai QR penerimaan baru yang valid dan sesuai total sebelum menyimpan transaksi."
            return
        }

        val currentCart = mutableCart.value
        if (currentCart.isEmpty()) {
            mutableMessage.value = "Keranjang masih kosong."
            return
        }
        val request = CheckoutRequest(
            lines = currentCart.map {
                CheckoutLine(productId = it.product.id, quantity = it.quantity)
            },
            discountRupiah = discountRupiah,
            taxRupiah = taxRupiah,
            paidRupiah = 0L,
            paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER,
            paymentReference = null,
            paymentConfirmedByCashier = false,
            paymentStatus = PaymentStatus.PENDING_VERIFICATION,
            expectedTotalRupiah = expectedTotalRupiah
        )

        mutableSubmitting.value = true
        viewModelScope.launch {
            try {
                val savedReceipt =
                    repository.createPendingPersonalQrisTransferTransaction(request)
                val sessionBound = personalQrisTransferSessionManager.bindPendingTransaction(
                    transactionId = savedReceipt.sale.id,
                    expectedAmountRupiah = savedReceipt.sale.totalRupiah
                )
                mutableCart.value = emptyList()
                mutableReceipt.value = savedReceipt
                mutableMessage.value = if (sessionBound) {
                    "Transaksi QRIS Transfer tersimpan. Pembayaran belum dikonfirmasi; tampilkan QR aktif kepada pengirim."
                } else {
                    "Transaksi tersimpan sebagai pending. Pindai QR penerimaan baru untuk menampilkannya."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value =
                    error.message ?: "Transaksi QRIS Transfer tidak dapat disimpan."
            } finally {
                mutableSubmitting.value = false
            }
        }
    }

    fun checkout(
        discountRupiah: Long,
        taxRupiah: Long,
        paidRupiah: Long,
        paymentMethod: PaymentMethod = PaymentMethod.CASH,
        paymentReference: String? = null,
        paymentConfirmedByCashier: Boolean = false,
        paymentStatus: PaymentStatus = PaymentStatus.PAID
    ) {
        if (mutableSubmitting.value) return

        if (paymentStatus == PaymentStatus.PENDING_VERIFICATION && paymentMethod != PaymentMethod.QRIS_STATIC) {
            mutableMessage.value = "Status menunggu verifikasi hanya berlaku untuk pembayaran QRIS Statis."
            return
        }
        val isPendingQris = paymentMethod == PaymentMethod.QRIS_STATIC &&
            paymentStatus == PaymentStatus.PENDING_VERIFICATION
        if (isPendingQris && paymentConfirmedByCashier) {
            mutableMessage.value = "QRIS menunggu verifikasi tidak boleh ditandai telah dikonfirmasi."
            return
        }
        if (paymentMethod == PaymentMethod.QRIS_STATIC && !staticQrisConfiguration.value.let {
                it.enabled && it.isConfigured
            }) {
            mutableMessage.value = "QRIS Statis belum diaktifkan pada Pengaturan."
            return
        }
        if (
            paymentMethod == PaymentMethod.QRIS_STATIC &&
            paymentStatus == PaymentStatus.PAID &&
            !paymentConfirmedByCashier
        ) {
            mutableMessage.value = "Konfirmasi pembayaran QRIS setelah memeriksa dana pada kanal resmi merchant melalui penyedia QRIS."
            return
        }
        if (
            paymentMethod == PaymentMethod.QRIS_STATIC &&
            !isPendingQris &&
            paymentReference.orEmpty().length > 100
        ) {
            mutableMessage.value = "Nomor referensi pembayaran maksimal 100 karakter."
            return
        }
        val currentCart = mutableCart.value
        if (currentCart.isEmpty()) {
            mutableMessage.value = "Keranjang masih kosong."
            return
        }

        viewModelScope.launch {
            mutableSubmitting.value = true
            try {
                val request = CheckoutRequest(
                    lines = currentCart.map {
                        CheckoutLine(productId = it.product.id, quantity = it.quantity)
                    },
                    discountRupiah = discountRupiah,
                    taxRupiah = taxRupiah,
                    paidRupiah = if (isPendingQris) 0L else paidRupiah,
                    paymentMethod = paymentMethod,
                    paymentReference = if (isPendingQris) null else paymentReference,
                    paymentConfirmedByCashier = if (isPendingQris) false else paymentConfirmedByCashier,
                    paymentStatus = paymentStatus
                )
                val savedReceipt = if (isPendingQris) {
                    repository.createPendingQrisTransaction(request)
                } else {
                    repository.checkout(request)
                }
                mutableCart.value = emptyList()
                mutableReceipt.value = savedReceipt
                mutableMessage.value = when {
                    isPendingQris ->
                        "Transaksi QRIS disimpan dan menunggu verifikasi. Pembayaran belum dikonfirmasi."
                    paymentMethod == PaymentMethod.QRIS_STATIC ->
                        "Pembayaran QRIS yang telah Anda verifikasi berhasil dicatat."
                    else ->
                        "Transaksi berhasil disimpan."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableMessage.value = error.message ?: "Transaksi tidak dapat disimpan."
            } finally {
                mutableSubmitting.value = false
            }
        }
    }

    override fun onCleared() {
        personalQrisTransferSessionManager.invalidate()
        super.onCleared()
    }

    class Factory(
        private val repository: PosRepository,
        private val preferencesRepository: UserPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(CashierViewModel::class.java)) {
                return CashierViewModel(repository, preferencesRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
