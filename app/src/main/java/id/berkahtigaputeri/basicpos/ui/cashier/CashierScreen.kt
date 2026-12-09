package id.berkahtigaputeri.basicpos.ui.cashier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PaymentMethod
import id.berkahtigaputeri.basicpos.domain.model.PaymentStatus
import id.berkahtigaputeri.basicpos.ui.payment.LocalQrisImage
import id.berkahtigaputeri.basicpos.ui.barcode.BarcodeScannerDialog

private enum class QrisCheckoutMode {
    CONFIRM_NOW,
    PENDING_VERIFICATION
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CashierScreen(
    viewModel: CashierViewModel
) {
    val products by viewModel.products.collectAsState()
    val cart by viewModel.cart.collectAsState()
    val query by viewModel.searchQuery.collectAsState()
    val message by viewModel.message.collectAsState()
    val receipt by viewModel.receipt.collectAsState()
    val isSubmitting by viewModel.isSubmitting.collectAsState()
    val staticQris by viewModel.staticQrisConfiguration.collectAsState()
    val cartHasCurrentStock = cart.all { it.product.stockQuantity >= it.quantity }
    val keyboardController = LocalSoftwareKeyboardController.current
    var showBarcodeScanner by remember { mutableStateOf(false) }

    var discountText by remember { mutableStateOf("0") }
    var taxText by remember { mutableStateOf("0") }
    var paidText by remember { mutableStateOf("") }
    var paymentReferenceText by remember { mutableStateOf("") }
    var paymentMethod by remember { mutableStateOf(PaymentMethod.CASH) }
    var qrisCheckoutMode by remember { mutableStateOf(QrisCheckoutMode.CONFIRM_NOW) }
    var qrisPaymentVerified by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(staticQris.enabled, staticQris.isConfigured) {
        if (!staticQris.enabled || !staticQris.isConfigured) {
            paymentMethod = PaymentMethod.CASH
            paymentReferenceText = ""
            qrisPaymentVerified = false
            qrisCheckoutMode = QrisCheckoutMode.CONFIRM_NOW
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
    androidx.compose.runtime.LaunchedEffect(total, cart) {
        qrisPaymentVerified = false
    }
    val isPendingQris =
        paymentMethod == PaymentMethod.QRIS_STATIC &&
            qrisCheckoutMode == QrisCheckoutMode.PENDING_VERIFICATION
    val paid = when {
        paymentMethod == PaymentMethod.CASH -> paidText.toLongOrNull()
        isPendingQris -> 0L
        else -> total
    }
    val change = if (
        !isPendingQris &&
        total != null &&
        paid != null &&
        paid >= total
    ) {
        paid - total
    } else {
        null
    }
    val paymentAmountIsValid = isPendingQris ||
        (total != null && paid != null && paid >= total)

    Scaffold(
        topBar = { BerkahPosTopAppBar(pageTitle = "Kasir") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .testTag("cashier.list"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Pilih produk", style = MaterialTheme.typography.titleLarge)
                OutlinedButton(
                    onClick = { showBarcodeScanner = true },
                    modifier = Modifier.fillMaxWidth().testTag("cashier.scan"),
                    enabled = !isSubmitting
                ) {
                    Text("Scan barcode")
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::updateQuery,
                    modifier = Modifier.fillMaxWidth().testTag("cashier.search"),
                    singleLine = true,
                    label = { Text("Cari nama, SKU, atau barcode") }
                )
            }

            if (products.isEmpty()) {
                item {
                    Text(
                        text = "Produk belum tersedia. Tambahkan produk terlebih dahulu pada menu Produk.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                Spacer(modifier = Modifier.height(4.dp))
                Text("Keranjang", style = MaterialTheme.typography.titleLarge)
            }

            if (cart.isEmpty()) {
                item {
                    Text(
                        text = "Belum ada item dalam keranjang.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(cart, key = { "cart-${it.product.id}" }) { item ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(item.product.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${Rupiah.from(item.product.priceRupiah).formatIdr()} × ${item.quantity}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = { viewModel.changeQuantity(item.product.id, -1) },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Kurangi jumlah ${item.product.name}"
                                    },
                                    enabled = !isSubmitting
                                ) { Text("−") }
                                Text(
                                    item.quantity.toString(),
                                    modifier = Modifier.padding(top = 10.dp)
                                )
                                TextButton(
                                    onClick = { viewModel.changeQuantity(item.product.id, 1) },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Tambah jumlah ${item.product.name}"
                                    },
                                    enabled = !isSubmitting
                                ) { Text("+") }
                                TextButton(
                                    onClick = { viewModel.removeProduct(item.product.id) },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Hapus ${item.product.name} dari keranjang"
                                    },
                                    enabled = !isSubmitting
                                ) { Text("Hapus") }
                            }
                            Text(
                                text = "Jumlah: ${runCatching {
                                    Rupiah.from(Math.multiplyExact(item.product.priceRupiah, item.quantity)).formatIdr()
                                }.getOrElse { "Nilai terlalu besar" }}",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }

            item {
                Text("Pembayaran", style = MaterialTheme.typography.titleLarge)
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
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isSubmitting
                        ) { Text("Tunai") }
                    } else {
                        OutlinedButton(
                            onClick = {
                                paymentMethod = PaymentMethod.CASH
                                qrisPaymentVerified = false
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
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !isSubmitting
                            ) { Text("QRIS Statis") }
                        }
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
                } else {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("QRIS Statis • ${staticQris.merchantName}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Memindai QRIS tidak mengonfirmasi pembayaran. Pembayaran hanya dapat dinyatakan berhasil setelah kasir memeriksa dana pada aplikasi atau kanal resmi merchant BRI.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                "Cara menyimpan pembayaran",
                                style = MaterialTheme.typography.titleSmall
                            )
                            QrisCheckoutModeOption(
                                title = "Konfirmasi sekarang",
                                description = "Kasir memeriksa kanal resmi merchant dan mencentang konfirmasi sebelum transaksi disimpan sebagai PAID.",
                                selected = qrisCheckoutMode == QrisCheckoutMode.CONFIRM_NOW,
                                enabled = !isSubmitting && total != null,
                                testTag = "cashier.qris.mode.immediate",
                                onClick = {
                                    qrisCheckoutMode = QrisCheckoutMode.CONFIRM_NOW
                                    qrisPaymentVerified = false
                                }
                            )
                            QrisCheckoutModeOption(
                                title = "Simpan menunggu verifikasi",
                                description = "Simpan transaksi sekarang tanpa menyatakan pembayaran berhasil. Verifikasi dapat dilakukan kemudian.",
                                selected = qrisCheckoutMode == QrisCheckoutMode.PENDING_VERIFICATION,
                                enabled = !isSubmitting && total != null,
                                testTag = "cashier.qris.mode.pending",
                                onClick = {
                                    qrisCheckoutMode = QrisCheckoutMode.PENDING_VERIFICATION
                                    qrisPaymentVerified = false
                                    paymentReferenceText = ""
                                }
                            )
                            Text(
                                text = when (qrisCheckoutMode) {
                                    QrisCheckoutMode.CONFIRM_NOW -> if (qrisPaymentVerified) {
                                        "Status yang akan disimpan: PAID."
                                    } else {
                                        "Status yang akan disimpan: PAID (memerlukan konfirmasi kasir)."
                                    }
                                    QrisCheckoutMode.PENDING_VERIFICATION ->
                                        "Status yang akan disimpan: PENDING_VERIFICATION — pembayaran belum dinyatakan berhasil."
                                },
                                modifier = Modifier.testTag("cashier.qris.selected_status"),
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
                            if (qrisCheckoutMode == QrisCheckoutMode.CONFIRM_NOW) {
                                OutlinedTextField(
                                    value = paymentReferenceText,
                                    onValueChange = { paymentReferenceText = it.take(100) },
                                    modifier = Modifier.fillMaxWidth().testTag("cashier.qris.reference"),
                                    singleLine = true,
                                    enabled = !isSubmitting,
                                    label = { Text("Nomor referensi BRI (opsional)") }
                                )
                                Text(
                                    "Periksa transaksi pada kanal resmi merchant BRI. Jangan mengandalkan screenshot pelanggan. BERKAH POS tidak memverifikasi dana secara otomatis.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = qrisPaymentVerified,
                                        onCheckedChange = { qrisPaymentVerified = it },
                                        modifier = Modifier.testTag("cashier.qris.confirmation"),
                                        enabled = !isSubmitting && total != null
                                    )
                                    Text(
                                        "Saya sudah memeriksa kanal merchant BRI dan memastikan dana dengan nominal ini diterima.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            } else {
                                Text(
                                    "Tidak diperlukan centang konfirmasi atau nomor referensi. Pembayaran belum tercatat dan transaksi akan disimpan dengan nilai dibayar Rp 0 serta kembalian Rp 0.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                PaymentSummaryRow("Subtotal", subtotal?.let { Rupiah.from(it).formatIdr() } ?: "Nilai terlalu besar")
                PaymentSummaryRow("Diskon", discount?.let { Rupiah.from(it).formatIdr() } ?: "Nominal tidak valid")
                PaymentSummaryRow("Pajak", tax?.let { Rupiah.from(it).formatIdr() } ?: "Nominal tidak valid")
                PaymentSummaryRow("Total", total?.let { Rupiah.from(it).formatIdr() } ?: "Periksa diskon/pajak")
                PaymentSummaryRow(
                    "Kembalian",
                    if (isPendingQris) "Belum berlaku — menunggu verifikasi"
                    else change?.let { Rupiah.from(it).formatIdr() } ?: "—"
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (total != null && paid != null) {
                            viewModel.checkout(
                                discount!!,
                                tax!!,
                                paid,
                                paymentMethod,
                                paymentReferenceText.takeIf {
                                    paymentMethod == PaymentMethod.QRIS_STATIC && !isPendingQris
                                },
                                paymentConfirmedByCashier = paymentMethod == PaymentMethod.CASH ||
                                    (!isPendingQris && qrisPaymentVerified),
                                saveQrisAsPendingVerification = isPendingQris
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("cashier.checkout"),
                    enabled = cart.isNotEmpty() &&
                        !isSubmitting &&
                        cartHasCurrentStock &&
                        subtotal != null &&
                        discount != null &&
                        tax != null &&
                        total != null &&
                        paid != null &&
                        paymentAmountIsValid &&
                        (paymentMethod == PaymentMethod.CASH || isPendingQris || qrisPaymentVerified)
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.semantics {
                                contentDescription = "Menyimpan transaksi"
                            }
                        )
                    } else {
                        Text(
                            when {
                                isPendingQris -> "Simpan menunggu verifikasi"
                                paymentMethod == PaymentMethod.QRIS_STATIC ->
                                    "Konfirmasi QRIS & simpan transaksi"
                                else -> "Simpan transaksi"
                            }
                        )
                    }
                }
            }

            if (message != null) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(message!!, modifier = Modifier.weight(1f))
                            TextButton(onClick = viewModel::dismissMessage) { Text("Tutup") }
                        }
                    }
                }
            }
        }
    }

    if (showBarcodeScanner) {
        BarcodeScannerDialog(
            onBarcodeDetected = { value ->
                viewModel.addProductByBarcode(value)
                showBarcodeScanner = false
            },
            onDismiss = { showBarcodeScanner = false }
        )
    }

    receipt?.let { saved ->
        AlertDialog(
            onDismissRequest = viewModel::clearReceipt,
            title = { Text("Transaksi tersimpan", modifier = Modifier.testTag("cashier.receipt.title")) },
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
                    Text(
                        text = if (saved.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION) {
                            "Status pembayaran: PENDING_VERIFICATION — Menunggu verifikasi"
                        } else {
                            "Status pembayaran: PAID — Lunas"
                        },
                        modifier = Modifier.testTag("cashier.receipt.payment_status")
                    )
                    saved.sale.paymentReference?.takeIf(String::isNotBlank)?.let {
                        Text("Referensi BRI: $it")
                    }
                    if (saved.sale.paymentStatus == PaymentStatus.PENDING_VERIFICATION) {
                        Text(
                            "Pembayaran diterima: Belum diverifikasi",
                            modifier = Modifier.testTag("cashier.receipt.payment_amount")
                        )
                        Text(
                            "Kembalian: Belum berlaku sebelum verifikasi",
                            modifier = Modifier.testTag("cashier.receipt.change")
                        )
                    } else {
                        Text(
                            "Dibayar: ${Rupiah.from(saved.sale.paidRupiah).formatIdr()}",
                            modifier = Modifier.testTag("cashier.receipt.payment_amount")
                        )
                        Text(
                            "Kembalian: ${Rupiah.from(saved.sale.changeRupiah).formatIdr()}",
                            modifier = Modifier.testTag("cashier.receipt.change")
                        )
                    }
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
                    qrisCheckoutMode = QrisCheckoutMode.CONFIRM_NOW
                }, modifier = Modifier.testTag("cashier.receipt.done")) { Text("Selesai") }
            }
        )
    }
}

@Composable
private fun QrisCheckoutModeOption(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            )
            .testTag(testTag)
            .padding(vertical = 4.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CashierProductCard(
    product: Product,
    isSubmitting: Boolean,
    onAdd: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(product.name, style = MaterialTheme.typography.titleSmall)
                Text(Rupiah.from(product.priceRupiah).formatIdr())
                Text(
                    text = "Stok: ${product.stockQuantity}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onAdd,
                modifier = Modifier
                    .testTag("cashier.add.${product.sku ?: product.id}")
                    .semantics {
                        contentDescription = "Tambah ${product.name} ke keranjang"
                    },
                enabled = product.stockQuantity > 0 && !isSubmitting
            ) { Text("Tambah") }
        }
    }
}

@Composable
private fun PaymentSummaryRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
