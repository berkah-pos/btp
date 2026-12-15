package id.berkahtigaputeri.basicpos.ui.cashier

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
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
    preferencesRepository: UserPreferencesRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle()
) : ViewModel() {
    val staticQrisConfiguration: StateFlow<StaticQrisConfiguration> =
        preferencesRepository.staticQrisConfiguration.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            StaticQrisConfiguration()
        )
    private val query = MutableStateFlow("")
    private val observationRetryToken = MutableStateFlow(0)
    private val mutableCatalogObservationError = MutableStateFlow<String?>(null)
    private val mutableInventoryObservationError = MutableStateFlow<String?>(null)
    val observationError: StateFlow<String?> = combine(
        mutableCatalogObservationError,
        mutableInventoryObservationError
    ) { catalogError, inventoryError ->
        catalogError ?: inventoryError
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val searchQuery: StateFlow<String> = query.asStateFlow()

    val products: StateFlow<List<Product>> = combine(query, observationRetryToken) { value, _ -> value }
        .flatMapLatest { search ->
            repository.observeProducts(search)
                .onEach { mutableCatalogObservationError.value = null }
                .catch { error ->
                    mutableCatalogObservationError.value =
                        error.message ?: "Katalog produk tidak dapat dimuat. Periksa penyimpanan lokal."
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val mutableCart = MutableStateFlow<List<CashierCartItem>>(emptyList())
    val cart: StateFlow<List<CashierCartItem>> = mutableCart.asStateFlow()
    private val mutableCartDraftReady = MutableStateFlow(false)
    val isCartDraftReady: StateFlow<Boolean> = mutableCartDraftReady.asStateFlow()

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

    private val interruptedCheckoutOnRestore =
        savedStateHandle.get<Boolean>(KEY_CHECKOUT_IN_PROGRESS) == true
    private var cartDraftRestored = false

    init {
        if (interruptedCheckoutOnRestore) {
            savedStateHandle[KEY_CHECKOUT_IN_PROGRESS] = false
            clearSavedCartDraft()
            mutableMessage.value =
                "Checkout sebelumnya terputus. Periksa Riwayat transaksi sebelum mengulangi penjualan."
        }

        viewModelScope.launch {
            observationRetryToken.flatMapLatest {
                repository.observeProducts()
                    .onEach { mutableInventoryObservationError.value = null }
                    .catch { error ->
                        mutableInventoryObservationError.value =
                            error.message ?: "Data persediaan tidak dapat dimuat. Periksa penyimpanan lokal."
                    }
            }.collect { latestProducts ->
                val latestById = latestProducts.associateBy { it.id }
                if (!cartDraftRestored) {
                    cartDraftRestored = true
                    if (!interruptedCheckoutOnRestore) {
                        val savedIds = savedStateHandle.get<LongArray>(KEY_CART_PRODUCT_IDS) ?: longArrayOf()
                        val savedQuantities =
                            savedStateHandle.get<LongArray>(KEY_CART_QUANTITIES) ?: longArrayOf()
                        var discardedLines = 0
                        mutableCart.value = savedIds.indices.mapNotNull { index ->
                            val product = latestById[savedIds[index]]
                            val quantity = savedQuantities.getOrNull(index) ?: 0L
                            if (product == null || quantity <= 0L) {
                                discardedLines += 1
                                null
                            } else {
                                CashierCartItem(product, quantity)
                            }
                        }
                        if (discardedLines > 0) {
                            mutableMessage.value =
                                "$discardedLines item draft tidak dipulihkan karena produk sudah tidak tersedia. Periksa keranjang sebelum checkout."
                        }
                    }
                } else {
                    mutableCart.value = mutableCart.value.map { item ->
                        val latest = latestById[item.product.id]
                        item.copy(
                            product = latest ?: item.product.copy(stockQuantity = 0)
                        )
                    }
                }
                persistCartDraft()
                mutableCartDraftReady.value = true
            }
        }
    }

    fun retryObservations() {
        mutableCatalogObservationError.value = null
        mutableInventoryObservationError.value = null
        observationRetryToken.value += 1
    }

    private fun persistCartDraft() {
        savedStateHandle[KEY_CART_PRODUCT_IDS] =
            mutableCart.value.map { it.product.id }.toLongArray()
        savedStateHandle[KEY_CART_QUANTITIES] =
            mutableCart.value.map { it.quantity }.toLongArray()
    }

    private fun clearSavedCartDraft() {
        savedStateHandle[KEY_CART_PRODUCT_IDS] = longArrayOf()
        savedStateHandle[KEY_CART_QUANTITIES] = longArrayOf()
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
        if (!mutableCartDraftReady.value) {
            mutableMessage.value = "Data keranjang sedang dipulihkan. Coba tambahkan produk kembali setelah katalog siap."
            return
        }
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
        persistCartDraft()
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
        persistCartDraft()
    }

    fun removeProduct(productId: Long) {
        if (mutableSubmitting.value) return
        mutableCart.value = mutableCart.value.filterNot { it.product.id == productId }
        persistCartDraft()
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
        if (!mutableCartDraftReady.value) {
            mutableMessage.value = "Keranjang belum siap. Periksa kembali produk sebelum checkout."
            return
        }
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
        savedStateHandle[KEY_CHECKOUT_IN_PROGRESS] = true
        viewModelScope.launch {
            try {
                val savedReceipt =
                    repository.createPendingPersonalQrisTransferTransaction(request)
                val sessionBound = personalQrisTransferSessionManager.bindPendingTransaction(
                    transactionId = savedReceipt.sale.id,
                    expectedAmountRupiah = savedReceipt.sale.totalRupiah
                )
                mutableCart.value = emptyList()
                persistCartDraft()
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
                savedStateHandle[KEY_CHECKOUT_IN_PROGRESS] = false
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
        if (!mutableCartDraftReady.value) {
            mutableMessage.value = "Keranjang belum siap. Periksa kembali produk sebelum checkout."
            return
        }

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

        mutableSubmitting.value = true
        savedStateHandle[KEY_CHECKOUT_IN_PROGRESS] = true
        viewModelScope.launch {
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
                persistCartDraft()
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
                savedStateHandle[KEY_CHECKOUT_IN_PROGRESS] = false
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

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(
            modelClass: Class<T>,
            extras: CreationExtras
        ): T {
            if (modelClass.isAssignableFrom(CashierViewModel::class.java)) {
                return CashierViewModel(
                    repository,
                    preferencesRepository,
                    extras.createSavedStateHandle()
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    private companion object {
        const val KEY_CART_PRODUCT_IDS = "cashier.cart.productIds"
        const val KEY_CART_QUANTITIES = "cashier.cart.quantities"
        const val KEY_CHECKOUT_IN_PROGRESS = "cashier.checkout.inProgress"
    }
}
