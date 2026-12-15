package id.berkahtigaputeri.basicpos.ui.finance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossExpenseRow
import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseCategories
import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseValidator
import java.util.Calendar
import java.util.TimeZone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.ObservationErrorCard
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceScreen(viewModel: FinanceViewModel) {
    val period by viewModel.period.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val expenses by viewModel.expenses.collectAsStateWithLifecycle()
    val observationError by viewModel.observationError.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val expenseMutationInProgress by viewModel.expenseMutationInProgress.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val currentMessage = message
        if (currentMessage == null) {
            snackbarHostState.currentSnackbarData?.dismiss()
            return@LaunchedEffect
        }

        snackbarHostState.showSnackbar(
            message = currentMessage,
            actionLabel = "Tutup",
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite
        )
        viewModel.dismissMessage()
    }

    var customMode by remember { mutableStateOf(false) }
    var startDate by remember { mutableStateOf("") }
    var endDate by remember { mutableStateOf("") }
    var editingExpense by remember { mutableStateOf<ProfitLossExpenseRow?>(null) }
    var deletingExpense by remember { mutableStateOf<ProfitLossExpenseRow?>(null) }
    var showExpenseEditor by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = { BerkahPosTopAppBar(pageTitle = "Laporan laba-rugi") }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding)
                .padding(horizontal = BerkahDimens.screenHorizontal)
                .testTag("finance.screen.list"),
            contentPadding = PaddingValues(vertical = BerkahDimens.screenVertical),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            item {
                ObservationErrorCard(message = observationError, onRetry = viewModel::retryObservations)
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)) {
                        BerkahPosSectionHeader(
                            title = "Periode laporan",
                            supportingText = "Pilih rentang waktu untuk melihat laba-rugi dan biaya operasional."
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("finance.period.presets"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PeriodButton(
                                label = "Harian",
                                selected = !customMode && period.label == "Hari ini",
                                tag = "finance.period.daily"
                            ) {
                                customMode = false
                                viewModel.selectPeriod(SalesPeriodType.DAILY)
                            }
                            PeriodButton(
                                label = "Mingguan",
                                selected = !customMode && period.label == "Minggu ini",
                                tag = "finance.period.weekly"
                            ) {
                                customMode = false
                                viewModel.selectPeriod(SalesPeriodType.WEEKLY)
                            }
                            PeriodButton(
                                label = "Bulanan",
                                selected = !customMode && period.label == "Bulan ini",
                                tag = "finance.period.monthly"
                            ) {
                                customMode = false
                                viewModel.selectPeriod(SalesPeriodType.MONTHLY)
                            }
                        }
                        OutlinedButton(
                            onClick = { customMode = !customMode },
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("finance.period.custom"),
                            shape = MaterialTheme.shapes.medium
                        ) { Text(if (customMode) "Tutup rentang kustom" else "Pilih periode kustom") }
                        if (customMode) {
                            OutlinedTextField(
                                value = startDate,
                                onValueChange = { startDate = it },
                                modifier = Modifier.fillMaxWidth().testTag("finance.period.start"),
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                label = { Text("Tanggal awal (YYYY-MM-DD)") }
                            )
                            OutlinedTextField(
                                value = endDate,
                                onValueChange = { endDate = it },
                                modifier = Modifier.fillMaxWidth().testTag("finance.period.end"),
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                label = { Text("Tanggal akhir (YYYY-MM-DD)") }
                            )
                            Button(
                                onClick = { viewModel.selectCustomPeriod(startDate, endDate) },
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = BerkahDimens.minimumTouchTarget)
                                    .testTag("finance.period.apply"),
                                shape = MaterialTheme.shapes.medium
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

            item {
                Card(
                    Modifier.fillMaxWidth().testTag("finance.expense.section"),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.padding(BerkahDimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)) {
                        BerkahPosSectionHeader(
                            title = "Biaya operasional",
                            supportingText = "Kelola pengeluaran usaha yang dicatat pada periode terpilih."
                        )
                        Text(
                            "Pembelian stok dicatat sebagai persediaan dan masuk HPP saat barang terjual, bukan sebagai biaya operasional. Pengambilan pribadi, pengeluaran pribadi, angsuran pokok pinjaman, dan pembelian aset berada di luar ringkasan biaya operasional ini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                editingExpense = null
                                showExpenseEditor = true
                            },
                            enabled = !expenseMutationInProgress,
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("finance.expense.add"),
                            shape = MaterialTheme.shapes.medium
                        ) { Text("Tambah Biaya") }
                    }
                }
            }

            item {
                BerkahPosSectionHeader(
                    title = "Biaya pada periode aktif",
                    supportingText = "${expenses.size} catatan biaya pada rentang terpilih."
                )
            }
            if (expenses.isEmpty()) {
                item {
                    Text(
                        "Belum ada biaya operasional pada periode ini.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(expenses, key = { it.id }) { expense ->
                    Card(
                        Modifier.fillMaxWidth().testTag("finance.expense.row.${expense.id}"),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(BerkahDimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(BerkahDimens.compactGap)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(expense.category, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    Rupiah.from(expense.amountRupiah).formatIdr(),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (expense.isVoided) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                                )
                            }
                            Text(expense.description.ifBlank { "Tanpa keterangan" })
                            Text(
                                formatExpenseDate(expense.incurredAtEpochMillis),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (expense.isVoided) {
                                Text(
                                    "DIHAPUS • jejak audit tetap disimpan",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = {
                                            editingExpense = expense
                                            showExpenseEditor = true
                                        },
                                        enabled = !expenseMutationInProgress,
                                        modifier = Modifier.testTag("finance.expense.edit.${expense.id}")
                                    ) { Text("Ubah") }
                                    TextButton(
                                        onClick = { deletingExpense = expense },
                                        enabled = !expenseMutationInProgress,
                                        modifier = Modifier.testTag("finance.expense.delete.${expense.id}")
                                    ) { Text("Hapus") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showExpenseEditor) {
        ExpenseEditorDialog(
            expense = editingExpense,
            saving = expenseMutationInProgress,
            onDismiss = {
                showExpenseEditor = false
                editingExpense = null
            },
            onSave = { expense, onSuccess, onError ->
                viewModel.saveExpense(expense, onSuccess, onError)
            }
        )
    }

    deletingExpense?.let { expense ->
        AlertDialog(
            onDismissRequest = {
                if (!expenseMutationInProgress) deletingExpense = null
            },
            title = { Text("Hapus biaya?") },
            text = {
                Text(
                    "Catatan ${expense.category} sebesar ${Rupiah.from(expense.amountRupiah).formatIdr()} akan dikeluarkan dari perhitungan laba-rugi. Catatan tetap disimpan sebagai jejak audit."
                )
            },
            confirmButton = {
                Button(
                    enabled = !expenseMutationInProgress,
                    onClick = {
                        viewModel.voidExpense(expense.id)
                        deletingExpense = null
                    },
                    modifier = Modifier.testTag("finance.expense.confirmDelete")
                ) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(
                    enabled = !expenseMutationInProgress,
                    onClick = { deletingExpense = null }
                ) { Text("Batal") }
            }
        )
    }
}

private data class ExpenseCategoryOption(val storageKey: String, val label: String)

private val expenseCategoryOptions = listOf(
    ExpenseCategoryOption(OperatingExpenseCategories.RENT, "Sewa"),
    ExpenseCategoryOption(OperatingExpenseCategories.UTILITIES, "Listrik & Air"),
    ExpenseCategoryOption(OperatingExpenseCategories.SALARIES, "Gaji"),
    ExpenseCategoryOption(OperatingExpenseCategories.TRANSPORT, "Transportasi"),
    ExpenseCategoryOption(OperatingExpenseCategories.MARKETING, "Pemasaran"),
    ExpenseCategoryOption(OperatingExpenseCategories.MAINTENANCE, "Pemeliharaan"),
    ExpenseCategoryOption(OperatingExpenseCategories.OTHER, "Lainnya")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseEditorDialog(
    expense: ProfitLossExpenseRow?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        OperatingExpense,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) -> Unit
) {
    val storedCategory = expense?.category?.let(OperatingExpenseValidator::normalizeCategory)
    val categoryOptions = remember(storedCategory) {
        if (storedCategory != null && expenseCategoryOptions.none { it.storageKey == storedCategory }) {
            expenseCategoryOptions + ExpenseCategoryOption(storedCategory, expense.category)
        } else {
            expenseCategoryOptions
        }
    }
    var category by remember(expense?.id) { mutableStateOf(storedCategory.orEmpty()) }
    var categoryMenuExpanded by remember { mutableStateOf(false) }
    var description by remember(expense?.id) { mutableStateOf(expense?.description.orEmpty()) }
    var amount by remember(expense?.id) { mutableStateOf(expense?.amountRupiah?.toString().orEmpty()) }
    var selectedDate by remember(expense?.id) {
        mutableStateOf(
            expense?.incurredAtEpochMillis?.let(::localDayStart)
                ?: localDayStart(System.currentTimeMillis())
        )
    }
    var datePickerVisible by remember { mutableStateOf(false) }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = localDateToUtcPickerMillis(selectedDate)
    )
    val categoryLabel = categoryOptions.firstOrNull { it.storageKey == category }?.label
        ?: category.takeIf(String::isNotBlank)
        ?: "Pilih kategori biaya"

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (expense == null) "Tambah Biaya" else "Ubah Biaya") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box {
                    OutlinedButton(
                        onClick = { categoryMenuExpanded = true },
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().testTag("finance.expense.category")
                    ) { Text("Kategori Biaya: $categoryLabel") }
                    DropdownMenu(
                        expanded = categoryMenuExpanded,
                        onDismissRequest = { categoryMenuExpanded = false }
                    ) {
                        categoryOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    category = option.storageKey
                                    categoryMenuExpanded = false
                                    validationMessage = null
                                },
                                modifier = Modifier.testTag("finance.expense.category.${option.storageKey}")
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { datePickerVisible = true },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().testTag("finance.expense.date")
                ) { Text("Tanggal: ${formatExpenseDate(selectedDate)}") }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth().testTag("finance.expense.amount"),
                    enabled = !saving,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Jumlah (Rupiah)") }
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(500) },
                    modifier = Modifier.fillMaxWidth().testTag("finance.expense.description"),
                    enabled = !saving,
                    label = { Text("Keterangan (opsional)") },
                    supportingText = { Text("${description.length}/500 karakter") }
                )
                if (validationMessage != null) {
                    Text(
                        validationMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("finance.expense.validation")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedAmount = amount.toLongOrNull()
                    validationMessage = when {
                        category.isBlank() -> "Kategori biaya wajib dipilih."
                        amount.isBlank() -> "Jumlah biaya wajib diisi."
                        parsedAmount == null -> "Jumlah biaya tidak valid."
                        parsedAmount <= 0L -> "Jumlah biaya harus lebih dari nol."
                        selectedDate <= 0L -> "Tanggal biaya tidak valid."
                        else -> null
                    }
                    if (validationMessage == null) {
                        onSave(
                            OperatingExpense(
                                id = expense?.id ?: 0L,
                                category = category,
                                description = description.trim().takeIf(String::isNotEmpty),
                                amountRupiah = parsedAmount!!,
                                incurredAtEpochMillis = selectedDate
                            ),
                            { onDismiss() },
                            { error -> validationMessage = error }
                        )
                    }
                },
                enabled = !saving,
                modifier = Modifier.testTag("finance.expense.save")
            ) { Text(if (saving) "Menyimpan…" else "Simpan") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Batal") }
        }
    )

    if (datePickerVisible) {
        DatePickerDialog(
            onDismissRequest = { datePickerVisible = false },
            confirmButton = {
                TextButton(
                    enabled = datePickerState.selectedDateMillis != null,
                    onClick = {
                        datePickerState.selectedDateMillis?.let {
                            selectedDate = utcPickerMillisToLocalDate(it)
                        }
                        datePickerVisible = false
                    }
                ) { Text("Pilih") }
            },
            dismissButton = {
                TextButton(onClick = { datePickerVisible = false }) { Text("Batal") }
            }
        ) {
            DatePicker(
                state = datePickerState,
                modifier = Modifier.testTag("finance.expense.datePicker")
            )
        }
    }
}

private fun localDayStart(epochMillis: Long): Long =
    Calendar.getInstance().apply {
        timeInMillis = epochMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

private fun localDateToUtcPickerMillis(localEpochMillis: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = localEpochMillis }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(
            local.get(Calendar.YEAR),
            local.get(Calendar.MONTH),
            local.get(Calendar.DAY_OF_MONTH),
            0,
            0,
            0
        )
    }.timeInMillis
}

