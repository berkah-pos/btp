package id.berkahtigaputeri.basicpos.ui.purchases

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.domain.model.PurchaseLineInput
import id.berkahtigaputeri.basicpos.domain.model.PurchaseRequest
import id.berkahtigaputeri.basicpos.domain.model.StockLossRequest
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PurchaseDraftLine(
    val product: Product,
    val quantity: Long,
    val unitCostRupiah: Long
)

@Composable
fun PurchaseScreen(viewModel: PurchaseViewModel) {
    val products by viewModel.products.collectAsStateWithLifecycle()
    val purchases by viewModel.purchases.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val isRecordingLoss by viewModel.isRecordingLoss.collectAsStateWithLifecycle()

    var supplier by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var additionalCost by remember { mutableStateOf("0") }
    var selectedProduct by remember { mutableStateOf<Product?>(null) }
    var productMenuExpanded by remember { mutableStateOf(false) }
    var quantity by remember { mutableStateOf("1") }
    var unitCost by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf<List<PurchaseDraftLine>>(emptyList()) }

    var lossProduct by remember { mutableStateOf<Product?>(null) }
    var lossMenuExpanded by remember { mutableStateOf(false) }
    var lossQuantity by remember { mutableStateOf("1") }
    var lossReason by remember { mutableStateOf("") }
    var showLossConfirmation by remember { mutableStateOf(false) }

    val availableForPurchase = products.filterNot { product ->
        lines.any { it.product.id == product.id }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Pembelian & persediaan") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .testTag("purchase.screen.list"),
            contentPadding = PaddingValues(vertical = BerkahDimens.screenVertical),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
                ) {
                    PurchaseSummaryMetric(
                        modifier = Modifier.weight(1f),
                        label = "Produk",
                        value = products.size.toString(),
                        tag = "purchase.summary.products",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    PurchaseSummaryMetric(
                        modifier = Modifier.weight(1f),
                        label = "Riwayat pembelian",
                        value = purchases.size.toString(),
                        tag = "purchase.summary.records",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("purchase.entry.section"),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                    ) {
                        BerkahPosSectionHeader(
                            title = "Catat pembelian stok",
                            supportingText = "Tambahkan item pembelian untuk memperbarui jumlah dan nilai persediaan."
                        )
                        Text(
                            "Pembelian menambah nilai persediaan, bukan langsung menjadi biaya laba-rugi. HPP diakui ketika barang terjual. Biaya angkut/handling yang dapat dikapitalisasi dibagikan proporsional ke item.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = supplier,
                            onValueChange = { supplier = it },
                            modifier = Modifier.fillMaxWidth().testTag("purchase.supplier"),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            label = { Text("Pemasok (opsional)") }
                        )
                        Box {
                            OutlinedButton(
                                onClick = { productMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                                    .testTag("purchase.product"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Text(selectedProduct?.name ?: "Pilih produk")
                            }
                            DropdownMenu(
                                expanded = productMenuExpanded,
                                onDismissRequest = { productMenuExpanded = false }
                            ) {
                                availableForPurchase.forEach { product ->
                                    DropdownMenuItem(
                                        text = { Text("${product.name} • Stok ${product.stockQuantity}") },
                                        onClick = {
                                            selectedProduct = product
                                            productMenuExpanded = false
                                            unitCost = ""
                                        }
                                    )
                                }
                            }
                        }
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxWidth().testTag("purchase.number.fields")
                        ) {
                            if (maxWidth < 280.dp) {
                                Column(
                                    modifier = Modifier.fillMaxWidth()
                                        .testTag("purchase.number.fields.compact"),
                                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)
                                ) {
                                    PurchaseNumberField(
                                        value = quantity,
                                        onValueChange = { quantity = it.filter(Char::isDigit) },
                                        label = "Jumlah",
                                        tag = "purchase.quantity",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    PurchaseNumberField(
                                        value = unitCost,
                                        onValueChange = { unitCost = it.filter(Char::isDigit) },
                                        label = "Harga beli/unit",
                                        tag = "purchase.unitCost",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PurchaseNumberField(
                                        value = quantity,
                                        onValueChange = { quantity = it.filter(Char::isDigit) },
                                        label = "Jumlah",
                                        tag = "purchase.quantity",
                                        modifier = Modifier.weight(1f)
                                    )
                                    PurchaseNumberField(
                                        value = unitCost,
                                        onValueChange = { unitCost = it.filter(Char::isDigit) },
                                        label = "Harga beli/unit",
                                        tag = "purchase.unitCost",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        val parsedQuantity = quantity.toLongOrNull()
                        val parsedUnitCost = unitCost.toLongOrNull()
                        val candidateLineTotal = if (parsedQuantity != null && parsedUnitCost != null) {
                            runCatching { Math.multiplyExact(parsedQuantity, parsedUnitCost) }.getOrNull()
                        } else null
                        val selectedProductNeedsBaseline = selectedProduct?.let {
                            it.stockQuantity > 0L && it.inventoryValueRupiah == null
                        } == true
                        if (selectedProductNeedsBaseline) {
                            Text(
                                "Modal stok lama belum diketahui. Tetapkan harga modal rata-rata melalui Produk > Edit produk sebelum mencatat pembelian untuk produk ini.",
                                modifier = Modifier.testTag("purchase.product.baselineWarning"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val product = selectedProduct
                                val qty = parsedQuantity
                                val cost = parsedUnitCost
                                if (product != null && qty != null && qty > 0 && cost != null &&
                                    cost >= 0 && candidateLineTotal != null
                                ) {
                                    lines = lines + PurchaseDraftLine(product, qty, cost)
                                    selectedProduct = null
                                    quantity = "1"
                                    unitCost = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("purchase.addLine"),
                            shape = MaterialTheme.shapes.medium,
                            enabled = selectedProduct != null && !selectedProductNeedsBaseline &&
                                parsedQuantity?.let { it > 0 } == true &&
                                parsedUnitCost?.let { it >= 0 } == true &&
                                candidateLineTotal != null
                        ) { Text("Tambahkan item pembelian") }

                        if (lines.isNotEmpty()) {
                            BerkahPosSectionHeader(
                                title = "Item pembelian",
                                supportingText = "${lines.size} produk dalam draf ini."
                            )
                            lines.forEach { line ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth()
                                        .testTag("purchase.line.${line.product.id}"),
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Row(
                                        Modifier.padding(BerkahDimens.cardPadding),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(
                                            Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                line.product.name,
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            val lineSubtotal = Math.multiplyExact(line.quantity, line.unitCostRupiah)
                                            Text(
                                                "${line.quantity} × ${Rupiah.from(line.unitCostRupiah).formatIdr()} = ${Rupiah.from(lineSubtotal).formatIdr()}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        TextButton(
                                            onClick = { lines = lines.filterNot { it.product.id == line.product.id } }
                                        ) { Text("Hapus") }
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = additionalCost,
                            onValueChange = { additionalCost = it.filter(Char::isDigit) },
                            modifier = Modifier.fillMaxWidth().testTag("purchase.additionalCost"),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("Biaya perolehan tambahan (Rupiah)") },
                            supportingText = {
                                Text("Contoh ongkos angkut atau handling. Jika seluruh harga item nol, biaya tambahan dibagi menurut jumlah unit. Pajak masukan yang dapat dikreditkan tidak dimasukkan di sini.")
                            }
                        )
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            label = { Text("Catatan pembelian (opsional)") }
                        )
                        val subtotal = runCatching {
                            lines.fold(0L) { sum, line ->
                                Math.addExact(sum, Math.multiplyExact(line.quantity, line.unitCostRupiah))
                            }
                        }.getOrNull()
                        val parsedAdditional = additionalCost.toLongOrNull()
                        val totalCost = if (subtotal != null && parsedAdditional != null) {
                            runCatching { Math.addExact(subtotal, parsedAdditional) }.getOrNull()
                        } else null
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("purchase.cost.summary"),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Column(
                                Modifier.padding(BerkahDimens.cardPadding),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                BerkahPosSectionHeader(title = "Ringkasan biaya perolehan")
                                Text(
                                    "Subtotal barang: ${subtotal?.let { Rupiah.from(it).formatIdr() } ?: "Nominal terlalu besar atau tidak valid"}",
                                    modifier = Modifier.testTag("purchase.cost.subtotal"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Text(
                                    "Total biaya perolehan: ${totalCost?.let { Rupiah.from(it).formatIdr() } ?: "Nominal terlalu besar atau tidak valid"}",
                                    modifier = Modifier.testTag("purchase.cost.total"),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (totalCost != null) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.error,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                )
                            }
                        }
                        Button(
                            onClick = {
                                viewModel.savePurchase(
                                    request = PurchaseRequest(
                                        lines = lines.map {
                                            PurchaseLineInput(it.product.id, it.quantity, it.unitCostRupiah)
                                        },
                                        supplierName = supplier,
                                        additionalCostRupiah = parsedAdditional ?: 0L,
                                        note = note
                                    )
                                ) {
                                    // Clear the draft only after the Room transaction has committed.
                                    lines = emptyList()
                                    supplier = ""
                                    note = ""
                                    additionalCost = "0"
                                    selectedProduct = null
                                    quantity = "1"
                                    unitCost = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("purchase.save"),
                            shape = MaterialTheme.shapes.medium,
                            enabled = !isSaving && lines.isNotEmpty() && parsedAdditional != null &&
                                parsedAdditional >= 0L && totalCost != null
                        ) { Text(if (isSaving) "Menyimpan pembelian…" else "Simpan pembelian & perbarui persediaan") }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("inventory.loss.section"),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
                    ) {
                        BerkahPosSectionHeader(
                            title = "Kehilangan persediaan",
                            supportingText = "Catat kuantitas dan alasan untuk setiap kehilangan stok."
                        )
                        Text(
                            "Catat barang rusak, hilang, atau kedaluwarsa. Nilai kerugian menggunakan bagian nilai persediaan yang dilepas secara proporsional.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box {
                            OutlinedButton(
                                onClick = { lossMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                                    .testTag("inventory.loss.product"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Text(lossProduct?.name ?: "Pilih produk")
                            }
                            DropdownMenu(
                                expanded = lossMenuExpanded,
                                onDismissRequest = { lossMenuExpanded = false }
                            ) {
                                products.filter { it.stockQuantity > 0 }.forEach { product ->
                                    DropdownMenuItem(
                                        text = { Text("${product.name} • Stok ${product.stockQuantity}") },
                                        onClick = { lossProduct = product; lossMenuExpanded = false }
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = lossQuantity,
                            onValueChange = { lossQuantity = it.filter(Char::isDigit) },
                            modifier = Modifier.fillMaxWidth().testTag("inventory.loss.quantity"),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("Jumlah hilang/rusak") }
                        )
                        OutlinedTextField(
                            value = lossReason,
                            onValueChange = { lossReason = it },
                            modifier = Modifier.fillMaxWidth().testTag("inventory.loss.reason"),
                            shape = MaterialTheme.shapes.medium,
                            label = { Text("Alasan wajib diisi") }
                        )
                        Button(
                            onClick = { showLossConfirmation = true },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("inventory.loss.confirm"),
                            shape = MaterialTheme.shapes.medium,
                            enabled = !isRecordingLoss && lossProduct != null &&
                                lossQuantity.toLongOrNull()?.let { it > 0 && it <= lossProduct!!.stockQuantity } == true &&
                                lossReason.isNotBlank()
                        ) { Text("Catat kehilangan stok") }
                    }
                }
            }

            if (message != null) {
                item {
                    Card(
                        Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Row(Modifier.padding(BerkahDimens.cardPadding),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(message!!, Modifier.weight(1f))
                            TextButton(onClick = viewModel::dismissMessage) { Text("Tutup") }
                        }
                    }
                }
            }

            item {
                BerkahPosSectionHeader(
                    title = "Riwayat pembelian",
                    supportingText = "${purchases.size} catatan pembelian tersimpan."
                )
            }
            if (purchases.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().testTag("purchase.history.empty"),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Column(Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Belum ada pembelian stok yang dicatat.",
                                style = MaterialTheme.typography.titleSmall)
                            Text("Pembelian yang berhasil disimpan akan muncul di sini.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                items(purchases, key = { it.id }) { purchase ->
                    Card(
                        Modifier.fillMaxWidth().testTag("purchase.history.row.${purchase.id}"),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)) {
                            Text(purchase.purchaseNumber, style = MaterialTheme.typography.titleSmall)
                            Text(
                                purchase.supplierName ?: "Pemasok tidak dicantumkan",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Total biaya perolehan: ${Rupiah.from(purchase.totalCostRupiah).formatIdr()}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))
                                    .format(Date(purchase.purchasedAtEpochMillis)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            purchase.note?.takeIf(String::isNotBlank)?.let { Text(it) }
                        }
                    }
                }
            }
        }
    }

    if (showLossConfirmation) {
        AlertDialog(
            onDismissRequest = {
                if (!isRecordingLoss) showLossConfirmation = false
            },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    "Konfirmasi kehilangan stok",
                    modifier = Modifier.testTag("inventory.loss.confirmation.dialog.title"),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)) {
                    Text(
                        "${lossProduct?.name}: $lossQuantity unit. Nilai kerugian persediaan akan masuk ke laporan pada tanggal pencatatan."
                    )
                    if (!isRecordingLoss && message != null) {
                        Text(
                            message.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("inventory.loss.error")
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val product = lossProduct
                        val qty = lossQuantity.toLongOrNull()
                        if (product != null && qty != null) {
                            viewModel.recordLoss(StockLossRequest(product.id, qty, lossReason)) {
                                showLossConfirmation = false
                                lossProduct = null
                                lossQuantity = "1"
                                lossReason = ""
                            }
                        }
                    },
                    enabled = !isRecordingLoss,
                    modifier = Modifier.heightIn(min = BerkahDimens.minimumTouchTarget)
                        .testTag("inventory.loss.confirmation.submit"),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Text(if (isRecordingLoss) "Mencatat…" else "Konfirmasi")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLossConfirmation = false },
                    enabled = !isRecordingLoss
                ) { Text("Batal") }
            }
        )
    }
}

@Composable
private fun PurchaseNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.testTag(tag),
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = { Text(label) }
    )
}

@Composable
private fun PurchaseSummaryMetric(
    modifier: Modifier,
    label: String,
    value: String,
    tag: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = containerColor
    ) {
        Column(
            Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                value,
                modifier = Modifier.testTag(tag),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = contentColor
            )
            Text(label, style = MaterialTheme.typography.labelMedium, color = contentColor)
        }
    }
}
