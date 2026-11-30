package id.berkahtigaputeri.basicpos.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossSummary
import id.berkahtigaputeri.basicpos.domain.model.SalesPeriodType
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FinanceScreen(viewModel: FinanceViewModel) {
    val period by viewModel.period.collectAsState()
    val summary by viewModel.summary.collectAsState()
    val expenses by viewModel.expenses.collectAsState()
    val message by viewModel.message.collectAsState()

    var customMode by remember { mutableStateOf(false) }
    var startDate by remember { mutableStateOf("") }
    var endDate by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Operasional") }
    var description by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var voidingExpenseId by remember { mutableStateOf<Long?>(null) }

    Scaffold(
        topBar = { BerkahPosTopAppBar(pageTitle = "Laporan laba-rugi") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Periode laporan", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PeriodButton("Harian", !customMode && period.label == "Hari ini") {
                                customMode = false
                                viewModel.selectPeriod(SalesPeriodType.DAILY)
                            }
                            PeriodButton("Mingguan", !customMode && period.label == "Minggu ini") {
                                customMode = false
                                viewModel.selectPeriod(SalesPeriodType.WEEKLY)
                            }
                            PeriodButton("Bulanan", !customMode && period.label == "Bulan ini") {
                                customMode = false
                                viewModel.selectPeriod(SalesPeriodType.MONTHLY)
                            }
                        }
                        OutlinedButton(
                            onClick = { customMode = !customMode },
                            modifier = Modifier.fillMaxWidth().testTag("finance.period.custom")
                        ) { Text(if (customMode) "Tutup rentang kustom" else "Pilih periode kustom") }
                        if (customMode) {
                            OutlinedTextField(
                                value = startDate,
                                onValueChange = { startDate = it },
                                modifier = Modifier.fillMaxWidth().testTag("finance.period.start"),
                                singleLine = true,
                                label = { Text("Tanggal awal (YYYY-MM-DD)") }
                            )
                            OutlinedTextField(
                                value = endDate,
                                onValueChange = { endDate = it },
                                modifier = Modifier.fillMaxWidth().testTag("finance.period.end"),
                                singleLine = true,
                                label = { Text("Tanggal akhir (YYYY-MM-DD)") }
                            )
                            Button(
                                onClick = { viewModel.selectCustomPeriod(startDate, endDate) },
                                modifier = Modifier.fillMaxWidth().testTag("finance.period.apply")
                            ) { Text("Terapkan periode") }
                        }
                        Text(
                            "Periode aktif: ${period.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            if (summary == null) {
                item { Text("Menghitung laporan keuangan…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                item { ProfitLossStatement(summary!!) }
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

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Catat biaya operasional", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(
                            value = category,
                            onValueChange = { category = it },
                            modifier = Modifier.fillMaxWidth().testTag("finance.expense.category"),
                            singleLine = true,
                            label = { Text("Kategori biaya") },
                            supportingText = { Text("Contoh: sewa, gaji, listrik, internet, transportasi.") }
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            modifier = Modifier.fillMaxWidth().testTag("finance.expense.description"),
                            singleLine = true,
                            label = { Text("Keterangan") }
                        )
                        OutlinedTextField(
                            value = amount,
                            onValueChange = { amount = it.filter(Char::isDigit) },
                            modifier = Modifier.fillMaxWidth().testTag("finance.expense.amount"),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("Nominal (Rupiah)") }
                        )
                        Button(
                            onClick = {
                                val parsed = amount.toLongOrNull()
                                if (parsed != null && parsed > 0) {
                                    viewModel.addExpense(category, description, parsed)
                                    description = ""
                                    amount = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("finance.expense.save"),
                            enabled = category.isNotBlank() && description.isNotBlank() &&
                                amount.toLongOrNull()?.let { it > 0 } == true
                        ) { Text("Simpan biaya") }
                    }
                }
            }

            item { Text("Biaya pada periode aktif", style = MaterialTheme.typography.titleLarge) }
            if (expenses.isEmpty()) {
                item { Text("Belum ada biaya operasional pada periode ini.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(expenses, key = { it.id }) { expense ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(expense.category, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    Rupiah.from(expense.amountRupiah).formatIdr(),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (expense.isVoided) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                                )
                            }
                            Text(expense.description)
                            Text(
                                SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))
                                    .format(Date(expense.incurredAtEpochMillis)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (expense.isVoided) {
                                Text("DIBATALKAN", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                            } else {
                                TextButton(onClick = { voidingExpenseId = expense.id }) {
                                    Text("Batalkan biaya")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (voidingExpenseId != null) {
        AlertDialog(
            onDismissRequest = { voidingExpenseId = null },
            title = { Text("Batalkan catatan biaya?") },
            text = {
                Text("Catatan tetap disimpan untuk audit, tetapi tidak lagi dihitung ke laba-rugi.")
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.voidExpense(voidingExpenseId!!)
                    voidingExpenseId = null
                }) { Text("Batalkan biaya") }
            },
            dismissButton = {
                TextButton(onClick = { voidingExpenseId = null }) { Text("Kembali") }
            }
        )
    }
}

@Composable
private fun PeriodButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, modifier = Modifier.width(92.dp)) { Text(label) }
    else OutlinedButton(onClick = onClick, modifier = Modifier.width(92.dp)) { Text(label) }
}

@Composable
private fun ProfitLossStatement(summary: ProfitLossSummary) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Laporan ${summary.period.label}", style = MaterialTheme.typography.titleLarge)
            Text(
                "Penjualan bersih setelah diskon dan retur, sebelum pajak. Pajak yang dipungut bukan pendapatan usaha. Pembelian stok dicatat sebagai persediaan, bukan langsung sebagai biaya. Laba ini belum mengurangi PPh badan/orang pribadi dan biaya yang belum dicatat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FinanceRow("Penjualan kotor", summary.grossSalesRupiah)
            FinanceRow("Diskon penjualan", -summary.discountRupiah)
            FinanceRow("Retur penjualan", -summary.salesReturnRupiah)
            FinanceRow("Penjualan bersih", summary.netSalesRupiah, emphasized = true)
            Spacer(Modifier.height(3.dp))
            FinanceRow("HPP bersih", -summary.costOfGoodsSoldRupiah)
            FinanceRow("Laba kotor", summary.grossProfitRupiah, emphasized = true)
            Spacer(Modifier.height(3.dp))
            FinanceRow("Biaya operasional", -summary.operatingExpenseRupiah)
            FinanceRow("Kerugian persediaan", -summary.inventoryLossRupiah)
            FinanceRow(
                if (summary.isCostComplete) "Laba bersih operasional" else "Laba operasional sementara",
                summary.netProfitRupiah,
                emphasized = true,
                highlight = true
            )
            Text(
                "${summary.transactionCount} transaksi",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!summary.isCostComplete) {
                Text(
                    "PERHATIAN: HPP belum diketahui untuk ${summary.unknownCostQuantity} unit transaksi/retur dan nilai kerugian belum diketahui untuk ${summary.unknownInventoryLossQuantity} unit. Angka laba belum final. Lengkapi modal baseline stok lama; HPP historis tidak akan ditebak.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text(
                    "HPP dan nilai kerugian persediaan tercatat untuk seluruh pergerakan dalam periode ini.",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun FinanceRow(
    label: String,
    value: Long,
    emphasized: Boolean = false,
    highlight: Boolean = false
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            label,
            style = if (emphasized) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal
        )
        Text(
            Rupiah.from(value).formatIdr(),
            style = if (emphasized) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                highlight && value < 0 -> MaterialTheme.colorScheme.error
                highlight -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            }
        )
    }
}
