package id.berkahtigaputeri.basicpos.ui.cashier

import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.text.font.FontWeight
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusIndicator
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusTone
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.components.ObservationErrorCard
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import id.berkahtigaputeri.basicpos.BuildConfig
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSessionState
import id.berkahtigaputeri.basicpos.ui.qristransfer.PersonalQrisTransferScannerDialog
import id.berkahtigaputeri.basicpos.ui.payment.LocalQrisImage
import id.berkahtigaputeri.basicpos.ui.barcode.BarcodeScannerDialog

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CashierScreen(
    viewModel: CashierViewModel
) {
    val products by viewModel.products.collectAsStateWithLifecycle()
    val observationError by viewModel.observationError.collectAsStateWithLifecycle()
    val cart by viewModel.cart.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val receipt by viewModel.receipt.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val staticQris by viewModel.staticQrisConfiguration.collectAsStateWithLifecycle()
    val personalQrisSession by viewModel.personalQrisTransferSession.collectAsStateWithLifecycle()
    val cartHasCurrentStock = cart.all { it.product.stockQuantity >= it.quantity }
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showBarcodeScanner by remember { mutableStateOf(false) }
    var cameraPermissionDenialCount by rememberSaveable { mutableIntStateOf(0) }
    var cameraPermissionPermanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var personalQrisCameraPermissionDenialCount by rememberSaveable { mutableIntStateOf(0) }
    var personalQrisCameraPermissionPermanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var showPersonalQrisScanner by remember { mutableStateOf(false) }
    var refreshPersonalQrisSale by remember { mutableStateOf<SaleSummary?>(null) }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.onPersonalQrisTransferApplicationStopped()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activePersonalQrisBitmap = if (
        personalQrisSession.state == PersonalQrisTransferSessionState.ACTIVE
    ) {
        viewModel.activePersonalQrisTransferQrBitmap()
    } else {
        null
    }

    var discountText by rememberSaveable { mutableStateOf("0") }
    var taxText by rememberSaveable { mutableStateOf("0") }
    var paidText by rememberSaveable { mutableStateOf("") }
    var paymentReferenceText by rememberSaveable { mutableStateOf("") }
    var paymentMethod by rememberSaveable { mutableStateOf(PaymentMethod.CASH) }
    var qrisPaymentVerified by rememberSaveable { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(staticQris.enabled, staticQris.isConfigured) {
        if (
            paymentMethod == PaymentMethod.QRIS_STATIC &&
            (!staticQris.enabled || !staticQris.isConfigured)
        ) {
            paymentMethod = PaymentMethod.CASH
            paymentReferenceText = ""
            qrisPaymentVerified = false
        }
    }

    val subtotal = remember(cart) {
        runCatching {
            cart.fold(0L) { total, item ->
                Math.addExact(total, Math.multiplyExact(item.product.priceRupiah, item.quantity))
            }
        }.getOrNull()
    }
    val discount = discountText.ifBlank { "0" }.toLongOrNull()
    val tax = taxText.ifBlank { "0" }.toLongOrNull()
    val total = remember(subtotal, discount, tax) {
        if (
            subtotal == null ||
            discount == null ||
            tax == null ||
            discount < 0 ||
            discount > subtotal ||
            tax < 0
        ) {
            null
        } else {
            runCatching {
                Math.addExact(Math.subtractExact(subtotal, discount), tax)
            }.getOrNull()
        }
    }
    androidx.compose.runtime.LaunchedEffect(
        total,
        cart,
        personalQrisSession.session,
        personalQrisSession.pendingTransactionId
    ) {
        qrisPaymentVerified = false
        val capturedAmount = personalQrisSession.session
            ?.validationResult?.transferAmount?.rupiah
        if (
            personalQrisSession.pendingTransactionId == null &&
            capturedAmount != null &&
            capturedAmount != total
        ) {
            viewModel.invalidatePersonalQrisTransferSession()
        }
    }
    val paid = when (paymentMethod) {
        PaymentMethod.QRIS_STATIC -> total
        PaymentMethod.PERSONAL_QRIS_TRANSFER -> 0L
        PaymentMethod.CASH -> paidText.toLongOrNull()
    }
    val change = when {
        paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER -> 0L
        total != null && paid != null && paid >= total -> paid - total
        else -> null
    }
    val qrisCheckoutAvailable = staticQris.enabled && staticQris.isConfigured
    val qrisTotalValid = total != null && total > 0L
    val canSaveQris = qrisCheckoutAvailable &&
        cart.isNotEmpty() &&
        !isSubmitting &&
        cartHasCurrentStock &&
        subtotal != null &&
        discount != null &&
        tax != null &&
        qrisTotalValid
    val personalSessionAmount = personalQrisSession.session
        ?.validationResult?.transferAmount?.rupiah
    val personalSessionReadyForCheckout =
        BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED &&
            personalQrisSession.state == PersonalQrisTransferSessionState.ACTIVE &&
            personalQrisSession.pendingTransactionId == null &&
            personalQrisSession.session?.pendingTransactionId == null &&
            activePersonalQrisBitmap != null &&
            personalSessionAmount != null &&
            personalSessionAmount == total
    val canSavePersonalQris = personalSessionReadyForCheckout &&
        cart.isNotEmpty() &&
        !isSubmitting &&
        cartHasCurrentStock &&
        subtotal != null &&
        discount != null &&
        tax != null &&
        qrisTotalValid

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Kasir") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .testTag("cashier.list"),
            contentPadding = PaddingValues(
                top = BerkahDimens.screenVertical,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            item {
                ObservationErrorCard(message = observationError, onRetry = viewModel::retryObservations)
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                    ) {
                        BerkahPosSectionHeader(
                            title = "Pilih produk",
                            supportingText = "Cari katalog atau pindai barcode untuk menambahkan item."
                        )
                        OutlinedButton(
                            onClick = { showBarcodeScanner = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("cashier.scan"),
                            enabled = !isSubmitting,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Scan barcode")
                        }
                        OutlinedTextField(
                            value = query,
                            onValueChange = viewModel::updateQuery,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cashier.search"),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            leadingIcon = {
                                Icon(Icons.Filled.Search, contentDescription = null)
                            },
                            placeholder = { Text("Cari nama, SKU, atau barcode") }
                        )
                    }
                }
            }

            if (products.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Filled.Inventory2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = "Produk belum tersedia. Tambahkan produk terlebih dahulu pada menu Produk.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            } else {
                items(products, key = { "product-${it.id}" }) { product ->
                    CashierProductCard(
                        product = product,
                        isSubmitting = isSubmitting,
                        onAdd = { viewModel.addProduct(product) }
                    )
                }
            }

            item {
                BerkahPosSectionHeader(
                    title = "Keranjang",
                    supportingText = if (cart.isEmpty()) {
                        "Item yang dipilih akan muncul di sini."
                    } else {
                        "${cart.size} jenis produk dalam transaksi ini."
                    }
                )
            }

            if (cart.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Filled.Inventory2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = "Belum ada item dalam keranjang.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            } else {
                items(cart, key = { "cart-${it.product.id}" }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        item.product.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "${Rupiah.from(item.product.priceRupiah).formatIdr()} per unit",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = runCatching {
                                        Rupiah.from(
                                            Math.multiplyExact(item.product.priceRupiah, item.quantity)
                                        ).formatIdr()
                                    }.getOrElse { "Nilai terlalu besar" },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Jumlah · ${item.quantity}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { viewModel.changeQuantity(item.product.id, -1) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .semantics {
                                                contentDescription = "Kurangi jumlah ${item.product.name}"
                                            },
                                        contentPadding = PaddingValues(0.dp),
                                        enabled = !isSubmitting,
                                        shape = MaterialTheme.shapes.medium
                                    ) {
                                        Icon(Icons.Filled.Remove, contentDescription = null)
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = MaterialTheme.shapes.medium
                                    ) {
                                        Text(
                                            item.quantity.toString(),
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.changeQuantity(item.product.id, 1) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .semantics {
                                                contentDescription = "Tambah jumlah ${item.product.name}"
                                            },
                                        contentPadding = PaddingValues(0.dp),
                                        enabled = !isSubmitting,
                                        shape = MaterialTheme.shapes.medium
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = null)
                                    }
                                    TextButton(
                                        onClick = { viewModel.removeProduct(item.product.id) },
                                        modifier = Modifier.semantics {
                                            contentDescription = "Hapus ${item.product.name} dari keranjang"
                                        },
                                        enabled = !isSubmitting
                                    ) {
                                        Icon(
                                            Icons.Filled.DeleteOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                    ) {
                BerkahPosSectionHeader(
                    title = "Pembayaran",
                    supportingText = "Periksa rincian tagihan dan pilih metode pembayaran."
                )
                OutlinedTextField(
                    value = discountText,
                    onValueChange = { discountText = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !isSubmitting,
                    label = { Text("Diskon (Rupiah, opsional)") }
                )
                OutlinedTextField(
                    value = taxText,
                    onValueChange = { taxText = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !isSubmitting,
                    label = { Text("Pajak (Rupiah, opsional)") }
                )
                Text("Metode pembayaran", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (paymentMethod == PaymentMethod.CASH) {
                        Button(
                            onClick = {
                                paymentMethod = PaymentMethod.CASH
                                qrisPaymentVerified = false
                                viewModel.invalidatePersonalQrisTransferSession()
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isSubmitting
                        ) { Text("Tunai") }
                    } else {
                        OutlinedButton(
                            onClick = {
                                paymentMethod = PaymentMethod.CASH
                                qrisPaymentVerified = false
                                viewModel.invalidatePersonalQrisTransferSession()
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isSubmitting
                        ) { Text("Tunai") }
                    }
                    if (staticQris.enabled && staticQris.isConfigured) {
                        if (paymentMethod == PaymentMethod.QRIS_STATIC) {
                            Button(
                                onClick = {
                                    paymentMethod = PaymentMethod.QRIS_STATIC
                                    qrisPaymentVerified = false
                                    viewModel.invalidatePersonalQrisTransferSession()
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !isSubmitting
                            ) { Text("QRIS Statis") }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    paymentMethod = PaymentMethod.QRIS_STATIC
                                    paidText = ""
                                    qrisPaymentVerified = false
                                    viewModel.invalidatePersonalQrisTransferSession()
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !isSubmitting
                            ) { Text("QRIS Statis") }
                        }
                    }
                }

                if (BuildConfig.PERSONAL_QRIS_TRANSFER_TEST_ENABLED) {
                    if (paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER) {
                        Button(
                            onClick = {
                                paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER
                                qrisPaymentVerified = false
                            },
                            modifier = Modifier.fillMaxWidth().testTag("cashier.payment.personal-qris"),
                            enabled = !isSubmitting
                        ) { Text("QRIS Transfer Pribadi (Eksperimental)") }
                    } else {
                        OutlinedButton(
                            onClick = {
                                paymentMethod = PaymentMethod.PERSONAL_QRIS_TRANSFER
                                qrisPaymentVerified = false
                                paymentReferenceText = ""
                            },
                            modifier = Modifier.fillMaxWidth().testTag("cashier.payment.personal-qris"),
                            enabled = !isSubmitting
                        ) { Text("QRIS Transfer Pribadi (Eksperimental)") }
                    }
                }

                if (paymentMethod == PaymentMethod.CASH) {
                    OutlinedTextField(
                        value = paidText,
                        onValueChange = { paidText = it.filter(Char::isDigit) },
                        modifier = Modifier.fillMaxWidth().testTag("cashier.paid"),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { keyboardController?.hide() }
                        ),
                        enabled = !isSubmitting,
                        label = { Text("Uang diterima") }
                    )
                } else if (paymentMethod == PaymentMethod.QRIS_STATIC) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                        ) {
                            Text("QRIS Statis • ${staticQris.merchantName}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Minta pelanggan memindai QRIS ini dan memasukkan nominal persis seperti total tagihan.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                "Nominal pembayaran: ${total?.let { Rupiah.from(it).formatIdr() } ?: "Periksa nominal transaksi"}",
                                style = MaterialTheme.typography.titleMedium
                            )
                            LocalQrisImage(
                                imagePath = staticQris.qrImagePath,
                                contentDescription = "QRIS Statis ${staticQris.merchantName}",
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "cashier.qris.image"
                            )
                            OutlinedTextField(
                                value = paymentReferenceText,
                                onValueChange = { paymentReferenceText = it.take(100) },
                                modifier = Modifier.fillMaxWidth().testTag("cashier.qris.reference"),
                                singleLine = true,
                                enabled = !isSubmitting,
                                label = { Text("Nomor referensi pembayaran (opsional)") }
                            )
                            Text(
                                "Penting: periksa pembayaran berhasil melalui aplikasi atau kanal resmi penyedia QRIS untuk merchant. Jangan mengandalkan screenshot atau pernyataan pelanggan. BERKAH POS tidak memverifikasi dana secara otomatis.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .toggleable(
                                        value = qrisPaymentVerified,
                                        enabled = canSaveQris,
                                        role = Role.Checkbox,
                                        onValueChange = { qrisPaymentVerified = it }
                                    )
                                    .testTag("cashier.qris.confirmation"),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = qrisPaymentVerified,
                                    onCheckedChange = null,
                                    modifier = Modifier.testTag("cashier.qris.confirmation.control"),
                                    enabled = canSaveQris
                                )
                                Text(
                                    "Saya sudah memeriksa kanal resmi merchant dan memastikan dana dengan nominal ini diterima.",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                } else {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                        ) {
                            Text(
                                "QRIS Transfer Pribadi (Eksperimental)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Buat QR penerimaan melalui aplikasi resmi penyedia pembayaran yang digunakan pemilik rekening penerima. Samakan nominal dengan total tagihan, lalu pindai menggunakan kamera POS.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (
                                personalQrisSession.state == PersonalQrisTransferSessionState.ACTIVE &&
                                activePersonalQrisBitmap != null
                            ) {
                                Image(
                                    bitmap = activePersonalQrisBitmap.asImageBitmap(),
                                    contentDescription = "QR penerimaan Personal QRIS Transfer yang tervalidasi",
                                    modifier = Modifier.fillMaxWidth().size(240.dp)
                                        .testTag("cashier.personal-qris.active-image")
                                )
                                Text(
                                    "QR tervalidasi • berlaku ${formatPersonalQrisRemainingTime(personalQrisSession.remainingTimeMillis)}",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.testTag("cashier.personal-qris.countdown")
                                )
                            } else {
                                val sessionMessage = when (personalQrisSession.state) {
                                    PersonalQrisTransferSessionState.EXPIRED ->
                                        "QR sebelumnya kedaluwarsa. Pindai QR penerimaan baru."
                                    PersonalQrisTransferSessionState.INVALIDATED ->
                                        "Sesi QR dibatalkan. Pindai QR penerimaan baru."
                                    else -> "Belum ada QR penerimaan yang divalidasi."
                                }
                                Text(sessionMessage, style = MaterialTheme.typography.bodyMedium)
                                OutlinedButton(
                                    onClick = {
                                        refreshPersonalQrisSale = null
                                        showPersonalQrisScanner = true
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .testTag("cashier.personal-qris.scan"),
                                    enabled = !isSubmitting && qrisTotalValid
                                ) { Text("Pindai QR penerimaan") }
                            }
                            Text(
                                "Validasi hanya memeriksa struktur QR dan nominal. Ini bukan konfirmasi dana diterima. Setelah transaksi tersimpan, status tetap menunggu verifikasi.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                PaymentSummaryRow("Subtotal", subtotal?.let { Rupiah.from(it).formatIdr() } ?: "Nilai terlalu besar")
                PaymentSummaryRow("Diskon", discount?.let { Rupiah.from(it).formatIdr() } ?: "Nominal tidak valid")
                PaymentSummaryRow("Pajak", tax?.let { Rupiah.from(it).formatIdr() } ?: "Nominal tidak valid")
                PaymentSummaryRow("Total", total?.let { Rupiah.from(it).formatIdr() } ?: "Periksa diskon/pajak")
                PaymentSummaryRow("Kembalian", change?.let { Rupiah.from(it).formatIdr() } ?: "—")
                Spacer(modifier = Modifier.height(8.dp))
                if (paymentMethod == PaymentMethod.CASH) {
                    Button(
                        onClick = {
                            if (total != null && paid != null && discount != null && tax != null) {
                                viewModel.checkout(
                                    discount,
                                    tax,
                                    paid,
                                    PaymentMethod.CASH,
                                    paymentConfirmedByCashier = true,
                                    paymentStatus = PaymentStatus.PAID
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = BerkahDimens.minimumTouchTarget)
                            .testTag("cashier.checkout"),
                        shape = MaterialTheme.shapes.medium,
                        enabled = cart.isNotEmpty() &&
                            !isSubmitting &&
                            cartHasCurrentStock &&
                            subtotal != null &&
                            discount != null &&
                            tax != null &&
                            total != null &&
                            paid != null &&
                            paid >= total
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.semantics {
                                    contentDescription = "Menyimpan transaksi"
                                }
                            )
                        } else {
                            Text("Simpan transaksi")
                        }
                    }
                } else if (paymentMethod == PaymentMethod.QRIS_STATIC) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Pilih cara mencatat pembayaran QRIS",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Button(
                            onClick = {
                                if (canSaveQris && qrisPaymentVerified &&
                                    total != null && discount != null && tax != null
                                ) {
                                    viewModel.checkout(
                                        discountRupiah = discount,
                                        taxRupiah = tax,
                                        paidRupiah = total,
                                        paymentMethod = PaymentMethod.QRIS_STATIC,
                                        paymentReference = paymentReferenceText,
                                        paymentConfirmedByCashier = true,
                                        paymentStatus = PaymentStatus.PAID
                                    )
                                }
                            },
                            modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = BerkahDimens.minimumTouchTarget)
                            .testTag("cashier.checkout"),
                        shape = MaterialTheme.shapes.medium,
                            enabled = canSaveQris && qrisPaymentVerified
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.semantics {
                                        contentDescription = "Menyimpan transaksi"
                                    }
                                )
                            } else {
                                Text(
                                    "Konfirmasi sekarang",
                                    modifier = Modifier.testTag("cashier.qris.immediate")
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                // Switching to pending explicitly clears any immediate-mode attestation.
                                qrisPaymentVerified = false
                                if (canSaveQris && total != null && discount != null && tax != null) {
                                    viewModel.checkout(
                                        discountRupiah = discount,
                                        taxRupiah = tax,
                                        paidRupiah = 0L,
                                        paymentMethod = PaymentMethod.QRIS_STATIC,
                                        paymentReference = null,
                                        paymentConfirmedByCashier = false,
                                        paymentStatus = PaymentStatus.PENDING_VERIFICATION
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("cashier.qris.pending"),
                            enabled = canSaveQris,
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text("Simpan menunggu verifikasi")
                        }
                        Text(
                            "Status pembayaran tetap menunggu verifikasi. BERKAH POS belum mencatat pembayaran diterima.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            if (
                                canSavePersonalQris &&
                                total != null &&
                                discount != null &&
                                tax != null
                            ) {
                                viewModel.checkoutPersonalQrisTransfer(
                                    discountRupiah = discount,
                                    taxRupiah = tax,
                                    expectedTotalRupiah = total
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = BerkahDimens.minimumTouchTarget)
                            .testTag("cashier.personal-qris.checkout"),
                        enabled = canSavePersonalQris,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.semantics {
                                    contentDescription = "Menyimpan transaksi QRIS Transfer"
                                }
                            )
                        } else {
                            Text("Simpan transaksi sebagai pending")
                        }
                    }
                    Text(
                        "Pembayaran belum dikonfirmasi. Stok dipotong satu kali saat transaksi berhasil disimpan; memperbarui QR tidak membuat transaksi baru.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                    }
                }
            }

            if (message != null) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(BerkahDimens.cardPadding),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(
                                message.orEmpty(),
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            TextButton(onClick = viewModel::dismissMessage) { Text("Tutup") }
                        }
                    }
                }
            }
        }
    }

    if (showBarcodeScanner) {
        BarcodeScannerDialog(
            cameraPermissionDeniedCount = cameraPermissionDenialCount,
            cameraPermissionPermanentlyDenied = cameraPermissionPermanentlyDenied,
            onCameraPermissionResult = { granted, permanentlyDenied ->
                if (granted) cameraPermissionDenialCount = 0 else cameraPermissionDenialCount += 1
                cameraPermissionPermanentlyDenied = permanentlyDenied
            },
            onBarcodeDetected = { value ->
                viewModel.addProductByBarcode(value)
                showBarcodeScanner = false
            },
            onDismiss = { showBarcodeScanner = false }
        )
    }

    if (showPersonalQrisScanner) {
        val savedSale = refreshPersonalQrisSale
        val expectedAmount = savedSale?.totalRupiah ?: total ?: 0L
        PersonalQrisTransferScannerDialog(
            expectedAmountRupiah = expectedAmount,
            pendingTransactionId = savedSale?.id,
            sessionManager = viewModel.personalQrisTransferSessionManager,
            cameraPermissionDeniedCount = personalQrisCameraPermissionDenialCount,
            cameraPermissionPermanentlyDenied = personalQrisCameraPermissionPermanentlyDenied,
            onCameraPermissionResult = { granted, permanentlyDenied ->
                if (granted) {
                    personalQrisCameraPermissionDenialCount = 0
                } else {
                    personalQrisCameraPermissionDenialCount += 1
                }
                personalQrisCameraPermissionPermanentlyDenied = permanentlyDenied
            },
            onSessionActivated = { showPersonalQrisScanner = false },
            onDismiss = { showPersonalQrisScanner = false }
        )
    }

    receipt?.takeUnless { showPersonalQrisScanner }?.let { saved ->
        AlertDialog(
            onDismissRequest = viewModel::clearReceipt,
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    "Transaksi tersimpan",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.testTag("cashier.receipt.title")
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val receiptProfile = saved.storeProfileSnapshot
                    Text(receiptProfile?.storeName ?: "BERKAH POS", style = MaterialTheme.typography.titleMedium)
                    receiptProfile?.address?.takeIf(String::isNotBlank)?.let { Text(it) }
                    receiptProfile?.phoneNumber?.takeIf(String::isNotBlank)?.let { Text(it) }
                    Text(saved.sale.transactionNumber, modifier = Modifier.testTag("cashier.receipt.transaction"))
                    saved.items.forEach { item ->
                        val itemTag = item.sku ?: item.productId?.toString() ?: "unknown"
                        Text(
                            text = "${item.productName} × ${item.quantity}",
                            modifier = Modifier.testTag("cashier.receipt.item.$itemTag")
                        )
                    }
                    Text(
                        "Total: ${Rupiah.from(saved.sale.totalRupiah).formatIdr()}",
                        modifier = Modifier.testTag("cashier.receipt.total")
                    )
                    Text("Metode pembayaran: ${saved.sale.paymentMethod.label}")
                    if (saved.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION) {
                        Text("Status pembayaran: Menunggu verifikasi (belum dikonfirmasi)")
                    }
                    if (
                        saved.sale.paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER &&
                        saved.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION
                    ) {
                        val receiptHasActiveQr =
                            personalQrisSession.pendingTransactionId == saved.sale.id &&
                                personalQrisSession.state == PersonalQrisTransferSessionState.ACTIVE &&
                                activePersonalQrisBitmap != null
                        if (receiptHasActiveQr) {
                            Image(
                                bitmap = activePersonalQrisBitmap!!.asImageBitmap(),
                                contentDescription = "QR penerimaan untuk transaksi ${saved.sale.transactionNumber}",
                                modifier = Modifier.fillMaxWidth().size(220.dp)
                                    .testTag("cashier.receipt.personal-qris.image")
                            )
                            Text(
                                "QR penerimaan aktif • ${formatPersonalQrisRemainingTime(personalQrisSession.remainingTimeMillis)}",
                                modifier = Modifier.testTag("cashier.receipt.personal-qris.countdown")
                            )
                        } else {
                            Text("QR penerimaan tidak aktif atau telah kedaluwarsa.")
                        }
                        Text(
                            "Tunjukkan QR ini kepada pengirim. Pemindaian atau tampilan QR bukan bukti dana diterima.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(
                            onClick = {
                                viewModel.validatePendingPersonalQrisTransferForRefresh(
                                    transactionId = saved.sale.id,
                                    expectedAmountRupiah = saved.sale.totalRupiah
                                ) {
                                    refreshPersonalQrisSale = saved.sale
                                    showPersonalQrisScanner = true
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                                .testTag("cashier.receipt.personal-qris.refresh"),
                            enabled = !receiptHasActiveQr
                        ) { Text("Perbarui QR penerimaan") }
                    }
                    saved.sale.paymentReference?.takeIf(String::isNotBlank)?.let {
                        Text("Referensi pembayaran: $it")
                    }
                    Text("Dibayar: ${Rupiah.from(saved.sale.paidRupiah).formatIdr()}")
                    Text("Kembalian: ${Rupiah.from(saved.sale.changeRupiah).formatIdr()}")
                    Text("${saved.items.size} jenis produk")
                    receiptProfile?.receiptFooter?.takeIf(String::isNotBlank)?.let { Text(it) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.clearReceipt()
                    discountText = "0"
                    taxText = "0"
                    paidText = ""
                    paymentReferenceText = ""
                    paymentMethod = PaymentMethod.CASH
                    qrisPaymentVerified = false
                }, modifier = Modifier.testTag("cashier.receipt.done")) { Text("Selesai") }
            }
        )
    }
}

@Composable
private fun CashierProductCard(
    product: Product,
    isSubmitting: Boolean,
    onAdd: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(BerkahDimens.cardPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Icon(
                    Icons.Filled.Inventory2,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(11.dp).size(22.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    product.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    Rupiah.from(product.priceRupiah).formatIdr(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                BerkahPosStatusIndicator(
                    label = if (product.stockQuantity > 0L) {
                        "Stok tersedia · ${product.stockQuantity}"
                    } else {
                        "Stok kosong"
                    },
                    tone = if (product.stockQuantity > 0L) {
                        BerkahPosStatusTone.Success
                    } else {
                        BerkahPosStatusTone.Warning
                    }
                )
            }
            Button(
                onClick = onAdd,
                modifier = Modifier
                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                    .testTag("cashier.add.${product.sku ?: product.id}")
                    .semantics {
                        contentDescription = "Tambah ${product.name} ke keranjang"
                    },
                enabled = product.stockQuantity > 0 && !isSubmitting,
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Tambah")
            }
        }
    }
}

@Composable
private fun formatPersonalQrisRemainingTime(remainingMillis: Long): String {
    val totalSeconds = (remainingMillis + 999L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(java.util.Locale.ROOT, minutes, seconds)
}

@Composable
private fun PaymentSummaryRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        val isTotal = label == "Total"
        Text(
            label,
            style = if (isTotal) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (isTotal) FontWeight.SemiBold else FontWeight.Normal
        )
        Text(
            value,
            style = if (isTotal) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyMedium,
            color = if (isTotal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (isTotal) FontWeight.Bold else FontWeight.Normal
        )
    }
}
