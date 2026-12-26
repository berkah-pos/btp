package id.berkahtigaputeri.basicpos.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import id.berkahtigaputeri.basicpos.BerkahPosApplication
import id.berkahtigaputeri.basicpos.BuildConfig
import id.berkahtigaputeri.basicpos.domain.model.QrisMerchantInformation
import id.berkahtigaputeri.basicpos.domain.model.StaticQrisConfiguration
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosTopAppBar
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosBottomNavigationBar
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosNavigationItem
import id.berkahtigaputeri.basicpos.ui.cashier.CashierScreen
import id.berkahtigaputeri.basicpos.ui.cashier.CashierViewModel
import id.berkahtigaputeri.basicpos.ui.dashboard.DashboardScreen
import id.berkahtigaputeri.basicpos.ui.dashboard.DashboardViewModel
import id.berkahtigaputeri.basicpos.ui.purchases.PurchaseScreen
import id.berkahtigaputeri.basicpos.ui.purchases.PurchaseViewModel
import id.berkahtigaputeri.basicpos.ui.finance.FinanceScreen
import id.berkahtigaputeri.basicpos.ui.finance.FinanceViewModel
import id.berkahtigaputeri.basicpos.ui.products.ProductsScreen
import id.berkahtigaputeri.basicpos.ui.products.ProductsViewModel
import id.berkahtigaputeri.basicpos.ui.profit.ProfitIntelligenceRoute
import id.berkahtigaputeri.basicpos.ui.profit.ProfitIntelligenceViewModel
import id.berkahtigaputeri.basicpos.ui.reconciliation.QrisReconciliationScreen
import id.berkahtigaputeri.basicpos.ui.reconciliation.QrisReconciliationViewModel
import id.berkahtigaputeri.basicpos.ui.settings.SettingsScreen
import id.berkahtigaputeri.basicpos.ui.settings.SettingsViewModel
import id.berkahtigaputeri.basicpos.ui.settings.BluetoothPrinterViewModel
import id.berkahtigaputeri.basicpos.ui.transactions.TransactionsScreen
import id.berkahtigaputeri.basicpos.ui.transactions.TransactionsNavigationEvent
import id.berkahtigaputeri.basicpos.ui.transactions.TransactionsViewModel
import id.berkahtigaputeri.basicpos.ui.licensing.ActivationScreen
import id.berkahtigaputeri.basicpos.ui.licensing.ActivationViewModel
import id.berkahtigaputeri.basicpos.ui.licensing.LicenseReminderBanner
import kotlinx.coroutines.launch

private val destinations = listOf(
    BerkahPosNavigationItem(PosRoute.DASHBOARD, "Ringkasan", Icons.Filled.Home),
    BerkahPosNavigationItem(PosRoute.PRODUCTS, "Produk", Icons.Filled.Inventory2),
    BerkahPosNavigationItem(PosRoute.CASHIER, "Kasir", Icons.Filled.PointOfSale),
    BerkahPosNavigationItem(PosRoute.TRANSACTIONS, "Riwayat", Icons.Filled.ReceiptLong),
    BerkahPosNavigationItem(PosRoute.SETTINGS, "Pengaturan", Icons.Filled.Settings)
)

@Composable
fun PosNavigation() {
    val application = LocalContext.current.applicationContext as BerkahPosApplication
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val demoMode by application.container.demoModeController.isDemoMode.collectAsStateWithLifecycle(
        initialValue = null as Boolean?,
        lifecycle = lifecycle
    )

    if (demoMode == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
    } else {
        key(demoMode) {
            PosNavigationContent(application, demoMode == true)
        }
    }
}

