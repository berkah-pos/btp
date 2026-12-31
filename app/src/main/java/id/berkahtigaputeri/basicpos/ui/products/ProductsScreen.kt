package id.berkahtigaputeri.basicpos.ui.products

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.text.font.FontWeight
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosSectionHeader
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusIndicator
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusTone
import id.berkahtigaputeri.basicpos.ui.theme.BerkahDimens
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import id.berkahtigaputeri.basicpos.core.money.Rupiah
import id.berkahtigaputeri.basicpos.core.money.formatIdr
import id.berkahtigaputeri.basicpos.domain.model.Category
import id.berkahtigaputeri.basicpos.domain.model.Product
import id.berkahtigaputeri.basicpos.ui.barcode.BarcodeScannerDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductsScreen(
    viewModel: ProductsViewModel,
    onOpenPurchases: () -> Unit
) {
    val products by viewModel.products.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var editingProductId by rememberSaveable { mutableStateOf<Long?>(null) }
    var cameraPermissionDenialCount by rememberSaveable { mutableIntStateOf(0) }
    var cameraPermissionPermanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var showProductDialog by rememberSaveable { mutableStateOf(false) }
    var showCategoryDialog by rememberSaveable { mutableStateOf(false) }
    val editingProduct = products.firstOrNull { it.id == editingProductId }
    var deletingProduct by remember { mutableStateOf<Product?>(null) }
    var showSampleConfirmation by remember { mutableStateOf(false) }
    var selectedCategoryId by remember { mutableStateOf<Long?>(null) }
    val visibleProducts = remember(products, selectedCategoryId) {
        if (selectedCategoryId == null) products
        else products.filter { it.categoryId == selectedCategoryId }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BerkahPosTopAppBar(
                pageTitle = "Produk",
                actions = {
                    TextButton(
                        onClick = { showCategoryDialog = true },
                        modifier = Modifier.testTag("products.categories")
                    ) {
                        Icon(Icons.Filled.Category, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Kategori")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingProductId = null
                    showProductDialog = true
                },
                modifier = Modifier
                    .testTag("products.add")
                    .semantics {
                        contentDescription = "Tambah produk"
                    }
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
            }
        }
    ) { innerPadding ->
        val catalogModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = BerkahDimens.screenHorizontal)
        Column(
            modifier = if (visibleProducts.isEmpty()) {
                catalogModifier.verticalScroll(rememberScrollState())
            } else {
                catalogModifier
            },
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.sectionGap)
        ) {
            BerkahPosSectionHeader(
                title = "Katalog produk",
                supportingText = "Kelola produk, harga jual, kategori, dan informasi persediaan."
            )
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::updateQuery,
                modifier = Modifier.fillMaxWidth().testTag("products.search"),
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.updateQuery("") },
                            modifier = Modifier.testTag("products.search.clear")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Hapus pencarian")
                        }
                    }
                },
                placeholder = { Text("Cari nama, SKU, atau barcode") }
            )
            if (categories.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Filter kategori",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = selectedCategoryId == null,
                                onClick = { selectedCategoryId = null },
                                label = { Text("Semua") },
                                modifier = Modifier.testTag("products.category.all")
                            )
                        }
                        items(categories, key = { it.id }) { category ->
                            FilterChip(
                                selected = selectedCategoryId == category.id,
                                onClick = {
                                    selectedCategoryId =
                                        if (selectedCategoryId == category.id) null else category.id
                                },
                                label = { Text(category.name) },
                                modifier = Modifier.testTag("products.category.${category.id}")
                            )
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = onOpenPurchases,
                modifier = Modifier.fillMaxWidth().testTag("products.open-purchases")
            ) {
                Text("Pembelian & persediaan")
            }

            if (message != null) {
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
                        TextButton(onClick = viewModel::dismissMessage) {
                            Text("Tutup")
                        }
                    }
                }
            }

            if (visibleProducts.isEmpty()) {
                if (products.isEmpty() && query.isBlank() && selectedCategoryId == null) {
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "Belum ada produk. Tekan + untuk menambahkan produk pertama.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = { showSampleConfirmation = true }) {
                            Text("Coba dengan data contoh")
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            when {
                                selectedCategoryId != null -> "Tidak ada produk dalam kategori ini."
                                else -> "Produk tidak ditemukan."
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Periksa pencarian atau tampilkan seluruh produk.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                selectedCategoryId = null
                                viewModel.updateQuery("")
                            }
                        ) { Text("Tampilkan semua produk") }
                    }
                }
            } else {
                Text(
                    text = "Menampilkan ${visibleProducts.size} produk",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("products.result-count")
                )
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("products.list"),
                    verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(visibleProducts, key = { it.id }) { product ->
                        ProductCard(
                            product = product,
                            category = categories.firstOrNull { it.id == product.categoryId },
                            onEdit = {
                                editingProductId = product.id
                                showProductDialog = true
                            },
                            onDelete = { deletingProduct = product }
                        )
                    }
                }
            }
        }
    }

    if (showProductDialog && (editingProductId == null || editingProduct != null)) {
        ProductEditorDialog(
            product = editingProduct,
            categories = categories,
            cameraPermissionDenialCount = cameraPermissionDenialCount,
            cameraPermissionPermanentlyDenied = cameraPermissionPermanentlyDenied,
            onCameraPermissionResult = { granted, permanentlyDenied ->
                if (granted) cameraPermissionDenialCount = 0 else cameraPermissionDenialCount += 1
                cameraPermissionPermanentlyDenied = permanentlyDenied
            },
            onDismiss = {
                showProductDialog = false
                editingProductId = null
            },
            onSave = {
                viewModel.saveProduct(it)
                showProductDialog = false
                editingProductId = null
            }
        )
    }

    if (showCategoryDialog) {
        CategoryEditorDialog(
            onDismiss = { showCategoryDialog = false },
            onSave = {
                viewModel.saveCategory(it)
                showCategoryDialog = false
            }
        )
    }

    if (showSampleConfirmation) {
        AlertDialog(
            onDismissRequest = { showSampleConfirmation = false },
            title = { Text("Tambahkan data contoh?") },
            text = {
                Text(
                    "Tiga produk dengan awalan [CONTOH] akan ditambahkan ke katalog. Tidak ada transaksi atau penjualan contoh yang dibuat. Produk contoh dapat diedit atau dihapus."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showSampleConfirmation = false
                    viewModel.seedSampleProducts()
                }) { Text("Tambahkan contoh") }
            },
            dismissButton = {
                TextButton(onClick = { showSampleConfirmation = false }) { Text("Batal") }
            }
        )
    }

    deletingProduct?.let { product ->
        AlertDialog(
            onDismissRequest = { deletingProduct = null },
            title = { Text("Hapus produk?") },
            text = {
                Text(
                    "Produk ${product.name} hanya dapat dihapus setelah stok dan nilai persediaannya nol. " +
                        "Habiskan stok atau catat kehilangan persediaan terlebih dahulu. Riwayat struk lama tetap disimpan."
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.deleteProduct(product.id)
                    deletingProduct = null
                }) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { deletingProduct = null }) { Text("Batal") }
            }
        )
    }
}