private fun utcPickerMillisToLocalDate(utcEpochMillis: Long): Long {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcEpochMillis }
    return Calendar.getInstance().apply {
        clear()
        set(
            utc.get(Calendar.YEAR),
            utc.get(Calendar.MONTH),
            utc.get(Calendar.DAY_OF_MONTH),
            0,
            0,
            0
        )
    }.timeInMillis
}

private fun formatExpenseDate(epochMillis: Long): String =
    SimpleDateFormat("dd MMM yyyy", Locale.forLanguageTag("id-ID")).format(Date(epochMillis))

@Composable
private fun PeriodButton(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    if (selected) Button(
        onClick = onClick,
        modifier = Modifier.width(92.dp)
            .heightIn(min = BerkahDimens.minimumTouchTarget)
            .testTag(tag),
        shape = MaterialTheme.shapes.medium
    ) { Text(label) }
    else OutlinedButton(
        onClick = onClick,
        modifier = Modifier.width(92.dp)
            .heightIn(min = BerkahDimens.minimumTouchTarget)
            .testTag(tag),
        shape = MaterialTheme.shapes.medium
    ) { Text(label) }
}

@Composable
private fun ProfitLossStatement(summary: ProfitLossSummary) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("finance.profit-loss.statement"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)) {
            BerkahPosSectionHeader(
                title = "Laporan ${summary.period.label}",
                supportingText = "Ringkasan penjualan, HPP, biaya dan hasil operasional pada periode ini."
            )
            Text(
                "Penjualan bersih setelah diskon dan retur, sebelum pajak. Pajak yang dipungut bukan pendapatan usaha. Pembelian stok dicatat sebagai persediaan, bukan langsung sebagai biaya. Laba ini belum mengurangi PPh badan/orang pribadi dan biaya yang belum dicatat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Column(Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Penjualan bersih", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(
                        formatSignedRupiah(summary.netSalesRupiah),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            BerkahPosSectionHeader(title = "Penjualan")
            FinanceRow("Penjualan kotor", summary.grossSalesRupiah)
            FinanceRow("Diskon penjualan", -summary.discountRupiah)
            FinanceRow("Retur penjualan", -summary.salesReturnRupiah)
            FinanceRow("Penjualan bersih", summary.netSalesRupiah, emphasized = true)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BerkahPosSectionHeader(title = "HPP & biaya")
            FinanceRow("HPP bersih", -summary.costOfGoodsSoldRupiah)
            FinanceRow("Laba kotor", summary.grossProfitRupiah, emphasized = true)
            FinanceRow("Biaya operasional", -summary.operatingExpenseRupiah)
            FinanceRow("Kerugian persediaan", -summary.inventoryLossRupiah)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = if (summary.isCostComplete) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.errorContainer
            ) {
                Column(Modifier.padding(BerkahDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FinanceRow(
                        if (summary.isCostComplete) "Laba bersih operasional"
                        else "Laba operasional sementara",
                        summary.netProfitRupiah,
                        emphasized = true,
                        highlight = true
                    )
                    Text(
                        "${summary.transactionCount} transaksi",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (summary.isCostComplete) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onErrorContainer
                    )
                    if (!summary.isCostComplete) {
                        Text(
                            "PERHATIAN: HPP belum diketahui untuk ${summary.unknownCostQuantity} unit transaksi/retur dan nilai kerugian belum diketahui untuk ${summary.unknownInventoryLossQuantity} unit. Angka laba belum final. Lengkapi modal baseline stok lama; HPP historis tidak akan ditebak.",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(
                            "HPP dan nilai kerugian persediaan tercatat untuk seluruh pergerakan dalam periode ini.",
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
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
            formatSignedRupiah(value),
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


/**
 * Profit-and-loss rows are signed presentation values; the Rupiah value object
 * intentionally accepts only non-negative monetary amounts.
 */
private fun formatSignedRupiah(value: Long): String {
    val sign = if (value < 0L) "−" else ""
    val magnitude = if (value < 0L) Math.negateExact(value) else value
    return sign + Rupiah.from(magnitude).formatIdr()
}