@Composable
private fun PosNavigationContent(
    application: BerkahPosApplication,
    isDemoMode: Boolean
) {
    val runtime = application.container.runtime(isDemoMode)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isDarkTheme by application.appearancePreferences.isDarkTheme.collectAsStateWithLifecycle(
        initialValue = false,
        lifecycle = lifecycle
    )
    val coroutineScope = rememberCoroutineScope()
    val navController = rememberNavController()
    val licenseEntitlement by application.container.licenseManager.entitlement
        .collectAsStateWithLifecycle(
            initialValue = LicenseEntitlement(LicenseStatus.NOT_ACTIVATED),
            lifecycle = lifecycle
        )

    DisposableEffect(application, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                coroutineScope.launch { application.container.licenseManager.refresh() }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    Scaffold(
        topBar = {
            Column {
                if (isDemoMode) {
                    Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Row(
                            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "MODE DEMO • DATA SINTETIS",
                                modifier = Modifier.padding(vertical = 9.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            TextButton(
                                onClick = {
                                    coroutineScope.launch {
                                        application.container.demoModeController.exitDemoMode()
                                    }
                                }
                            ) {
                                Text("Keluar demo")
                            }
                        }
                    }
                }
                LicenseReminderBanner(
                    entitlement = licenseEntitlement,
                    onOpenLicensing = {
                        navController.navigate(PosRoute.LICENSING) { launchSingleTop = true }
                    }
                )
            }
        },
        bottomBar = {
            val selectedPrimaryRoute = selectedPrimaryNavigationRoute(currentRoute)
            if (selectedPrimaryRoute != null) {
                BerkahPosBottomNavigationBar(
                    destinations = destinations,
                    currentRoute = selectedPrimaryRoute,
                    onDestinationSelected = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = PosRoute.DASHBOARD,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(PosRoute.DASHBOARD) {
                val dashboardViewModel: DashboardViewModel = viewModel(
                    factory = DashboardViewModel.Factory(
                        runtime.posRepository,
                        runtime.preferencesRepository
                    )
                )
                DashboardScreen(
                    viewModel = dashboardViewModel,
                    onAddFirstProduct = { navController.navigate(PosRoute.PRODUCTS) },
                    onOpenCashier = { navController.navigate(PosRoute.CASHIER) },
                    onOpenFinance = { navController.navigate(PosRoute.FINANCE) },
                    onOpenProfitIntelligence = { navController.navigate(PosRoute.PROFIT_INTELLIGENCE) }
                )
            }
            composable(PosRoute.PROFIT_INTELLIGENCE) {
                val profitIntelligenceViewModel: ProfitIntelligenceViewModel = viewModel(
                    factory = ProfitIntelligenceViewModel.Factory(runtime.profitIntelligence)
                )
                ProfitIntelligenceRoute(
                    viewModel = profitIntelligenceViewModel,
                    onOpenFinance = { navController.navigate(PosRoute.FINANCE) }
                )
            }
            composable(PosRoute.PRODUCTS) {
                val productsViewModel: ProductsViewModel = viewModel(
                    factory = ProductsViewModel.Factory(runtime.posRepository)
                )
                ProductsScreen(
                    viewModel = productsViewModel,
                    onOpenPurchases = { navController.navigate(PosRoute.PURCHASES) }
                )
            }
            composable(PosRoute.CASHIER) {
                val licenseEntitlement by application.container.licenseManager.entitlement
                    .collectAsStateWithLifecycle(
                        initialValue = LicenseEntitlement(LicenseStatus.NOT_ACTIVATED),
                        lifecycle = LocalLifecycleOwner.current.lifecycle
                    )
                if (
                    (licenseEntitlement.status == LicenseStatus.ACTIVE ||
                        licenseEntitlement.status == LicenseStatus.TRIAL_ACTIVE) &&
                        licenseEntitlement.clockWriteReady
                ) {
                    val cashierViewModel: CashierViewModel = viewModel(
                        factory = CashierViewModel.Factory(
                            runtime.posRepository,
                            runtime.preferencesRepository
                        )
                    )
                    CashierScreen(viewModel = cashierViewModel)
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Kasir terkunci",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = licenseEntitlement.message,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Riwayat transaksi, laporan, ekspor, backup, dan restore tetap tersedia."
                            )
                            Button(
                                onClick = {
                                    navController.navigate(PosRoute.LICENSING) {
                                        launchSingleTop = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("cashier.lock.activate")
                            ) {
                                Text("Buka aktivasi lisensi")
                            }
                            TextButton(
                                onClick = {
                                    navController.navigate(PosRoute.TRANSACTIONS) {
                                        launchSingleTop = true
                                    }
                                },
                                modifier = Modifier.testTag("cashier.lock.history")
                            ) {
                                Text("Buka riwayat transaksi")
                            }
                        }
                    }
                }
            }
            composable(PosRoute.TRANSACTIONS) {
                val transactionsViewModel: TransactionsViewModel = viewModel(
                    factory = TransactionsViewModel.Factory(runtime.posRepository)
                )
                LaunchedEffect(transactionsViewModel) {
                    transactionsViewModel.navigationEvents.collect { event ->
                        when (event) {
                            TransactionsNavigationEvent.OpenQrisReconciliation -> {
                                navController.navigate(PosRoute.QRIS_RECONCILIATION) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    }
                }
                TransactionsScreen(viewModel = transactionsViewModel)
            }
            composable(PosRoute.QRIS_RECONCILIATION) {
                val qrisConfiguration by runtime.preferencesRepository.staticQrisConfiguration
                    .collectAsStateWithLifecycle(initialValue = null as StaticQrisConfiguration?, lifecycle = LocalLifecycleOwner.current.lifecycle)
                if (qrisConfiguration == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    val configuration = requireNotNull(qrisConfiguration)
                    val expectedMerchantInformation = QrisMerchantInformation(
                        merchantId = configuration.merchantId,
                        merchantName = configuration.merchantName
                            .takeIf(String::isNotBlank)
                    ).takeIf { information ->
                        !information.merchantId.isNullOrBlank() ||
                            !information.merchantName.isNullOrBlank()
                    }
                    val reconciliationViewModel: QrisReconciliationViewModel = viewModel(
                        key = "qris-reconciliation-${configuration.merchantId.orEmpty()}-${configuration.merchantName}",
                        factory = QrisReconciliationViewModel.Factory(
                            repository = runtime.posRepository,
                            expectedMerchantInformation = expectedMerchantInformation
                        )
                    )
                    QrisReconciliationScreen(viewModel = reconciliationViewModel)
                }
            }
            composable(PosRoute.PURCHASES) {
                val purchaseViewModel: PurchaseViewModel = viewModel(
                    factory = PurchaseViewModel.Factory(runtime.posRepository)
                )
                PurchaseScreen(viewModel = purchaseViewModel)
            }
            composable(PosRoute.FINANCE) {
                val financeViewModel: FinanceViewModel = viewModel(
                    factory = FinanceViewModel.Factory(runtime.posRepository)
                )
                FinanceScreen(viewModel = financeViewModel)
            }
            composable(PosRoute.LICENSING) {
                val activationViewModel: ActivationViewModel = viewModel(
                    key = "license-activation",
                    factory = ActivationViewModel.Factory(
                        context = application.applicationContext,
                        licenseRepository = application.container.licenseManager,
                        hwidProvider = application.hwidProvider,
                        networkActivationAllowed = BuildConfig.BUILD_TYPE == "release" ||
                            BuildConfig.BUILD_TYPE == "qa"
                    )
                )
                ActivationScreen(
                    viewModel = activationViewModel,
                    onBack = { navController.popBackStack() },
                    onOpenBackup = {
                        navController.navigate(PosRoute.SETTINGS) { launchSingleTop = true }
                    }
                )
            }
            composable(PosRoute.SETTINGS) {
                val bluetoothPrinterViewModel: BluetoothPrinterViewModel = viewModel(
                    factory = BluetoothPrinterViewModel.Factory(application)
                )
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.Factory(
                        runtime.posRepository,
                        runtime.backupService,
                        runtime.preferencesRepository
                    )
                )
                SettingsScreen(
                    viewModel = settingsViewModel,
                    printerViewModel = bluetoothPrinterViewModel,
                    isDemoMode = isDemoMode,
                    isDarkTheme = isDarkTheme,
                    onDarkThemeChange = { enabled ->
                        coroutineScope.launch {
                            application.appearancePreferences.setDarkTheme(enabled)
                        }
                    },
                    onEnterDemoMode = {
                        coroutineScope.launch {
                            application.container.demoModeController.enterDemoMode()
                        }
                    },
                    onResetDemoMode = {
                        coroutineScope.launch {
                            application.container.demoModeController.resetDemoData()
                        }
                    },
                    onExitDemoMode = {
                        coroutineScope.launch {
                            application.container.demoModeController.exitDemoMode()
                        }
                    },
                    onOpenLicensing = {
                        navController.navigate(PosRoute.LICENSING) { launchSingleTop = true }
                    }
                )
            }
        }
    }
}
