package id.berkahtigaputeri.basicpos.navigation

/**
 * Routes in the five primary bottom-navigation sections and their secondary destinations.
 * Keep this hierarchy aligned with the navigation callbacks in PosNavigation.
 */
internal object PosRoute {
    const val DASHBOARD = "dashboard"
    const val PRODUCTS = "products"
    const val CASHIER = "cashier"
    const val TRANSACTIONS = "transactions"
    const val QRIS_RECONCILIATION = "qris-reconciliation"
    const val SETTINGS = "settings"
    const val LICENSING = "licensing"
    const val PURCHASES = "purchases"
    const val FINANCE = "finance"
    const val PROFIT_INTELLIGENCE = "profit-intelligence"
}

/**
 * Returns the primary tab which owns [currentRoute], or null when the route is outside
 * the established five-section navigation hierarchy.
 */
internal fun selectedPrimaryNavigationRoute(currentRoute: String?): String? =
    when (currentRoute) {
        PosRoute.DASHBOARD -> PosRoute.DASHBOARD
        PosRoute.PRODUCTS, PosRoute.PURCHASES -> PosRoute.PRODUCTS
        PosRoute.CASHIER -> PosRoute.CASHIER
        PosRoute.TRANSACTIONS, PosRoute.QRIS_RECONCILIATION -> PosRoute.TRANSACTIONS
        PosRoute.SETTINGS -> PosRoute.SETTINGS
        PosRoute.FINANCE, PosRoute.PROFIT_INTELLIGENCE -> PosRoute.DASHBOARD
        else -> null
    }
