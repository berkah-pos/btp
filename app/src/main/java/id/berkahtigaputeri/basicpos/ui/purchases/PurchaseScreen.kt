package id.berkahtigaputeri.basicpos.ui.purchases

import androidx.compose.foundation.layout.WindowInsets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
    val products by viewModel.products.collectAsState()
    val purchases by viewModel.purchases.collectAsState()
    val message by viewModel.message.collectAsState()
    val isSaving by viewModel.isSaving.collectAsState()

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
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BerkahPosTopAppBar(pageTitle = "Pembelian & persediaan") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("Catat pembelian stok", style = MaterialTheme.typography.titleLarge)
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
                            label = { Text("Pemasok (opsional)") }
                        )
                        Box {
                            OutlinedButton(
                                onClick = { productMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth().testTag("purchase.product")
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = quantity,
                                onValueChange = { quantity = it.filter(Char::isDigit) },
                                modifier = Modifier.weight(1f).testTag("purchase.quantity"),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                label = { Text("Jumlah") }
                            )
                            OutlinedTextField(
                                value = unitCost,
                                onValueChange = { unitCost = it.filter(Char::isDigit) },
                                modifier = Modifier.weight(1f).testTag("purchase.unitCost"),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                label = { Text("Harga beli/unit") }
                            )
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
                            modifier = Modifier.fillMaxWidth(),
                            enabled = selectedProduct != null && !selectedProductNeedsBaseline &&
                                parsedQuantity?.let { it > 0 } == true &&
                                parsedUnitCost?.let { it >= 0 } == true &&
                                candidateLineTotal != null
                        ) { Text("Tambahkan item pembelian") }

                        if (lines.isNotEmpty()) {
                            Text("Item pembelian", style = MaterialTheme.typography.titleMedium)
                            lines.forEach { line ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(line.product.name, style = MaterialTheme.typography.bodyMedium)
                                        val lineSubtotal = Math.multiplyExact(line.quantity, line.unitCostRupiah)
                                        Text(
                                            "${line.quantity} × ${Rupiah.from(line.unitCostRupiah).formatIdr()} = ${Rupiah.from(lineSubtotal).formatIdr()}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = { lines = lines.filterNot { it.product.id == line.product.id } }) {
                                        Text("Hapus")
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = additionalCost,
                            onValueChange = { additionalCost = it.filter(Char::isDigit) },
                            modifier = Modifier.fillMaxWidth().testTag("purchase.additionalCost"),
                            singleLine = true,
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
                        Text(
                            "Subtotal barang: ${subtotal?.let { Rupiah.from(it).formatIdr() } ?: "Nominal terlalu besar atau tidak valid"}"
                        )
                        Text(
                            "Total biaya perolehan: ${totalCost?.let { Rupiah.from(it).formatIdr() } ?: "Nominal terlalu besar atau tidak valid"}",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (totalCost != null) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                        )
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
                            modifier = Modifier.fillMaxWidth().testTag("purchase.save"),
                            enabled = !isSaving && lines.isNotEmpty() && parsedAdditional != null &&
                                parsedAdditional >= 0L && totalCost != null
                        ) { Text(if (isSaving) "Menyimpan pembelian…" else "Simpan pembelian & perbarui persediaan") }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("Kehilangan persediaan", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Catat barang rusak, hilang, atau kedaluwarsa. Nilai kerugian menggunakan bagian nilai persediaan yang dilepas secara proporsional.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box {
                            OutlinedButton(
                                onClick = { lossMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth().testTag("inventory.loss.product")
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
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("Jumlah hilang/rusak") }
                        )
                        OutlinedTextField(
                            value = lossReason,
                            onValueChange = { lossReason = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Alasan wajib diisi") }
                        )
                        Button(
                            onClick = { showLossConfirmation = true },
                            modifier = Modifier.fillMaxWidth().testTag("inventory.loss.confirm"),
                            enabled = lossProduct != null &&
                                lossQuantity.toLongOrNull()?.let { it > 0 && it <= lossProduct!!.stockQuantity } == true &&
                                lossReason.isNotBlank()
                        ) { Text("Catat kehilangan stok") }
                    }
                }
            }

            if (message != null) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(message!!, Modifier.weight(1f))
                            TextButton(onClick = viewModel::dismissMessage) { Text("Tutup") }
                        }
                    }
                }
            }

            item { Text("Riwayat pembelian", style = MaterialTheme.typography.titleLarge) }
            if (purchases.isEmpty()) {
                item { Text("Belum ada pembelian stok yang dicatat.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(purchases, key = { it.id }) { purchase ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(purchase.purchaseNumber, style = MaterialTheme.typography.titleSmall)
                            Text(purchase.supplierName ?: "Pemasok tidak dicantumkan")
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
            onDismissRequest = { showLossConfirmation = false },
            title = { Text("Konfirmasi kehilangan stok") },
            text = {
                Text(
                    "${lossProduct?.name}: $lossQuantity unit. Nilai kerugian persediaan akan masuk ke laporan pada tanggal pencatatan."
                )
            },
            confirmButton = {
                Button(onClick = {
                    val product = lossProduct
                    val qty = lossQuantity.toLongOrNull()
                    if (product != null && qty != null) {
                        viewModel.recordLoss(StockLossRequest(product.id, qty, lossReason))
                    }
                    showLossConfirmation = false
                    lossProduct = null
                    lossQuantity = "1"
                    lossReason = ""
                }) { Text("Konfirmasi") }
            },
            dismissButton = {
                TextButton(onClick = { showLossConfirmation = false }) { Text("Batal") }
            }
        )
    }
}