@Composable
private fun ProductCard(
    product: Product,
    category: Category?,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("product.card.${product.sku ?: product.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.Top
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Filled.Inventory2,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp).size(22.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = product.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        BerkahPosStatusIndicator(
                            label = if (product.stockQuantity > 0L) "Stok tersedia" else "Stok kosong",
                            tone = if (product.stockQuantity > 0L) {
                                BerkahPosStatusTone.Success
                            } else {
                                BerkahPosStatusTone.Warning
                            }
                        )
                        category?.let {
                            Text(
                                text = it.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Harga jual kasir",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = Rupiah.from(product.priceRupiah).formatIdr(),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }

            androidx.compose.material3.HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant
            )

            val currentAverageCostRupiah = product.averageCostRupiah
            if (currentAverageCostRupiah != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Text(
                        "Modal rata-rata/unit",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        Rupiah.from(currentAverageCostRupiah).formatIdr(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
                val grossPerUnit = product.priceRupiah - currentAverageCostRupiah
                Text(
                    text = if (grossPerUnit >= 0L) {
                        "Estimasi laba kotor/unit: ${Rupiah.from(grossPerUnit).formatIdr()}"
                    } else {
                        "Harga jual di bawah modal: ${Rupiah.from(-grossPerUnit).formatIdr()}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (grossPerUnit >= 0L) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            } else {
                BerkahPosStatusIndicator(
                    label = if (product.stockQuantity > 0L) "HPP belum diketahui" else "HPP belum terbentuk",
                    tone = if (product.stockQuantity > 0L) {
                        BerkahPosStatusTone.Warning
                    } else {
                        BerkahPosStatusTone.Information
                    }
                )
                Text(
                    text = if (product.stockQuantity > 0L) {
                        "Laporan laba belum lengkap untuk produk ini sampai HPP diketahui."
                    } else {
                        "HPP akan terbentuk saat stok tersedia."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Stok saat ini",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${product.stockQuantity} unit",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(
                    horizontalAlignment = androidx.compose.ui.Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        "SKU",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        product.sku?.takeIf(String::isNotBlank) ?: "—",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            product.barcode?.takeIf(String::isNotBlank)?.let { value ->
                Text(
                    text = "Barcode: $value",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onEdit,
                    modifier = Modifier.semantics {
                        contentDescription = "Edit produk ${product.name}"
                    }
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit")
                }
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.semantics {
                        contentDescription = "Hapus produk ${product.name}"
                    }
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Hapus")
                }
            }
        }
    }
}

@Composable
private fun ProductEditorDialog(
    product: Product?,
    categories: List<Category>,
    cameraPermissionDenialCount: Int,
    cameraPermissionPermanentlyDenied: Boolean,
    onCameraPermissionResult: (granted: Boolean, permanentlyDenied: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: (Product) -> Unit
) {
    var name by rememberSaveable(product?.id) { mutableStateOf(product?.name.orEmpty()) }
    var sku by rememberSaveable(product?.id) { mutableStateOf(product?.sku.orEmpty()) }
    var barcode by rememberSaveable(product?.id) { mutableStateOf(product?.barcode.orEmpty()) }
    var showBarcodeScanner by remember(product?.id) { mutableStateOf(false) }
    var price by rememberSaveable(product?.id) {
        mutableStateOf(product?.priceRupiah?.toString().orEmpty())
    }
    var averageCost by rememberSaveable(product?.id) {
        mutableStateOf(product?.currentUnitCostRupiah?.toString().orEmpty())
    }
    var hppChanged by rememberSaveable(product?.id) { mutableStateOf(false) }
    var stock by rememberSaveable(product?.id) {
        mutableStateOf(product?.stockQuantity?.toString() ?: "0")
    }
    val hppApplicable = stock.toLongOrNull()?.let { it > 0L } == true
    var categoryId by rememberSaveable(product?.id) { mutableStateOf(product?.categoryId) }
    var categoryMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var validationMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var invalidField by rememberSaveable { mutableStateOf<String?>(null) }

    val nameFocusRequester = remember(product?.id) { FocusRequester() }
    val skuFocusRequester = remember(product?.id) { FocusRequester() }
    val barcodeFocusRequester = remember(product?.id) { FocusRequester() }
    val averageCostFocusRequester = remember(product?.id) { FocusRequester() }
    val priceFocusRequester = remember(product?.id) { FocusRequester() }
    val stockFocusRequester = remember(product?.id) { FocusRequester() }
    val nameBringIntoViewRequester = remember(product?.id) { BringIntoViewRequester() }
    val averageCostBringIntoViewRequester = remember(product?.id) { BringIntoViewRequester() }
    val priceBringIntoViewRequester = remember(product?.id) { BringIntoViewRequester() }
    val stockBringIntoViewRequester = remember(product?.id) { BringIntoViewRequester() }
    val focusManager = LocalFocusManager.current

    fun clearValidationFor(field: String) {
        if (invalidField == field) {
            invalidField = null
            validationMessage = null
        }
    }

    LaunchedEffect(validationMessage, invalidField) {
        if (validationMessage != null) {
            when (invalidField) {
                "name" -> {
                    nameFocusRequester.requestFocus()
                    nameBringIntoViewRequester.bringIntoView()
                }
                "averageCost" -> {
                    averageCostFocusRequester.requestFocus()
                    averageCostBringIntoViewRequester.bringIntoView()
                }
                "price" -> {
                    priceFocusRequester.requestFocus()
                    priceBringIntoViewRequester.bringIntoView()
                }
                "stock" -> {
                    stockFocusRequester.requestFocus()
                    stockBringIntoViewRequester.bringIntoView()
                }
            }
        }
    }

    AlertDialog(
        modifier = Modifier.imePadding(),
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (product == null) "Tambah produk" else "Edit produk",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Lengkapi identitas, harga, persediaan, dan kategori produk.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "* Wajib diisi",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ProductEditorSection(
                    title = "IDENTITAS PRODUK",
                    supportingText = "Nama menjadi identitas utama produk. SKU dan barcode bersifat opsional.",
                    testTag = "product.editor.section.identity"
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewRequester(nameBringIntoViewRequester)
                    ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            clearValidationFor("name")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(nameFocusRequester)
                            .testTag("product.name"),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        isError = invalidField == "name",
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = { skuFocusRequester.requestFocus() }
                        ),
                        label = { Text("Nama produk *") },
                        supportingText = { Text("Nama wajib diisi.") }
                    )
                    if (invalidField == "name" && validationMessage != null) {
                        ProductEditorValidationMessage(validationMessage!!)
                    }
                    }
                    OutlinedTextField(
                        value = sku,
                        onValueChange = { sku = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(skuFocusRequester)
                            .testTag("product.sku"),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = { barcodeFocusRequester.requestFocus() }
                        ),
                        label = { Text("SKU (opsional)") },
                        supportingText = { Text("Kode internal untuk membedakan produk.") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = barcode,
                            onValueChange = { barcode = it.filterNot(Char::isWhitespace) },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(barcodeFocusRequester)
                                .testTag("product.barcode"),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(
                                onNext = {
                                    if (product == null || product.stockQuantity > 0L) {
                                        averageCostFocusRequester.requestFocus()
                                    } else {
                                        priceFocusRequester.requestFocus()
                                    }
                                }
                            ),
                            label = { Text("Barcode (opsional)") }
                        )
                        OutlinedButton(
                            onClick = { showBarcodeScanner = true },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(
                                Icons.Filled.QrCodeScanner,
                                contentDescription = "Scan barcode"
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Pindai")
                        }
                    }
                }

                ProductEditorSection(
                    title = "HARGA & PERSEDIAAN",
                    supportingText = "Gunakan nominal Rupiah tanpa pemisah ribuan. Nilai HPP membantu menghitung laba.",
                    testTag = "product.editor.section.pricing"
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewRequester(averageCostBringIntoViewRequester)
                    ) {
                    OutlinedTextField(
                        value = averageCost,
                        onValueChange = {
                            averageCost = it.filter(Char::isDigit)
                            hppChanged = true
                            clearValidationFor("averageCost")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(averageCostFocusRequester)
                            .testTag("product.averageCost"),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        enabled = product == null || product.stockQuantity > 0L,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { priceFocusRequester.requestFocus() }
                        ),
                        isError = invalidField == "averageCost",
                        label = { Text("Harga Pokok (HPP) — opsional") },
                        supportingText = {
                            Text(
                                when {
                                    !hppApplicable -> "HPP dapat diisi setelah stok tersedia."
                                    averageCost.isBlank() -> "Kosong berarti belum diketahui. Isi 0 jika HPP memang nol."
                                    else -> "Perubahan hanya berlaku untuk nilai stok saat ini; transaksi lama tetap."
                                }
                            )
                        }
                    )
                    if (invalidField == "averageCost" && validationMessage != null) {
                        ProductEditorValidationMessage(validationMessage!!)
                    }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewRequester(priceBringIntoViewRequester)
                    ) {
                    OutlinedTextField(
                        value = price,
                        onValueChange = {
                            price = it.filter(Char::isDigit)
                            clearValidationFor("price")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(priceFocusRequester)
                            .testTag("product.price"),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        textStyle = MaterialTheme.typography.titleMedium,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { stockFocusRequester.requestFocus() }
                        ),
                        isError = invalidField == "price",
                        label = { Text("Harga jual kasir *") },
                        supportingText = { Text("Harga yang digunakan pada transaksi kasir.") }
                    )
                    if (invalidField == "price" && validationMessage != null) {
                        ProductEditorValidationMessage(validationMessage!!)
                    }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewRequester(stockBringIntoViewRequester),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "STOK AWAL",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    val current = stock.toLongOrNull() ?: 0L
                                    if (current > 0L) {
                                        stock = (current - 1L).toString()
                                        clearValidationFor("stock")
                                    }
                                },
                                enabled = product == null && (stock.toLongOrNull() ?: 0L) > 0L,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("product.stock.decrease")
                            ) {
                                Icon(Icons.Filled.Remove, contentDescription = "Kurangi stok awal")
                            }
                            OutlinedTextField(
                                value = stock,
                                onValueChange = {
                                    stock = it.filter(Char::isDigit)
                                    clearValidationFor("stock")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(stockFocusRequester)
                                    .testTag("product.stock"),
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium,
                                enabled = product == null,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { focusManager.clearFocus() }
                                ),
                                isError = invalidField == "stock",
                                label = { Text("Jumlah unit") },
                                supportingText = {
                                    Text(
                                        if (product == null) {
                                            "Stok setelah ini dikelola melalui Pembelian & persediaan."
                                        } else {
                                            "Stok diubah melalui Pembelian & persediaan."
                                        }
                                    )
                                }
                            )
                            IconButton(
                                onClick = {
                                    val current = stock.toLongOrNull() ?: 0L
                                    if (current < Long.MAX_VALUE) {
                                        stock = (current + 1L).toString()
                                        clearValidationFor("stock")
                                    }
                                },
                                enabled = product == null && stock.toLongOrNull() != Long.MAX_VALUE,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("product.stock.increase")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Tambah stok awal")
                            }
                        }
                        if (invalidField == "stock" && validationMessage != null) {
                            ProductEditorValidationMessage(validationMessage!!)
                        }
                        if (product != null) {
                            BerkahPosStatusIndicator(
                                label = "Stok dikelola melalui Pembelian & persediaan",
                                tone = BerkahPosStatusTone.Information
                            )
                        }
                    }
                }

                ProductEditorSection(
                    title = "KATEGORI",
                    supportingText = "Kelompokkan produk agar lebih mudah ditemukan di katalog dan kasir.",
                    testTag = "product.editor.section.category"
                ) {
                    Box {
                        OutlinedButton(
                            onClick = { categoryMenuExpanded = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = BerkahDimens.minimumTouchTarget)
                                .testTag("product.category"),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(Icons.Filled.Category, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                categories.firstOrNull { it.id == categoryId }?.name
                                    ?: "Tanpa kategori"
                            )
                        }
                        DropdownMenu(
                            expanded = categoryMenuExpanded,
                            onDismissRequest = { categoryMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Tanpa kategori") },
                                onClick = {
                                    categoryId = null
                                    categoryMenuExpanded = false
                                }
                            )
                            categories.forEach { category ->
                                DropdownMenuItem(
                                    text = { Text(category.name) },
                                    onClick = {
                                        categoryId = category.id
                                        categoryMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = BerkahDimens.minimumTouchTarget)
                        .testTag("product.save"),
                    shape = MaterialTheme.shapes.medium,
                    onClick = {
                        val parsedPrice = price.toLongOrNull()
                        val parsedAverageCost = averageCost.takeIf(String::isNotBlank)?.toLongOrNull()
                        val parsedStock = stock.toLongOrNull()
                        val validation = when {
                            name.isBlank() -> "Nama produk wajib diisi." to "name"
                            parsedPrice == null -> "Harga jual tidak valid." to "price"
                            averageCost.isNotBlank() && parsedAverageCost == null ->
                                "Harga Pokok (HPP) tidak valid." to "averageCost"
                            parsedStock == null -> "Stok tidak valid." to "stock"
                            parsedStock == 0L && averageCost.isNotBlank() ->
                                "HPP hanya dapat ditetapkan jika stok tersedia." to "averageCost"
                            product != null && parsedStock != product.stockQuantity ->
                                "Stok hanya dapat diubah melalui menu Pembelian & persediaan." to "stock"
                            else -> null
                        }

                        if (validation != null) {
                            validationMessage = validation.first
                            invalidField = validation.second
                        } else {
                            validationMessage = null
                            invalidField = null
                            onSave(
                                Product(
                                    id = product?.id ?: 0,
                                    name = name,
                                    sku = sku,
                                    barcode = barcode,
                                    priceRupiah = parsedPrice!!,
                                    stockQuantity = parsedStock!!,
                                    categoryId = categoryId,
                                    inventoryValueRupiah = product?.inventoryValueRupiah,
                                    inputAverageCostRupiah = parsedAverageCost,
                                    currentUnitCostInputChanged = product != null && hppChanged
                                )
                            )
                        }
                    }
                ) {
                    Text("Simpan produk")
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = BerkahDimens.minimumTouchTarget)
                ) {
                    Text("Batal")
                }
            }
        }
    )

    if (showBarcodeScanner) {
        BarcodeScannerDialog(
            cameraPermissionDeniedCount = cameraPermissionDenialCount,
            cameraPermissionPermanentlyDenied = cameraPermissionPermanentlyDenied,
            onCameraPermissionResult = onCameraPermissionResult,
            onBarcodeDetected = { value ->
                barcode = value
                showBarcodeScanner = false
            },
            onDismiss = { showBarcodeScanner = false }
        )
    }
}

@Composable
private fun ProductEditorSection(
    title: String,
    supportingText: String,
    testTag: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(testTag),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(BerkahDimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(BerkahDimens.componentGap)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            content()
        }
    }
}

@Composable
private fun ProductEditorValidationMessage(message: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("product.validation.message"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer
    ) {
        Text(
            message,
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@Composable
private fun CategoryEditorDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text("Tambah kategori", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Nama kategori") }
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onSave(name) },
                enabled = name.isNotBlank()
            ) { Text("Simpan") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}
